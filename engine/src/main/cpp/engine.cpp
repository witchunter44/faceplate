// SPDX-License-Identifier: GPL-3.0-or-later
#include "engine.h"
#include "dsd.h"

#include <algorithm>
#include <cmath>
#include <cstring>

extern "C" {
#include <libavutil/channel_layout.h>
#include <libavutil/opt.h>
#include <libswresample/swresample.h>
}

namespace faceplate {
namespace {
constexpr int kChunk = 2048;
constexpr size_t kRing = 1 << 17; // almost three seconds at 48 kHz, more than any output buffer
} // namespace

Engine::Engine(int outputRate, bool raw)
    : rate_(outputRate), raw_(raw), equalizer_(outputRate), linear_(outputRate), limiter_(outputRate), ring_(kRing, 0.f) {
    worker_ = std::thread([this] { work(); });
}

Engine::~Engine() {
    {
        std::lock_guard<std::mutex> hold(lock_);
        quit_ = true;
    }
    wakeWorker_.notify_all();
    wakeReader_.notify_all();
    worker_.join();
    swr_free(&swr_);
}

void Engine::clearQueue() {
    queue_.clear();
    queuedFrames_ = 0;
    fade_ = {};
    resetFilters_ = true;
    markNeeded_ = true;
    generation_++;
}

void Engine::play(std::unique_ptr<Decoder> decoder, int64_t serial, float gain, int64_t startMs) {
    Track old, oldNext; // closed after the lock is released
    {
        std::lock_guard<std::mutex> hold(lock_);
        old = std::move(current_);
        oldNext = std::move(next_);
        clearQueue();
        marks_.clear();
        current_ = {std::move(decoder), serial, gain};
        next_ = {};
        fadeFrames_ = 0;
        seekMs_ = startMs > 0 ? startMs : -1;
        decodedFrames_ = 0;
        resetResampler_ = true;
        sourceEnded_ = finished_ = !current_.decoder;
    }
    wakeWorker_.notify_all();
}

void Engine::setNext(int64_t after, std::unique_ptr<Decoder> decoder, int64_t serial, float gain, int fadeMs) {
    Track old, oldNext;
    {
        std::lock_guard<std::mutex> hold(lock_);
        oldNext = std::move(next_);
        next_ = {std::move(decoder), serial, gain};
        if ((current_.decoder || decoding_) && current_.serial != after) {
            // The decoder has already run into the previous follow-up: take that audio back
            old = std::move(current_);
            int64_t taken = 0;
            while (!queue_.empty() && queue_.back().serial != after) {
                taken += static_cast<int64_t>(queue_.back().samples.size() / 2 - queue_.back().used);
                queue_.pop_back();
            }
            queuedFrames_ -= taken;
            const auto over = static_cast<size_t>(std::max<int64_t>(0, fade_.pushed - taken)); // part of the overlap that is already out
            if (fade_.serial == after && 2 * over < fade_.tail.size()) {
                const int64_t length = static_cast<int64_t>(fade_.tail.size() / 2 - over);
                queue_.push_back({after, fade_.positionMs + static_cast<int64_t>(over) * 1000 / rate_, std::vector<float>(fade_.tail.begin() + static_cast<ptrdiff_t>(2 * over), fade_.tail.end())});
                queuedFrames_ += length;
            }
            fade_ = {};
            generation_++;
            current_ = {nullptr, after, 1};
            sourceEnded_ = true;
        }
        if (next_.decoder) finished_ = false;
        fadeFrames_ = next_.decoder && !raw_ ? static_cast<int64_t>(fadeMs) * rate_ / 1000 : 0;
    }
    wakeWorker_.notify_all();
}

void Engine::setGain(int64_t serial, float gain) {
    std::lock_guard<std::mutex> hold(lock_);
    if (current_.serial == serial) current_.gain = gain;
    if (next_.decoder && next_.serial == serial) next_.gain = gain;
}

void Engine::seek(int64_t ms) {
    {
        std::lock_guard<std::mutex> hold(lock_);
        if (!current_.decoder && !decoding_) return;
        clearQueue();
        marks_.clear();
        seekMs_ = std::max<int64_t>(0, ms);
        resetResampler_ = true;
        sourceEnded_ = finished_ = false;
    }
    wakeWorker_.notify_all();
}

void Engine::stop() { play(nullptr, -1, 1, 0); }

int64_t Engine::decodingSerial() {
    std::lock_guard<std::mutex> hold(lock_);
    return current_.serial;
}

void Engine::push(int64_t serial, int64_t positionMs, const float *samples, int frames) {
    if (frames <= 0) return;
    queue_.push_back({serial, positionMs, std::vector<float>(samples, samples + 2 * static_cast<size_t>(frames)), 0});
    queuedFrames_ += frames;
    if (fade_.serial < 0 || serial == fade_.serial) return;
    fade_.pushed += frames;
    std::vector<float> &s = queue_.back().samples;
    const size_t length = fade_.tail.size() / 2;
    for (size_t i = 0; i < static_cast<size_t>(frames) && fade_.mixed < length; i++, fade_.mixed++) {
        // equal power: two different pieces of music keep their common loudness
        const float t = (static_cast<float>(fade_.mixed) + 0.5f) / static_cast<float>(length) * 1.5707963f, in = std::sin(t), out = std::cos(t);
        s[2 * i] = s[2 * i] * in + fade_.tail[2 * fade_.mixed] * out;
        s[2 * i + 1] = s[2 * i + 1] * in + fade_.tail[2 * fade_.mixed + 1] * out;
    }
}

/** Takes the last seconds of the finished track back out of the queue, to be mixed into the one that follows. */
void Engine::beginFade(int64_t serial, int64_t frames) {
    if (swr_ && !resetResampler_) {
        const auto rest = resample(nullptr, 0, swrRate_);
        push(serial, swrRate_ ? decodedFrames_ * 1000 / swrRate_ : 0, rest.data(), static_cast<int>(rest.size() / 2));
    }
    resetResampler_ = true;
    int64_t there = 0;
    for (auto b = queue_.rbegin(); b != queue_.rend() && b->serial == serial; ++b) there += static_cast<int64_t>(b->samples.size() / 2 - b->used);
    frames = std::min(frames, there);
    fade_ = {};
    if (frames < rate_ / 10) return;
    std::vector<float> tail(2 * static_cast<size_t>(frames));
    int64_t left = frames;
    while (left > 0) {
        Block &b = queue_.back();
        const auto n = std::min<int64_t>(left, static_cast<int64_t>(b.samples.size() / 2 - b.used));
        left -= n;
        const size_t keep = b.samples.size() - 2 * static_cast<size_t>(n);
        std::copy(b.samples.begin() + static_cast<ptrdiff_t>(keep), b.samples.end(), tail.begin() + static_cast<ptrdiff_t>(2 * left));
        fade_.positionMs = b.positionMs + static_cast<int64_t>(keep / 2) * 1000 / rate_;
        b.samples.resize(keep);
        if (b.samples.size() / 2 <= b.used) queue_.pop_back();
    }
    queuedFrames_ -= frames;
    fade_.serial = serial;
    fade_.tail = std::move(tail);
}

std::vector<float> Engine::resample(const float *in, int frames, int rate) {
    if (resetResampler_ || rate != swrRate_) {
        std::vector<float> tail;
        if (swr_ && !resetResampler_) tail = resample(nullptr, 0, swrRate_); // the previous track still has a few samples inside
        swr_free(&swr_);
        resetResampler_ = false;
        swrRate_ = rate;
        if (rate != rate_ && rate > 0) {
            const AVChannelLayout stereo = AV_CHANNEL_LAYOUT_STEREO;
            swr_alloc_set_opts2(&swr_, &stereo, AV_SAMPLE_FMT_FLT, rate_, &stereo, AV_SAMPLE_FMT_FLT, rate, 0, nullptr);
            av_opt_set_int(swr_, "filter_size", 64, 0);
            av_opt_set_int(swr_, "phase_shift", 10, 0);
            av_opt_set_double(swr_, "cutoff", 0.97, 0);
            if (swr_init(swr_) < 0) swr_free(&swr_);
        }
        auto body = resample(in, frames, rate);
        tail.insert(tail.end(), body.begin(), body.end());
        return tail;
    }
    if (!swr_) return rate == rate_ && in ? std::vector<float>(in, in + 2 * static_cast<size_t>(frames)) : std::vector<float>();
    std::vector<float> out(2 * static_cast<size_t>(std::max(0, swr_get_out_samples(swr_, frames)) + 64));
    auto *o = reinterpret_cast<uint8_t *>(out.data());
    const auto *i = reinterpret_cast<const uint8_t *>(in);
    const int n = swr_convert(swr_, &o, static_cast<int>(out.size() / 2), in ? &i : nullptr, frames);
    out.resize(2 * static_cast<size_t>(std::max(0, n)));
    return out;
}

void Engine::decodeSome(std::unique_lock<std::mutex> &hold) {
    // The decoder is used without the lock: opening the lock lets the interface seek or replace the track meanwhile,
    // and the generation number tells whether the result is still wanted.
    Track track = std::move(current_);
    current_ = {nullptr, track.serial, track.gain, track.gainNow};
    const uint64_t generation = generation_;
    const int64_t seekTo = seekMs_;
    seekMs_ = -1;
    decoding_ = true;
    hold.unlock();

    if (seekTo >= 0) track.decoder->seek(seekTo);
    float in[2 * kChunk];
    const int n = track.decoder->read(in, kChunk);
    if (!raw_) {
        if (track.gainNow < 0) track.gainNow = track.gain;
        const float from = track.gainNow, d = track.gain - from;
        track.gainNow = std::fabs(d) < 0.0005f ? track.gain : from + d * 0.06f;
        if (from != 1 || track.gainNow != 1)
            for (int i = 0; i < n; i++) {
                const float g = from + (track.gainNow - from) * static_cast<float>(i + 1) / static_cast<float>(n);
                in[2 * i] *= g;
                in[2 * i + 1] *= g;
            }
    }
    const int rate = track.decoder->info().sampleRate;

    hold.lock();
    decoding_ = false;
    if (current_.decoder || current_.serial != track.serial || (generation != generation_ && seekMs_ < 0)) {
        hold.unlock();
        track.decoder.reset();
        hold.lock();
        return;
    }
    track.gain = current_.gain;
    current_ = std::move(track);
    if (seekTo >= 0) decodedFrames_ = seekTo * rate / 1000;
    if (generation != generation_) return; // another seek came in: the audio is stale, the decoder is not
    if (n > 0) {
        const auto out = resample(in, n, rate);
        push(current_.serial, decodedFrames_ * 1000 / rate, out.data(), static_cast<int>(out.size() / 2));
        decodedFrames_ += n;
    } else {
        sourceEnded_ = true;
        if (fade_.serial >= 0 && 2 * fade_.mixed < fade_.tail.size()) {
            // shorter than the overlap: the previous track fades out alone
            const std::vector<float> silence(fade_.tail.size() - 2 * fade_.mixed);
            push(current_.serial, rate > 0 ? decodedFrames_ * 1000 / rate : 0, silence.data(), static_cast<int>(silence.size() / 2));
        }
    }
    wakeReader_.notify_all();
}

void Engine::work() {
    std::unique_lock<std::mutex> hold(lock_);
    while (!quit_) {
        if (sourceEnded_ && next_.decoder) {
            const int64_t last = current_.serial;
            if (fadeFrames_ > 0) beginFade(last, fadeFrames_);
            else fade_ = {};
            Track old = std::move(current_);
            current_ = std::move(next_);
            next_ = {};
            decodedFrames_ = 0;
            sourceEnded_ = finished_ = false;
            hold.unlock();
            old.decoder.reset();
            hold.lock();
            continue;
        }
        if (!sourceEnded_ && current_.decoder && (seekMs_ >= 0 || queuedFrames_ < 2ll * rate_ + fadeFrames_)) {
            decodeSome(hold);
            continue;
        }
        if (sourceEnded_ && !finished_ && queuedFrames_ < rate_ / 4) {
            // Nothing follows and the end is near: let the last samples out of the resampler
            if (swr_ && !resetResampler_) {
                const auto tail = resample(nullptr, 0, swrRate_);
                push(current_.serial, swrRate_ ? decodedFrames_ * 1000 / swrRate_ : 0, tail.data(), static_cast<int>(tail.size() / 2));
            }
            resetResampler_ = true;
            finished_ = true;
            wakeReader_.notify_all();
            continue;
        }
        wakeWorker_.wait(hold);
    }
}

int Engine::pull(float *out, int frames) {
    std::unique_lock<std::mutex> hold(lock_);
    if (resetFilters_) {
        resetFilters_ = false;
        if (held_ > 0) linear_.reset();
        held_ = 0;
        draining_ = false;
    }
    if (queue_.empty() && !finished_) wakeReader_.wait_for(hold, std::chrono::milliseconds(40), [this] { return !queue_.empty() || finished_ || quit_; });
    if (queue_.empty()) return finished_ ? -1 : 0;
    int done = 0;
    while (done < frames && !queue_.empty()) {
        Block &b = queue_.front();
        if (markNeeded_ || b.serial != heardSerial_) {
            marks_.push_back({rendered_ + held_ + done, b.serial, b.positionMs + static_cast<int64_t>(b.used) * 1000 / rate_});
            heardSerial_ = b.serial;
            markNeeded_ = false;
        }
        const auto n = std::min(static_cast<size_t>(frames - done), b.samples.size() / 2 - b.used);
        std::memcpy(out + 2 * done, b.samples.data() + 2 * b.used, 2 * n * sizeof(float));
        b.used += n;
        done += static_cast<int>(n);
        queuedFrames_ -= static_cast<int64_t>(n);
        if (b.used == b.samples.size() / 2) queue_.pop_front();
    }
    if (queuedFrames_ < 2ll * rate_ + fadeFrames_) wakeWorker_.notify_one();
    return done;
}

int Engine::render(float *out, int frames) {
    int done = 0;
    const bool linear = linearWanted_ && !direct_ && !raw_;
    if (!linear && held_ > 0) draining_ = true;
    if (linear && !draining_) {
        // The filter answers late. Filling it first, without handing anything out, keeps the clock and the display right.
        float scratch[2 * 512];
        while (held_ < linear_.latency()) {
            const int n = pull(scratch, std::min(512, linear_.latency() - held_));
            if (n == 0 || (n < 0 && held_ == 0)) return n;
            if (n < 0) break;
            linear_.process(scratch, n);
            held_ += n;
        }
    }
    if (!draining_) {
        done = pull(out, frames);
        if (done < 0 && held_ > 0) draining_ = true;
        else if (done <= 0) return done;
        else if (linear) linear_.process(out, done);
    }
    if (draining_) {
        // nothing follows, or the filter is no longer wanted: hand out what it still holds
        done = std::min(frames, held_);
        std::memset(out, 0, 2 * static_cast<size_t>(done) * sizeof(float));
        linear_.process(out, done);
        held_ -= done;
        if (held_ == 0) {
            linear_.reset();
            draining_ = false;
        }
    }
    if (!raw_ && !direct_) {
        equalizer_.process(out, done);
        limiter_.process(out, done);
    }
    {
        std::lock_guard<std::mutex> hold(ringLock_);
        for (int i = 0; i < done; i++) {
            float &heard = ring_[static_cast<size_t>(ringEnd_ + i) % kRing];
            // the share of ones in a stretch of DSD is its level
            if (raw_) heard = static_cast<float>(__builtin_popcount(dsdBits(out[2 * i])) + __builtin_popcount(dsdBits(out[2 * i + 1])) - 16) / 8.f;
            else heard = 0.5f * (out[2 * i] + out[2 * i + 1]);
        }
        ringEnd_ += done;
    }
    const float l = left_, r = right_;
    if (!raw_ && (l != 1 || r != 1 || nowLeft_ != 1 || nowRight_ != 1)) {
        const float dl = (l - nowLeft_) / static_cast<float>(done), dr = (r - nowRight_) / static_cast<float>(done);
        for (int i = 0; i < done; i++) {
            out[2 * i] *= nowLeft_ += dl;
            out[2 * i + 1] *= nowRight_ += dr;
        }
        nowLeft_ = l;
        nowRight_ = r;
    }
    rendered_ += done;
    return done;
}

bool Engine::nextMark(Mark &mark) {
    std::lock_guard<std::mutex> hold(lock_);
    if (marks_.empty()) return false;
    mark = marks_.front();
    marks_.pop_front();
    return true;
}

void Engine::setVolume(float volume, float balance) {
    const float v = std::clamp(volume, 0.f, 1.f), b = std::clamp(balance, -1.f, 1.f);
    left_ = v * v * std::min(1.f, 1 - b);
    right_ = v * v * std::min(1.f, 1 + b);
}

void Engine::window(int64_t outFrame, float *out, int count) {
    std::lock_guard<std::mutex> hold(ringLock_);
    const int64_t end = std::min(outFrame, ringEnd_);
    for (int i = 0; i < count; i++) {
        const int64_t at = end - count + i;
        out[i] = at >= 0 && at > ringEnd_ - static_cast<int64_t>(kRing) ? ring_[static_cast<size_t>(at) % kRing] : 0.f;
    }
}

void Engine::spectrum(int64_t outFrame, float *bars, int count) {
    float samples[Spectrum::kSize];
    window(outFrame, samples, Spectrum::kSize);
    spectrum_.bars(samples, rate_, bars, count);
}

void Engine::scope(int64_t outFrame, float *points, int count) {
    std::vector<float> samples(static_cast<size_t>(count) * 8);
    window(outFrame, samples.data(), static_cast<int>(samples.size()));
    for (int i = 0; i < count; i++) points[i] = samples[static_cast<size_t>(i) * 8];
}

} // namespace faceplate
