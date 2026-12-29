// SPDX-License-Identifier: GPL-3.0-or-later
// A USB DAC made of software. It plugs itself into the emulator through the kernel's USB/IP host controller, answers like a
// real device and writes down everything it is sent. Needs root.
//   fake_dac <kind> <output file> [port]
// kinds: uac2 (high speed, 32 bit, asynchronous with feedback, up to 768 kHz, volume, DSD), uac2-24 (24 bit in 3 bytes, 1 ms packets),
//        uac1 (full speed, 16 and 24 bit up to 96 kHz, volume), uac1-old (full speed, 16 bit, 48 kHz only)
#include <algorithm>
#include <cerrno>
#include <cstdarg>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <deque>
#include <fcntl.h>
#include <poll.h>
#include <string>
#include <sys/socket.h>
#include <time.h>
#include <unistd.h>
#include <vector>

using Bytes = std::vector<uint8_t>;
static double now() {
    timespec t{};
    clock_gettime(CLOCK_MONOTONIC, &t);
    return static_cast<double>(t.tv_sec) + t.tv_nsec / 1e9;
}
static void say(const char *format, ...) {
    va_list args;
    va_start(args, format);
    std::vprintf(format, args);
    va_end(args);
    std::fflush(stdout);
}

struct Device {
    int version = 2, speed = 3, slot = 4, bits = 32, interval = 1;
    bool feedback = true, dsd = true, volume = true;
    std::vector<uint32_t> rates;
    double crystal = 1.0003; // runs a little fast, as real crystals do
};

static Device device;
static Bytes deviceDescriptor, configuration;
static std::string product;

static void add(Bytes &to, std::initializer_list<int> bytes) { for (int b : bytes) to.push_back(static_cast<uint8_t>(b)); }
static int packetOf(int slot) {
    const int perSecond = (device.speed == 3 ? 8000 : 1000) >> (device.interval - 1);
    return static_cast<int>(device.rates.back() / static_cast<uint32_t>(perSecond) + 2) * slot * 2;
}

static void describe() {
    add(deviceDescriptor, {18, 1, 0x00, 0x02, device.version == 2 ? 0xEF : 0, device.version == 2 ? 2 : 0, device.version == 2 ? 1 : 0, 64, 0x09, 0x12, 0x01, 0x00, 0, 1, 1, 2, 3, 1});
    Bytes c;
    const int streams = device.version == 2 ? (device.dsd ? 2 : 1) : (device.bits == 24 ? 2 : 1);
    const auto endpoint = [&](int slot) {
        const int size = packetOf(slot);
        add(c, {device.version == 2 ? 7 : 9, 5, 0x01, device.feedback ? 0x05 : 0x09, size & 0xFF, size >> 8, device.interval});
        if (device.version == 1) add(c, {0, 0});
        if (device.version == 2) add(c, {8, 0x25, 1, 0, 0, 0, 0, 0});
        else add(c, {7, 0x25, 1, device.rates.size() > 1 ? 1 : 0, 0, 0, 0});
        if (device.feedback) add(c, {7, 5, 0x81, 0x11, 4, 0, 4});
    };
    if (device.version == 2) {
        add(c, {8, 11, 0, 2, 1, 0, 0x20, 0});                       // interface association
        add(c, {9, 4, 0, 0, 0, 1, 1, 0x20, 0});                     // audio control
        Bytes u;
        add(u, {8, 0x24, 0x0A, 9, 0x03, 0x07, 0, 0});               // clock source 9, programmable
        add(u, {8, 0x24, 0x0A, 10, 0x01, 0x01, 0, 0});              // a second clock that is not in use
        add(u, {8, 0x24, 0x0B, 11, 2, 10, 9, 0x03, 0});             // selector 11: input 2, that is clock 9 (one byte is patched below)
        u[16] = 9;
        add(u, {17, 0x24, 0x02, 1, 0x01, 0x01, 0, 11, 2, 3, 0, 0, 0, 0, 0, 0, 0}); // USB streaming in
        add(u, {18, 0x24, 0x06, 2, 1, 0x03, 0, 0, 0, 0x0C, 0, 0, 0, 0x0C, 0, 0, 0, 0}); // volume
        add(u, {12, 0x24, 0x03, 3, 0x02, 0x03, 0, 2, 11, 0, 0, 0}); // headphones
        const int total = 9 + static_cast<int>(u.size());
        add(c, {9, 0x24, 1, 0x00, 0x02, 0x08, total & 0xFF, total >> 8, 0});
        c.insert(c.end(), u.begin(), u.end());
        add(c, {9, 4, 1, 0, 0, 1, 2, 0x20, 0});
        for (int alt = 1; alt <= streams; alt++) {
            const bool raw = alt == 2;
            add(c, {9, 4, 1, alt, device.feedback ? 2 : 1, 1, 2, 0x20, 0});
            add(c, {16, 0x24, 1, 1, 0, 1, raw ? 0 : 1, 0, 0, raw ? 0x80 : 0, 2, 3, 0, 0, 0, 0});
            add(c, {6, 0x24, 2, 1, device.slot, device.bits});
            endpoint(device.slot);
        }
    } else {
        add(c, {9, 4, 0, 0, 0, 1, 1, 0, 0});
        Bytes u;
        add(u, {12, 0x24, 2, 1, 0x01, 0x01, 0, 2, 3, 0, 0, 0});
        if (device.volume) add(u, {10, 0x24, 6, 2, 1, 1, 0x01, 0x02, 0x02, 0});
        add(u, {9, 0x24, 3, 3, 0x01, 0x03, 0, device.volume ? 2 : 1, 0});
        const int total = 9 + static_cast<int>(u.size());
        add(c, {9, 0x24, 1, 0x00, 0x01, total, 0, 1, 1});
        c.insert(c.end(), u.begin(), u.end());
        add(c, {9, 4, 1, 0, 0, 1, 2, 0, 0});
        for (int alt = 1; alt <= streams; alt++) {
            const int slot = alt == 1 ? 2 : 3;
            add(c, {9, 4, 1, alt, 1, 1, 2, 0, 0});
            add(c, {7, 0x24, 1, 1, 1, 1, 0});
            add(c, {8 + 3 * static_cast<int>(device.rates.size()), 0x24, 2, 1, 2, slot, slot * 8, static_cast<int>(device.rates.size())});
            for (uint32_t r : device.rates) add(c, {static_cast<int>(r & 0xFF), static_cast<int>(r >> 8 & 0xFF), static_cast<int>(r >> 16)});
            endpoint(slot);
        }
    }
    const int total = 9 + static_cast<int>(c.size());
    add(configuration, {9, 2, total & 0xFF, total >> 8, 2, 1, 0, 0x80, 50});
    configuration.insert(configuration.end(), c.begin(), c.end());
}

struct Submit {
    uint32_t seq = 0, devid = 0, direction = 0, endpoint = 0;
    int length = 0, startFrame = 0, packets = 0;
    uint8_t setup[8] = {};
    Bytes data;
    std::vector<uint32_t> lengths, offsets;
    double due = 0;
};

static int alt = 0;
static double outEnd = 0, started = 0, consumed = 0, received = 0, lowest = 1e9, highest = -1e9;
static uint32_t streamRate = 0;
static void report() {
    if (received > streamRate * 0.6) say("stream of %.1f s at %u Hz over, buffer %.1f to %.1f ms\n", received / streamRate, streamRate, lowest / streamRate * 1000, highest / streamRate * 1000);
    received = 0;
}
static uint32_t rate = 48000, otherClock = 44100;
static int16_t volumes[3] = {0, -10 * 256, -10 * 256};
static FILE *capture;

static bool answer(const Submit &s, Bytes &reply) {
    const int type = s.setup[0], request = s.setup[1], value = s.setup[2] | s.setup[3] << 8, index = s.setup[4] | s.setup[5] << 8;
    const auto put = [&](uint32_t v, int bytes) { for (int i = 0; i < bytes; i++) reply.push_back(static_cast<uint8_t>(v >> (8 * i))); };
    const auto got = [&] { uint32_t v = 0; for (size_t i = 0; i < s.data.size() && i < 4; i++) v |= static_cast<uint32_t>(s.data[i]) << (8 * i); return v; };
    if (type == 0x80 && request == 6) {
        if (value >> 8 == 1) reply = deviceDescriptor;
        else if (value >> 8 == 2) reply = configuration;
        else if (value >> 8 == 3) {
            const char *names[] = {"", "Faceplate", product.c_str(), "0001"};
            const int which = value & 0xFF;
            if (which > 3) return false;
            if (which == 0) add(reply, {4, 3, 9, 4});
            else {
                const std::string n = names[which];
                add(reply, {static_cast<int>(2 + 2 * n.size()), 3});
                for (char ch : n) add(reply, {ch, 0});
            }
        } else return false;
        return true;
    }
    if (type == 0x80 && request == 8) { put(1, 1); return true; }
    if (type == 0x80 && request == 0) { put(0, 2); return true; }
    if (type == 0x81 && request == 10) { put(index == 1 ? static_cast<uint32_t>(alt) : 0, 1); return true; }
    if (type == 0x00 && request == 9) return true;
    if (type == 0x01 && request == 11) {
        if (index == 1) { if (value == 0) report(); alt = value; say("alt %d\n", alt); }
        return true;
    }
    if (type == 0x02 || type == 0x01 || type == 0x00) return true;
    const int unit = index >> 8, control = value >> 8, channel = value & 0xFF;
    if (device.version == 2 && (unit == 9 || unit == 10) && control == 1) {
        uint32_t &clock = unit == 9 ? rate : otherClock;
        if (type == 0xA1 && request == 1) { put(clock, 4); return true; }
        if (type == 0xA1 && request == 2) {
            if (unit == 10) { put(1, 2); put(clock, 4); put(clock, 4); put(0, 4); return true; }
            put(static_cast<uint32_t>(device.rates.size()), 2);
            for (uint32_t r : device.rates) { put(r, 4); put(r, 4); put(0, 4); }
            return true;
        }
        if (type == 0x21 && request == 1 && unit == 9) {
            if (std::find(device.rates.begin(), device.rates.end(), got()) == device.rates.end()) return false;
            rate = got();
            say("rate %u\n", rate);
            return true;
        }
        return false;
    }
    if (device.version == 2 && (unit == 9 || unit == 10) && control == 2) { put(1, 1); return type == 0xA1; } // clock valid
    if (device.version == 2 && unit == 11 && control == 1) { put(2, 1); return true; }
    if (unit == 2 && control == 2 && device.volume && channel >= 1 && channel <= 2) {
        if (type == 0x21 && request == 1) { volumes[channel] = static_cast<int16_t>(got()); say("volume %d %.2f\n", channel, volumes[channel] / 256.0); return true; }
        if (type == 0xA1 && (request == 0x81 || (request == 1 && device.version == 2))) { put(static_cast<uint16_t>(volumes[channel]), 2); return true; }
        if (type == 0xA1 && request == 2) { put(1, 2); put(static_cast<uint16_t>(-100 * 256), 2); put(0, 2); put(128, 2); return true; }
        if (type == 0xA1 && request == 0x82) { put(static_cast<uint16_t>(-60 * 256), 2); return true; }
        if (type == 0xA1 && request == 0x83) { put(0, 2); return true; }
        if (type == 0xA1 && request == 0x84) { put(256, 2); return true; }
    }
    if (unit == 2 && control == 1) { if (type & 0x80) put(0, 1); return true; } // mute
    if (type == 0x22 && request == 1) { rate = got() & 0xFFFFFF; say("rate %u\n", rate); return true; }
    if (type == 0xA2) { put(rate, 3); return true; }
    say("unknown request %02x %02x %04x %04x\n", type, request, value, index);
    return false;
}

static bool full(int fd, void *data, size_t size, bool out) {
    auto *p = static_cast<uint8_t *>(data);
    while (size) {
        const ssize_t n = out ? ::send(fd, p, size, MSG_NOSIGNAL) : ::recv(fd, p, size, 0);
        if (n <= 0) return false;
        p += n;
        size -= static_cast<size_t>(n);
    }
    return true;
}
static uint32_t swap(uint32_t v) { return __builtin_bswap32(v); }

static bool reply(int fd, const Submit &s, int status, int actual, const Bytes &data, const std::vector<uint32_t> &actuals) {
    uint32_t h[12] = {swap(3), swap(s.seq), 0, 0, 0, swap(static_cast<uint32_t>(status)), swap(static_cast<uint32_t>(actual)), swap(static_cast<uint32_t>(s.startFrame)), swap(static_cast<uint32_t>(s.packets)), 0, 0, 0};
    Bytes all(reinterpret_cast<uint8_t *>(h), reinterpret_cast<uint8_t *>(h) + 48);
    all.insert(all.end(), data.begin(), data.end());
    for (size_t i = 0; i < s.lengths.size(); i++) {
        const uint32_t d[4] = {swap(s.offsets[i]), swap(s.lengths[i]), swap(actuals[i]), 0};
        all.insert(all.end(), reinterpret_cast<const uint8_t *>(d), reinterpret_cast<const uint8_t *>(d) + 16);
    }
    return full(fd, all.data(), all.size(), true);
}

int main(int argc, char **argv) {
    const std::string kind = argc > 1 ? argv[1] : "uac2";
    if (argc < 3) { say("usage: fake_dac uac2|uac2-24|uac1|uac1-old <output file> [port]\n"); return 2; }
    if (kind == "uac2") device.rates = {44100, 48000, 88200, 96000, 176400, 192000, 352800, 384000, 705600, 768000};
    else if (kind == "uac2-24") {
        device.rates = {44100, 48000, 88200, 96000};
        device.slot = 3; device.bits = 24; device.interval = 4; device.dsd = false; device.crystal = 0.9997;
    } else if (kind == "uac1") {
        device.rates = {44100, 48000, 88200, 96000};
        device.version = 1; device.speed = 2; device.bits = 24; device.feedback = false; device.crystal = 1;
    } else {
        device.rates = {48000};
        device.version = 1; device.speed = 2; device.bits = 16; device.feedback = false; device.volume = false; device.crystal = 1;
    }
    product = "Virtual DAC " + kind;
    describe();
    capture = std::fopen(argv[2], "wb");
    int pair[2];
    if (!capture || ::socketpair(AF_UNIX, SOCK_STREAM, 0, pair) != 0) { say("no file or socket\n"); return 1; }
    const int size = 4 << 20;
    for (int fd : pair) for (int option : {SO_SNDBUF, SO_RCVBUF}) ::setsockopt(fd, SOL_SOCKET, option, &size, sizeof size);
    const int attach = ::open("/sys/devices/platform/vhci_hcd.0/attach", O_WRONLY);
    char text[64];
    const int n = std::snprintf(text, sizeof text, "%s %d 65538 %d", argc > 3 ? argv[3] : "0", pair[1], device.speed);
    if (attach < 0 || ::write(attach, text, static_cast<size_t>(n)) != n) { say("cannot attach: %s\n", std::strerror(errno)); return 1; }
    ::close(attach);
    ::close(pair[1]);
    say("attached %s\n", kind.c_str());

    const int fd = pair[0];
    std::deque<Submit> waiting;         // isochronous transfers, finished when their time has passed
    double inEnd = 0;
    int64_t bytes = 0;
    for (;;) {
        double wait = 1;
        for (const Submit &s : waiting) wait = std::min(wait, s.due - now());
        pollfd p{fd, POLLIN, 0};
        ::poll(&p, 1, std::max(0, static_cast<int>(wait * 1000 + 0.5)));
        for (size_t i = 0; i < waiting.size();) {
            Submit &s = waiting[i];
            if (s.due > now() + 0.0003) { i++; continue; }
            if (s.direction) {
                // how many frames per microframe (16.16) or frame (10.14) the crystal really wants
                const double exact = rate * device.crystal / (device.speed == 3 ? 8000 : 1000);
                const auto v = static_cast<uint32_t>(exact * (device.speed == 3 ? 65536 : 16384) + 0.5);
                const int each = device.speed == 3 ? 4 : 3;
                Bytes data;
                std::vector<uint32_t> actual;
                for (size_t k = 0; k < s.lengths.size(); k++) {
                    for (int b = 0; b < each; b++) data.push_back(static_cast<uint8_t>(v >> (8 * b)));
                    actual.push_back(static_cast<uint32_t>(each));
                }
                if (!reply(fd, s, 0, static_cast<int>(data.size()), data, actual)) goto over;
            } else if (!reply(fd, s, 0, s.length, {}, s.lengths)) goto over;
            waiting.erase(waiting.begin() + static_cast<ptrdiff_t>(i));
        }
        if (!(p.revents & (POLLIN | POLLHUP | POLLERR))) continue;
        uint32_t h[12];
        if (!full(fd, h, 48, false)) break;
        Submit s;
        s.seq = swap(h[1]);
        s.direction = swap(h[3]);
        s.endpoint = swap(h[4]);
        if (swap(h[0]) == 2) { // unlink
            const uint32_t victim = swap(h[5]);
            int status = 0;
            for (size_t i = 0; i < waiting.size(); i++)
                if (waiting[i].seq == victim) { waiting.erase(waiting.begin() + static_cast<ptrdiff_t>(i)); status = -ECONNRESET; break; }
            uint32_t r[12] = {swap(4), swap(s.seq), 0, 0, 0, swap(static_cast<uint32_t>(status))};
            if (!full(fd, r, 48, true)) break;
            continue;
        }
        s.length = static_cast<int>(swap(h[6]));
        s.startFrame = static_cast<int>(swap(h[7]));
        s.packets = static_cast<int>(swap(h[8]));
        std::memcpy(s.setup, &h[10], 8);
        if (!s.direction && s.length > 0) {
            s.data.resize(static_cast<size_t>(s.length));
            if (!full(fd, s.data.data(), s.data.size(), false)) break;
        }
        if (s.packets > 0 && s.endpoint) {
            for (int i = 0; i < s.packets; i++) {
                uint32_t d[4];
                if (!full(fd, d, 16, false)) goto over;
                s.offsets.push_back(swap(d[0]));
                s.lengths.push_back(swap(d[1]));
            }
        }
        if (s.endpoint == 0) {
            Bytes data;
            const bool ok = answer(s, data);
            const size_t asked = s.setup[6] | s.setup[7] << 8;
            if (data.size() > asked) data.resize(asked);
            if (!s.direction) data.clear();
            s.packets = 0;
            if (!reply(fd, s, ok ? 0 : -EPIPE, ok ? (s.direction ? static_cast<int>(data.size()) : s.length) : 0, ok ? data : Bytes(), {})) break;
            continue;
        }
        {
            const int interval = s.direction ? (device.speed == 3 ? 4 : 1) : device.interval;
            const double lasts = s.packets * (1 << (interval - 1)) / (device.speed == 3 ? 8000.0 : 1000.0);
            double &end = s.direction ? inEnd : outEnd;
            const double t = now();
            if (!s.direction) {
                const int slot = device.version == 1 ? alt + 1 : device.slot;
                if (received == 0) { // a new stream
                    started = t;
                    streamRate = rate;
                    consumed = 0;
                    lowest = 1e9;
                    highest = -1e9;
                }
                std::fwrite(s.data.data(), 1, s.data.size(), capture);
                std::fflush(capture);
                bytes += s.length;
                received += s.length / (2.0 * slot);
                consumed = (std::max(t, end) + lasts - started) * rate * device.crystal;
                if (t - started > 0.5) { // what a real device would have in its buffer
                    lowest = std::min(lowest, received - consumed);
                    highest = std::max(highest, received - consumed);
                }
            }
            s.due = end = std::max(t, end) + lasts;
            waiting.push_back(std::move(s));
        }
    }
over:
    report();
    say("unplugged after %lld bytes\n", static_cast<long long>(bytes));
    std::fclose(capture);
    return 0;
}
