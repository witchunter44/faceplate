// SPDX-License-Identifier: GPL-3.0-or-later
#include "usb_audio.h"

#include <algorithm>
#include <cerrno>
#include <chrono>
#include <cmath>
#include <cstdlib>
#include <cstring>
#include <linux/usbdevice_fs.h>
#include <poll.h>
#include <sys/ioctl.h>
#include <sys/resource.h>
#include <unistd.h>

#ifndef USBDEVFS_GET_SPEED
#define USBDEVFS_GET_SPEED _IO('U', 31)
#endif

namespace faceplate {
namespace {
constexpr int kUrbs = 16, kUrbMs = 4, kFeedbackUrbs = 4;
constexpr int kDopMarks[2] = {0x05, 0xFA};
constexpr uint32_t kRates[] = {8000, 11025, 16000, 22050, 32000, 44100, 48000, 64000, 88200, 96000, 128000, 176400, 192000, 352800, 384000, 705600, 768000, 1411200, 1536000};
bool isDsd(UsbKind k) { return k != UsbKind::Pcm; }
bool isNative(UsbKind k) { return k == UsbKind::NativeDsd || k == UsbKind::MadeNative; }
bool isMade(UsbKind k) { return k == UsbKind::MadeDop || k == UsbKind::MadeNative; }
uint32_t le(const uint8_t *p, int bytes) {
    uint32_t v = 0;
    for (int i = 0; i < bytes; i++) v |= static_cast<uint32_t>(p[i]) << (8 * i);
    return v;
}
} // namespace

struct UsbDac::Urb {
    std::vector<uint8_t> memory, data;
    bool feedback = false, busy = false, lost = false;
    int frames = 0; // of music, not of silence
    uint32_t epoch = 0;
    usbdevfs_urb *raw() { return reinterpret_cast<usbdevfs_urb *>(memory.data()); }
    Urb(int packets, size_t bytes) : memory(sizeof(usbdevfs_urb) + static_cast<size_t>(packets) * sizeof(usbdevfs_iso_packet_desc)), data(bytes) {}
};

bool UsbDac::Format::takes(uint32_t rate) const {
    return std::any_of(rates.begin(), rates.end(), [&](const Range &r) { return rate >= r.min && rate <= r.max && (r.step <= 1 || (rate - r.min) % r.step == 0); });
}

// ---------------------------------------------------------------- finding out what the device can do

std::unique_ptr<UsbDac> UsbDac::open(int fd, std::string &error) {
    std::unique_ptr<UsbDac> dac(new UsbDac());
    dac->fd_ = ::dup(fd);
    std::vector<uint8_t> d(65536);
    ::lseek(dac->fd_, 0, SEEK_SET);
    const ssize_t n = ::read(dac->fd_, d.data(), d.size());
    if (n < 18) {
        error = "cannot read the device";
        return nullptr;
    }
    d.resize(static_cast<size_t>(n));
    uint8_t configuration = 0;
    dac->control(0x80, 8, 0, 0, &configuration, 1);
    if (!dac->parse(d, configuration, error)) return nullptr;
    const int speed = ::ioctl(dac->fd_, USBDEVFS_GET_SPEED, nullptr);
    if (speed > 0) dac->highSpeed_ = speed >= 3;
    else dac->highSpeed_ = dac->version_ == 2 || std::any_of(dac->formats_.begin(), dac->formats_.end(), [](const Format &f) { return f.interval >= 4; });

    std::vector<int> wanted = {dac->controlInterface_};
    for (const Format &f : dac->formats_)
        if (std::find(wanted.begin(), wanted.end(), f.interface) == wanted.end()) wanted.push_back(f.interface);
    for (int i : wanted)
        if (!dac->claim(i)) {
            error = std::string("the device is busy: ") + std::strerror(errno);
            return nullptr;
        }
    dac->readRates();
    if (dac->formats_.empty()) {
        error = "the device names no sample rates";
        return nullptr;
    }
    dac->findVolume();
    return dac;
}

UsbDac::~UsbDac() {
    if (fd_ < 0) return;
    stop();
    for (size_t c = 0; c < volumeBefore_.size() && !gone_; c++)
        control(0x21, 1, 0x0200 | (volumeChannels_ ? static_cast<int>(c) + 1 : 0), volumeUnit_ << 8 | controlInterface_, &volumeBefore_[c], 2);
    for (auto i = claimed_.rbegin(); i != claimed_.rend(); ++i) {
        unsigned number = static_cast<unsigned>(*i);
        ::ioctl(fd_, USBDEVFS_RELEASEINTERFACE, &number);
    }
    if (!claimed_.empty()) {
        // hand the device back to Android; its driver takes the other interfaces along
        usbdevfs_ioctl back{controlInterface_, USBDEVFS_CONNECT, nullptr};
        ::ioctl(fd_, USBDEVFS_IOCTL, &back);
    }
    ::close(fd_);
}

bool UsbDac::claim(int interface) {
    usbdevfs_disconnect_claim both{};
    both.interface = static_cast<unsigned>(interface);
    if (::ioctl(fd_, USBDEVFS_DISCONNECT_CLAIM, &both) != 0) {
        usbdevfs_ioctl off{interface, USBDEVFS_DISCONNECT, nullptr};
        ::ioctl(fd_, USBDEVFS_IOCTL, &off);
        unsigned number = static_cast<unsigned>(interface);
        if (::ioctl(fd_, USBDEVFS_CLAIMINTERFACE, &number) != 0) return false;
    }
    claimed_.push_back(interface);
    return true;
}

int UsbDac::control(int type, int request, int value, int index, void *data, int size) const {
    usbdevfs_ctrltransfer t{};
    t.bRequestType = static_cast<uint8_t>(type);
    t.bRequest = static_cast<uint8_t>(request);
    t.wValue = static_cast<uint16_t>(value);
    t.wIndex = static_cast<uint16_t>(index);
    t.wLength = static_cast<uint16_t>(size);
    t.timeout = 1000;
    t.data = data;
    return ::ioctl(fd_, USBDEVFS_CONTROL, &t);
}

bool UsbDac::parse(const std::vector<uint8_t> &d, int configuration, std::string &error) {
    bool active = false, inControl = false, inStream = false, foundControl = false, playable = false;
    Format f;
    const auto finish = [&] {
        if (inStream && playable && f.endpoint && f.channels == 2 && f.slotBytes >= 2 && f.slotBytes <= 4 && f.packetBytes > 0) formats_.push_back(f);
        inStream = playable = false;
    };
    for (size_t at = d[0]; at + 2 <= d.size() && d[at] >= 2 && at + d[at] <= d.size(); at += d[at]) {
        const uint8_t *p = &d[at];
        const int size = p[0], type = p[1], sub = size > 2 ? p[2] : 0;
        if (type == 0x02 && size >= 9) { // configuration
            finish();
            active = configuration == 0 || p[5] == configuration;
            if (configuration == 0) configuration = p[5];
            continue;
        }
        if (!active) continue;
        if (type == 0x04 && size >= 9) { // interface
            finish();
            inControl = p[5] == 1 && p[6] == 1 && !foundControl;
            inStream = p[5] == 1 && p[6] == 2 && p[4] > 0;
            if (inControl) {
                foundControl = true;
                controlInterface_ = p[2];
                version_ = p[7] >= 0x20 ? 2 : 1;
                if (p[7] >= 0x30) {
                    error = "USB audio class 3 is not supported";
                    return false;
                }
            }
            if (inStream) {
                f = Format();
                f.interface = p[2];
                f.alt = p[3];
            }
        } else if (type == 0x24 && inControl && size >= 4) {
            Unit u{p[3], sub, {}, 0, {}};
            if (version_ == 2) {
                if (sub == 0x0A) u.kind = 0x0A;
                else if (sub == 0x0B && size >= 5) for (int i = 0; i < p[4] && 5 + i < size; i++) u.sources.push_back(p[5 + i]);
                else if (sub == 0x0C && size >= 5) u.sources.push_back(p[4]);
                else if (sub == 0x02 && size >= 8) u.clock = p[7];
                else if (sub == 0x03 && size >= 9) { u.sources.push_back(p[7]); u.clock = p[8]; }
                else if (sub == 0x06 && size >= 6) {
                    u.sources.push_back(p[4]);
                    for (int i = 5; i + 4 < size; i += 4) u.controls.push_back((le(p + i, 4) >> 2 & 3) == 3); // volume that the host may set
                } else if ((sub == 0x04 || sub == 0x05) && size >= 5) for (int i = 0; i < p[4] && 5 + i < size; i++) u.sources.push_back(p[5 + i]);
                else if ((sub == 0x08 || sub == 0x09) && size >= 7) for (int i = 0; i < p[6] && 7 + i < size; i++) u.sources.push_back(p[7 + i]);
            } else {
                if (sub == 0x03 && size >= 9) u.sources.push_back(p[7]);
                else if (sub == 0x06 && size >= 7) {
                    u.sources.push_back(p[4]);
                    for (int i = 6; p[5] > 0 && i + p[5] < size; i += p[5]) u.controls.push_back(p[i] >> 1 & 1);
                } else if ((sub == 0x04 || sub == 0x05) && size >= 5) for (int i = 0; i < p[4] && 5 + i < size; i++) u.sources.push_back(p[5 + i]);
                else if ((sub == 0x07 || sub == 0x08) && size >= 7) for (int i = 0; i < p[6] && 7 + i < size; i++) u.sources.push_back(p[7 + i]);
            }
            if (sub != 0x01) units_.push_back(std::move(u));
        } else if (type == 0x24 && inStream) {
            if (version_ == 2 && sub == 0x01 && size >= 11) {
                f.terminal = p[3];
                const uint32_t formats = le(p + 6, 4);
                f.channels = p[10];
                playable = p[5] == 1 && (formats & 0x80000001u);
                f.dsd = !(formats & 1) && (formats & 0x80000000u);
            } else if (version_ == 2 && sub == 0x02 && size >= 6) {
                f.slotBytes = p[4];
                f.bits = p[5];
            } else if (version_ == 1 && sub == 0x01 && size >= 7) {
                f.terminal = p[3];
                playable = le(p + 5, 2) == 1;
            } else if (version_ == 1 && sub == 0x02 && size >= 8 && p[3] == 1) {
                f.channels = p[4];
                f.slotBytes = p[5];
                f.bits = p[6];
                if (p[7] == 0 && size >= 14) f.rates.push_back({le(p + 8, 3), le(p + 11, 3), 1});
                for (int i = 0; i < p[7] && 8 + 3 * i + 2 < size; i++) f.rates.push_back({le(p + 8 + 3 * i, 3), le(p + 8 + 3 * i, 3), 1});
            }
        } else if (type == 0x05 && inStream && size >= 7) { // endpoint
            const int address = p[2], attributes = p[3], packet = static_cast<int>(le(p + 4, 2));
            const int bytes = (packet & 0x7FF) * (1 + (packet >> 11 & 3));
            if ((attributes & 3) != 1) continue;
            if (!(address & 0x80) && !f.endpoint) {
                f.endpoint = address;
                f.packetBytes = bytes;
                f.interval = std::clamp<int>(p[6], 1, 16);
            } else if ((address & 0x80) && f.endpoint && (attributes >> 4 & 3) != 2) {
                f.feedback = address; // an endpoint in this direction inside a playback setting can only be the clock report
                f.feedbackBytes = std::clamp(bytes, 3, 64);
                f.feedbackInterval = std::clamp<int>(p[6], 1, 16);
            }
        } else if (type == 0x25 && inStream && sub == 0x01 && size >= 4 && version_ == 1) {
            f.rateOnEndpoint = p[3] & 1;
        }
    }
    finish();
    if (!foundControl || formats_.empty()) {
        error = "not a USB audio output";
        return false;
    }
    return true;
}

int UsbDac::clockOf(int entity, int depth) const {
    if (depth > 8) return 0;
    for (const Unit &u : units_) {
        if (u.id != entity) continue;
        if (u.kind == 0x0A) return u.id;
        if (u.kind == 0x0B && !u.sources.empty()) {
            uint8_t pin = 1;
            control(0xA1, 1, 0x0100, u.id << 8 | controlInterface_, &pin, 1); // which input the selector uses now
            return clockOf(u.sources[std::clamp<size_t>(pin, 1, u.sources.size()) - 1], depth + 1);
        }
        if (u.kind == 0x0C && !u.sources.empty()) return clockOf(u.sources[0], depth + 1);
        if (u.clock) return clockOf(u.clock, depth + 1);
    }
    return 0;
}

void UsbDac::readRates() {
    for (Format &f : formats_) {
        if (version_ != 2) continue;
        f.clock = clockOf(f.terminal);
        for (const Format &other : formats_)
            if (&other != &f && other.clock == f.clock && !other.rates.empty()) f.rates = other.rates;
        if (!f.rates.empty()) continue;
        std::vector<uint8_t> r(2 + 12 * 64);
        int n = control(0xA1, 2, 0x0100, f.clock << 8 | controlInterface_, r.data(), 2);
        const int count = n >= 2 ? std::min(64, static_cast<int>(le(r.data(), 2))) : 0;
        n = count ? control(0xA1, 2, 0x0100, f.clock << 8 | controlInterface_, r.data(), 2 + 12 * count) : 0;
        for (int i = 0; 2 + 12 * i + 12 <= n; i++) f.rates.push_back({le(&r[2 + 12 * i], 4), le(&r[6 + 12 * i], 4), le(&r[10 + 12 * i], 4)});
        if (f.rates.empty()) {
            uint8_t now[4] = {};
            if (control(0xA1, 1, 0x0100, f.clock << 8 | controlInterface_, now, 4) == 4) f.rates.push_back({le(now, 4), le(now, 4), 1});
        }
    }
    formats_.erase(std::remove_if(formats_.begin(), formats_.end(), [](const Format &f) { return f.rates.empty(); }), formats_.end());
}

void UsbDac::findVolume() {
    const int terminal = formats_.front().terminal;
    const auto leadsBack = [&](auto &self, int id, int depth) -> bool {
        if (id == terminal) return true;
        if (depth > 8) return false;
        for (const Unit &u : units_)
            if (u.id == id) return std::any_of(u.sources.begin(), u.sources.end(), [&](int s) { return self(self, s, depth + 1); });
        return false;
    };
    for (const Unit &u : units_) {
        if (u.kind != 0x06 || u.controls.empty() || !leadsBack(leadsBack, u.id, 0)) continue;
        const bool master = u.controls[0], sides = u.controls.size() >= 3 && u.controls[1] && u.controls[2];
        if (!master && !sides) continue;
        const int first = master ? 0 : 1, index = u.id << 8 | controlInterface_;
        int16_t low = 0, high = 0, step = 1;
        if (version_ == 2) {
            uint8_t r[8] = {};
            if (control(0xA1, 2, 0x0200 | first, index, r, 8) < 8 || le(r, 2) < 1) continue;
            low = static_cast<int16_t>(le(r + 2, 2));
            high = static_cast<int16_t>(le(r + 4, 2));
            step = static_cast<int16_t>(le(r + 6, 2));
        } else if (control(0xA1, 0x82, 0x0200 | first, index, &low, 2) != 2 || control(0xA1, 0x83, 0x0200 | first, index, &high, 2) != 2) {
            continue;
        } else if (control(0xA1, 0x84, 0x0200 | first, index, &step, 2) != 2) {
            step = 1;
        }
        if (high <= low || high - low < 6 * 256) continue; // less than 6 dB is no volume control
        volumeUnit_ = u.id;
        volumeChannels_ = master ? 0 : 2;
        volumeMin_ = low;
        volumeMax_ = high;
        volumeStep_ = std::max<int16_t>(1, step);
        volumeBefore_.assign(master ? 1 : 2, high);
        for (size_t c = 0; c < volumeBefore_.size(); c++)
            control(0xA1, version_ == 2 ? 1 : 0x81, 0x0200 | (first + static_cast<int>(c)), index, &volumeBefore_[c], 2);
        return;
    }
}

void UsbDac::setVolume(float volume) {
    if (!volumeUnit_ || gone_) return;
    // the same curve as the slider of the app has everywhere: the square of its position
    const double db = volume <= 0 ? -200 : 40 * std::log10(std::min(volume, 1.f));
    const double raw = std::clamp(volumeMax_ + db * 256, static_cast<double>(volumeMin_), static_cast<double>(volumeMax_));
    const auto value = static_cast<int16_t>(volumeMin_ + std::lround((raw - volumeMin_) / volumeStep_) * volumeStep_);
    int16_t sent = std::min(value, volumeMax_);
    for (int c = volumeChannels_ ? 1 : 0; c <= volumeChannels_; c++) control(0x21, 1, 0x0200 | c, volumeUnit_ << 8 | controlInterface_, &sent, 2);
}

const UsbDac::Format *UsbDac::pick(int rate, UsbKind kind) const {
    const auto wire = static_cast<uint32_t>(isNative(kind) ? rate / 2 : rate);
    const Format *best = nullptr;
    for (const Format &f : formats_) {
        if (f.dsd != isNative(kind) || !f.takes(wire)) continue;
        if (isNative(kind) && f.slotBytes != 4) continue;
        if ((kind == UsbKind::Dop || kind == UsbKind::MadeDop) && f.bits < 24) continue;
        const int perSecond = (highSpeed_ ? 8000 : 1000) >> (f.interval - 1);
        if (perSecond <= 0 || (static_cast<int>(wire) + perSecond - 1) / perSecond * f.slotBytes * f.channels > f.packetBytes) continue;
        if (!best || f.bits > best->bits) best = &f;
    }
    return best;
}

int UsbDac::bits() const {
    int most = 0;
    for (const Format &f : formats_) if (!f.dsd) most = std::max(most, f.bits);
    return most;
}

std::string UsbDac::describe() const {
    std::string s = "class " + std::to_string(version_) + (highSpeed_ ? ", high speed" : ", full speed") + (volumeUnit_ ? ", volume " + std::to_string(volumeMin_ / 256) + ".." + std::to_string(volumeMax_ / 256) + " dB" : "");
    for (const Format &f : formats_) {
        s += "; " + std::string(f.dsd ? "DSD" : std::to_string(f.bits) + " bit") + (f.feedback ? " with feedback" : "") + ":";
        for (uint32_t r : kRates) if (f.takes(r)) s += " " + std::to_string(r);
    }
    return s;
}

// ---------------------------------------------------------------- the stream

bool UsbDac::selectRate(const Format &f, uint32_t rate) {
    uint8_t raw[4] = {static_cast<uint8_t>(rate), static_cast<uint8_t>(rate >> 8), static_cast<uint8_t>(rate >> 16), static_cast<uint8_t>(rate >> 24)};
    if (version_ == 2) {
        const int index = f.clock << 8 | controlInterface_;
        control(0x21, 1, 0x0100, index, raw, 4);
        uint8_t now[4] = {};
        // a clock that cannot be set is fine as long as it runs at the right rate
        return control(0xA1, 1, 0x0100, index, now, 4) != 4 || le(now, 4) == rate;
    }
    if (f.rateOnEndpoint) return control(0x22, 1, 0x0100, f.endpoint, raw, 3) == 3;
    return true;
}

bool UsbDac::start(int rate, UsbKind kind, std::string &error) {
    stop();
    const Format *f = pick(rate, kind);
    if (!f) {
        error = "the device cannot play this";
        return false;
    }
    format_ = *f;
    kind_ = kind;
    rate_ = rate;
    wireRate_ = isNative(kind) ? rate / 2 : rate;
    frameBytes_ = format_.slotBytes * format_.channels;
    const auto select = [&](int alt) {
        usbdevfs_setinterface s{static_cast<unsigned>(format_.interface), static_cast<unsigned>(alt)};
        return ::ioctl(fd_, USBDEVFS_SETINTERFACE, &s) == 0;
    };
    select(0);
    if (version_ == 2 && !selectRate(format_, static_cast<uint32_t>(wireRate_))) {
        error = "the device refuses this sample rate";
        return false;
    }
    if (!select(format_.alt) || (version_ == 1 && !selectRate(format_, static_cast<uint32_t>(wireRate_)))) {
        error = std::string("cannot start the stream: ") + std::strerror(errno);
        return false;
    }
    modulator_ = isMade(kind) ? std::make_unique<DsdModulator>(rate * 16) : nullptr;
    const int perSecond = (highSpeed_ ? 8000 : 1000) >> (format_.interval - 1);
    nominal_ = perPacket_ = static_cast<double>(wireRate_) / perSecond;
    debt_ = 0;
    marker_ = 0;
    underruns_ = 0;
    {
        std::lock_guard<std::mutex> hold(lock_);
        ring_.assign(2 * static_cast<size_t>(wireRate_ / 5), 0);
        head_ = count_ = 0;
        half_ = -1;
        heard_ = 0;
        paused_ = false;
        epoch_++;
    }
    quit_ = false;
    thread_ = std::thread([this] { loop(); });
    return true;
}

void UsbDac::join() {
    quit_ = true;
    room_.notify_all();
    if (thread_.joinable()) thread_.join();
}

void UsbDac::stop() {
    if (!thread_.joinable()) return;
    join();
    if (gone_) return;
    usbdevfs_setinterface s{static_cast<unsigned>(format_.interface), 0};
    ::ioctl(fd_, USBDEVFS_SETINTERFACE, &s);
}

int UsbDac::write(const float *samples, int frames, int waitMs) {
    if (gone_) return -1;
    const auto until = std::chrono::steady_clock::now() + std::chrono::milliseconds(waitMs);
    // 352.8 kHz becomes 16 bits per frame of the DoP stream: 2, 4... input frames for one of ours
    const int ratio = isMade(kind_) ? DsdModulator::kInputRate / rate_ : 1;
    int taken = 0;
    std::unique_lock<std::mutex> hold(lock_);
    const size_t size = ring_.size() / 2;
    while (taken < frames) {
        if (!room_.wait_until(hold, until, [&] { return size - count_ >= 64 || gone_ || quit_; }) || quit_) break;
        if (gone_) return -1;
        const int step = isMade(kind_) ? 2 * std::max(1, ratio) : 1;
        int n = std::min(frames - taken, 1024);
        n = std::min<int>(n, static_cast<int>(std::min<size_t>(size - count_, 1 << 20)) * (isMade(kind_) ? std::max(1, ratio) : 1) / 2);
        n -= n % step;
        if (n <= 0) {
            taken = frames; // a rest too small to be turned into DSD
            break;
        }
        const float *in = samples + 2 * taken;
        const auto put = [&](uint32_t l, uint32_t r) {
            const size_t at = (head_ + count_) % size;
            ring_[2 * at] = l;
            ring_[2 * at + 1] = r;
            count_++;
        };
        const auto bits = [&](uint16_t l, uint16_t r) {
            if (!isNative(kind_)) put(l, r);
            else if (half_ < 0) {
                half_ = 1;
                halfWord_[0] = l;
                halfWord_[1] = r;
            } else {
                half_ = -1;
                put(halfWord_[0] << 16 | l, halfWord_[1] << 16 | r);
            }
        };
        if (modulator_) {
            modulator_->process(in, n, made_);
            for (size_t i = 0; i + 1 < made_.size(); i += 2) bits(made_[i], made_[i + 1]);
        } else if (isDsd(kind_)) {
            for (int i = 0; i < n; i++) bits(dsdBits(in[2 * i]), dsdBits(in[2 * i + 1]));
        } else {
            const bool sixteen = format_.bits <= 16;
            const auto word = [&](float x) {
                double v = static_cast<double>(x) * 32768;
                if (sixteen && v != std::floor(v)) {
                    // more precision than the DAC has: triangular noise of one step hides the rounding
                    const auto random = [&] { return (noise_ = noise_ * 1664525 + 1013904223) / 4294967296.0; };
                    v = std::floor(v + random() + random() - 0.5);
                }
                return static_cast<uint32_t>(static_cast<int32_t>(std::clamp(v * 65536, -2147483648.0, 2147483647.0)));
            };
            for (int i = 0; i < n; i++) put(word(in[2 * i]), word(in[2 * i + 1]));
        }
        taken += n;
    }
    return taken;
}

void UsbDac::setPaused(bool paused) {
    std::lock_guard<std::mutex> hold(lock_);
    paused_ = paused;
}

void UsbDac::flush() {
    std::lock_guard<std::mutex> hold(lock_);
    head_ = count_ = 0;
    half_ = -1;
    heard_ = 0;
    epoch_++;
    if (modulator_) modulator_->reset();
    room_.notify_all();
}

int64_t UsbDac::heard() {
    std::lock_guard<std::mutex> hold(lock_);
    const int64_t engine = isNative(kind_) ? heard_ * 2 : heard_;
    return isMade(kind_) ? engine * DsdModulator::kInputRate / rate_ : engine;
}

void UsbDac::silence(uint8_t *out, int frames) {
    const int slot = format_.slotBytes;
    for (int i = 0; i < frames; i++)
        for (int c = 0; c < 2; c++, out += slot) {
            std::memset(out, isDsd(kind_) ? 0x69 : 0, static_cast<size_t>(slot));
            if (isDsd(kind_) && !isNative(kind_)) {
                if (slot == 4) out[0] = 0;
                out[slot - 1] = static_cast<uint8_t>(kDopMarks[marker_]);
            }
            if (c == 1) marker_ ^= 1;
        }
}

/** Under the lock. Moves frames from the ring into a packet. */
void UsbDac::pack(uint8_t *out, int frames) {
    const int slot = format_.slotBytes;
    const size_t size = ring_.size() / 2;
    for (int i = 0; i < frames; i++) {
        for (int c = 0; c < 2; c++, out += slot) {
            const uint32_t w = ring_[2 * head_ + static_cast<size_t>(c)];
            if (!isDsd(kind_)) {
                for (int b = 0; b < slot; b++) out[b] = static_cast<uint8_t>(w >> (32 - 8 * (slot - b)));
            } else if (isNative(kind_)) {
                for (int b = 0; b < 4; b++) out[b] = static_cast<uint8_t>(w >> (24 - 8 * b)); // the first bit in time comes first
            } else {
                if (slot == 4) out[0] = 0;
                out[slot - 3] = static_cast<uint8_t>(w);
                out[slot - 2] = static_cast<uint8_t>(w >> 8);
                out[slot - 1] = static_cast<uint8_t>(kDopMarks[marker_]);
            }
        }
        marker_ ^= 1;
        head_ = (head_ + 1) % size;
    }
    count_ -= static_cast<size_t>(frames);
}

void UsbDac::fill(Urb &urb) {
    usbdevfs_urb *u = urb.raw();
    uint8_t *out = urb.data.data();
    std::lock_guard<std::mutex> hold(lock_);
    urb.frames = 0;
    urb.epoch = epoch_;
    bool dry = false;
    for (int p = 0; p < u->number_of_packets; p++) {
        debt_ += perPacket_;
        const int frames = std::min(static_cast<int>(debt_), format_.packetBytes / frameBytes_);
        debt_ -= frames;
        const int music = paused_ ? 0 : static_cast<int>(std::min<size_t>(static_cast<size_t>(frames), count_));
        pack(out, music);
        silence(out + music * frameBytes_, frames - music);
        urb.frames += music;
        dry = dry || (music < frames && !paused_);
        u->iso_frame_desc[p].length = static_cast<unsigned>(frames * frameBytes_);
        out += frames * frameBytes_;
    }
    u->buffer_length = static_cast<int>(out - urb.data.data());
    if (urb.frames) {
        if (dry) underruns_++; // also counts the regular end
        room_.notify_all();
    }
}

void UsbDac::takeFeedback(const uint8_t *data, int size) {
    if (size < 3) return;
    // Frames per (micro)frame: 10.14 at full speed, 16.16 at high speed. Devices mix the two up, so the size of the number decides.
    double v = le(data, std::min(size, 4)) / 65536.0;
    if (v <= 0) return;
    const double wanted = static_cast<double>(wireRate_) / (highSpeed_ ? 8000 : 1000);
    while (v > wanted * 1.6) v /= 2;
    while (v < wanted * 0.6) v *= 2;
    if (std::fabs(v / wanted - 1) > 0.02) return; // no crystal is that far off
    perPacket_ = v * (1 << (format_.interval - 1));
}

void UsbDac::loop() {
    ::setpriority(PRIO_PROCESS, 0, -19);
    const int perSecond = (highSpeed_ ? 8000 : 1000) >> (format_.interval - 1);
    const int packets = std::max(1, perSecond * kUrbMs / 1000);
    std::vector<std::unique_ptr<Urb>> urbs;
    const auto submit = [&](Urb &urb) {
        usbdevfs_urb *u = urb.raw();
        u->type = USBDEVFS_URB_TYPE_ISO;
        u->flags = USBDEVFS_URB_ISO_ASAP;
        u->status = u->actual_length = u->error_count = 0;
        u->buffer = urb.data.data();
        u->usercontext = &urb;
        if (::ioctl(fd_, USBDEVFS_SUBMITURB, u) == 0) return urb.busy = true;
        if (errno == ENODEV || errno == ESHUTDOWN) gone_ = true;
        return false;
    };
    for (int i = 0; i < kUrbs; i++) {
        urbs.push_back(std::make_unique<Urb>(packets, static_cast<size_t>(packets) * static_cast<size_t>(format_.packetBytes)));
        usbdevfs_urb *u = urbs.back()->raw();
        u->endpoint = static_cast<unsigned char>(format_.endpoint);
        u->number_of_packets = packets;
    }
    for (int i = 0; i < kFeedbackUrbs && format_.feedback; i++) {
        urbs.push_back(std::make_unique<Urb>(1, static_cast<size_t>(format_.feedbackBytes)));
        urbs.back()->feedback = true;
        usbdevfs_urb *u = urbs.back()->raw();
        u->endpoint = static_cast<unsigned char>(format_.feedback);
        u->number_of_packets = 1;
        u->buffer_length = format_.feedbackBytes;
        u->iso_frame_desc[0].length = static_cast<unsigned>(format_.feedbackBytes);
    }
    int failures = 0;
    for (auto &urb : urbs) {
        if (!urb->feedback) fill(*urb);
        if (!submit(*urb) && !urb->feedback) failures++;
    }
    if (failures == kUrbs) gone_ = true;
    int stalled = 0;
    while (!quit_ && !gone_) {
        pollfd p{fd_, POLLOUT, 0};
        const int ready = ::poll(&p, 1, 100);
        usbdevfs_urb *done = nullptr;
        bool any = false;
        int rc;
        while ((rc = ::ioctl(fd_, USBDEVFS_REAPURBNDELAY, &done)) == 0 && done) {
            any = true;
            Urb &urb = *static_cast<Urb *>(done->usercontext);
            urb.busy = false;
            if (urb.lost) continue;
            if (urb.feedback) {
                if (done->iso_frame_desc[0].status == 0) takeFeedback(urb.data.data(), static_cast<int>(done->iso_frame_desc[0].actual_length));
            } else {
                {
                    std::lock_guard<std::mutex> hold(lock_);
                    if (urb.epoch == epoch_) heard_ += urb.frames;
                }
                fill(urb);
            }
            submit(urb);
            if (gone_) break;
        }
        if (rc != 0 && (errno == ENODEV || errno == ESHUTDOWN)) gone_ = true;
        if (ready > 0 && !any && (p.revents & (POLLERR | POLLHUP))) gone_ = true;
        // two seconds without a sign of life: the cable or the device is in trouble
        stalled = any ? 0 : stalled + (ready == 0);
        if (stalled > 20) gone_ = true;
    }
    for (auto &urb : urbs) if (urb->busy) ::ioctl(fd_, USBDEVFS_DISCARDURB, urb->raw());
    const auto patience = std::chrono::steady_clock::now() + std::chrono::milliseconds(500);
    while (std::any_of(urbs.begin(), urbs.end(), [](const auto &u) { return u->busy; }) && std::chrono::steady_clock::now() < patience) {
        usbdevfs_urb *done = nullptr;
        if (::ioctl(fd_, USBDEVFS_REAPURBNDELAY, &done) == 0 && done) static_cast<Urb *>(done->usercontext)->busy = false;
        else if (errno == EAGAIN) ::usleep(2000);
        else break;
    }
    // the kernel may still report these later, so they have to stay in memory
    for (auto &urb : urbs)
        if (urb->busy) {
            urb->lost = true;
            lost_.push_back(std::move(urb));
        }
    room_.notify_all();
}

} // namespace faceplate
