// SPDX-License-Identifier: GPL-3.0-or-later
#include "dsp.h"

#include <algorithm>
#include <cmath>

namespace faceplate {
namespace {
constexpr double kPi = 3.14159265358979323846;
double fromDb(double db) { return std::pow(10.0, db / 20.0); }
constexpr double kMaxFilterDb = 30;
constexpr int kStep = 64; // frames between two steps of a gliding slider
} // namespace

// ---------------------------------------------------------------- equalizer

Equalizer::Equalizer(int sampleRate) : rate_(sampleRate) {
    for (int i = 0; i < kBands; i++) {
        const double hz = std::min(kBandHz[i], rate_ * 0.45);
        // Each band reaches half way to its neighbours. The two outer ones have a free side and open up there.
        const double below = i > 0 ? std::log2(kBandHz[i] / kBandHz[i - 1]) : 1.5;
        const double above = i < kBands - 1 ? std::log2(kBandHz[i + 1] / kBandHz[i]) : 1.0;
        const double octaves = (below + above) / 2;
        const double w = 2 * kPi * hz / rate_;
        filters_[i].cosW = std::cos(w);
        filters_[i].alpha = std::sin(w) * std::sinh(std::log(2.0) / 2 * octaves * w / std::sin(w));
    }
    // How much one dB on band j lifts frequency i; its inverse drives the solver
    double m[kBands][2 * kBands];
    for (int i = 0; i < kBands; i++)
        for (int j = 0; j < kBands; j++) {
            m[i][j] = bandDb(filters_[j], 6, std::min(kBandHz[i], rate_ * 0.45), rate_) / 6;
            m[i][kBands + j] = i == j;
        }
    for (int c = 0; c < kBands; c++) {
        int pivot = c;
        for (int r = c + 1; r < kBands; r++)
            if (std::fabs(m[r][c]) > std::fabs(m[pivot][c])) pivot = r;
        for (int k = 0; k < 2 * kBands; k++) std::swap(m[c][k], m[pivot][k]);
        const double p = m[c][c];
        for (double &v : m[c]) v /= p;
        for (int r = 0; r < kBands; r++) {
            if (r == c) continue;
            const double q = m[r][c];
            for (int k = 0; k < 2 * kBands; k++) m[r][k] -= q * m[c][k];
        }
    }
    for (int i = 0; i < kBands; i++)
        for (int j = 0; j < kBands; j++) inverse_[i][j] = m[i][kBands + j];
}

void Equalizer::design(Filter &f, double gainDb) {
    const double a = std::pow(10.0, gainDb / 40.0);
    const double a0 = 1 + f.alpha / a;
    f.b0 = (1 + f.alpha * a) / a0;
    f.b1 = -2 * f.cosW / a0;
    f.b2 = (1 - f.alpha * a) / a0;
    f.a1 = f.b1;
    f.a2 = (1 - f.alpha / a) / a0;
}

double Equalizer::bandDb(const Filter &shape, double gainDb, double hz, int rate) {
    Filter f;
    f.cosW = shape.cosW;
    f.alpha = shape.alpha;
    design(f, gainDb);
    const double w = 2 * kPi * hz / rate, c1 = std::cos(w), s1 = std::sin(w), c2 = std::cos(2 * w), s2 = std::sin(2 * w);
    const double nr = f.b0 + f.b1 * c1 + f.b2 * c2, ni = f.b1 * s1 + f.b2 * s2;
    const double dr = 1 + f.a1 * c1 + f.a2 * c2, di = f.a1 * s1 + f.a2 * s2;
    return 10 * std::log10((nr * nr + ni * ni) / (dr * dr + di * di));
}

Equalizer::Gains Equalizer::solve(const Gains &wanted) const {
    Gains g = wanted, best = wanted;
    double bestError = 1e9;
    for (int round = 0; round < 40; round++) {
        Gains error{};
        double worst = 0;
        for (int i = 0; i < kBands; i++) {
            const double hz = std::min(kBandHz[i], rate_ * 0.45);
            double have = 0;
            for (int j = 0; j < kBands; j++) have += bandDb(filters_[j], g[j], hz, rate_);
            error[i] = wanted[i] - have;
            worst = std::max(worst, std::fabs(error[i]));
        }
        if (worst < bestError) {
            bestError = worst;
            best = g;
        }
        if (worst < 0.01) break;
        for (int i = 0; i < kBands; i++) {
            double step = 0;
            for (int j = 0; j < kBands; j++) step += inverse_[i][j] * error[j];
            g[i] = std::clamp(g[i] + 0.7 * step, -kMaxFilterDb, kMaxFilterDb);
        }
    }
    return best;
}

void Equalizer::set(bool enabled, const float *gainsDb, float preampDb) {
    Gains wanted{};
    if (enabled)
        for (int i = 0; i < kBands; i++) wanted[i] = gainsDb[i];
    const Gains solved = solve(wanted);
    std::lock_guard<std::mutex> hold(lock_);
    target_ = solved;
    targetPreamp_ = enabled ? preampDb : 0;
    dirty_ = true;
}

double Equalizer::responseDb(double hz) const {
    std::lock_guard<std::mutex> hold(lock_);
    double db = targetPreamp_;
    for (int i = 0; i < kBands; i++) db += bandDb(filters_[i], target_[i], hz, rate_);
    return db;
}

void Equalizer::reset() {
    for (auto &f : filters_)
        for (auto &channel : f.z) channel[0] = channel[1] = 0;
}

void Equalizer::process(float *samples, int frames) {
    if (dirty_.load()) {
        // Never wait for the interface; a busy lock only means the change is picked up in the next buffer
        std::unique_lock<std::mutex> hold(lock_, std::try_to_lock);
        if (hold.owns_lock()) {
            goal_ = target_;
            goalPreamp_ = targetPreamp_;
            dirty_ = false;
            flat_ = false;
        }
    }
    if (flat_) return;
    for (int at = 0; at < frames; at += kStep) {
        const int n = std::min(kStep, frames - at);
        float *block = samples + 2 * at;
        bool active = false;
        for (int i = 0; i < kBands; i++) {
            if (now_[i] != goal_[i]) {
                const double d = goal_[i] - now_[i];
                now_[i] = std::fabs(d) < 0.02 ? goal_[i] : now_[i] + 0.15 * d;
                design(filters_[i], now_[i]);
            }
            active |= now_[i] != 0;
        }
        const double before = nowPreamp_;
        if (nowPreamp_ != goalPreamp_) {
            const double d = goalPreamp_ - nowPreamp_;
            nowPreamp_ = std::fabs(d) < 0.02 ? goalPreamp_ : nowPreamp_ + 0.15 * d;
        }
        const double g0 = fromDb(before), g1 = fromDb(nowPreamp_);
        if (!active && before == 0 && nowPreamp_ == 0) {
            if (goal_ == Gains{} && goalPreamp_ == 0) {
                flat_ = true;
                reset();
                return;
            }
            continue;
        }
        for (int c = 0; c < 2; c++) {
            double x[kStep];
            for (int k = 0; k < n; k++) x[k] = block[2 * k + c] * (g0 + (g1 - g0) * (k + 1) / n);
            for (int i = 0; i < kBands; i++) {
                if (now_[i] == 0) continue;
                Filter &f = filters_[i];
                double z0 = f.z[c][0], z1 = f.z[c][1];
                for (int k = 0; k < n; k++) {
                    const double y = f.b0 * x[k] + z0;
                    z0 = f.b1 * x[k] - f.a1 * y + z1;
                    z1 = f.b2 * x[k] - f.a2 * y;
                    x[k] = y;
                }
                f.z[c][0] = z0;
                f.z[c][1] = z1;
            }
            for (int k = 0; k < n; k++) block[2 * k + c] = static_cast<float>(x[k]);
        }
    }
}

// ---------------------------------------------------------------- limiter

Limiter::Limiter(int sampleRate) : window_(std::max(16, sampleRate / 500)), release_(std::exp(-1.0 / (0.08 * sampleRate))) { reset(); }

void Limiter::reset() {
    delay_.assign(2 * static_cast<size_t>(window_), 0.f);
    box_.assign(static_cast<size_t>(window_), 1.0);
    minima_.clear();
    clock_ = 0;
    envelope_ = 1;
    sum_ = window_;
}

void Limiter::process(float *samples, int frames) {
    for (int i = 0; i < frames; i++) {
        float &l = samples[2 * i], &r = samples[2 * i + 1];
        if (!std::isfinite(l)) l = 0;
        if (!std::isfinite(r)) r = 0;
        const float peak = std::max(std::fabs(l), std::fabs(r));
        const double need = peak > kCeiling ? kCeiling / peak : 1.0;
        while (!minima_.empty() && minima_.back().second >= need) minima_.pop_back();
        minima_.emplace_back(clock_, need);
        if (minima_.front().first <= clock_ - window_) minima_.pop_front();
        const double floor = minima_.front().second;
        envelope_ = floor < envelope_ ? floor : std::min(floor, 1 - (1 - envelope_) * release_);
        if (envelope_ > 0.999999) envelope_ = std::min(floor, 1.0);
        const auto slot = static_cast<size_t>(clock_ % window_);
        sum_ += envelope_ - box_[slot];
        box_[slot] = envelope_;
        const double gain = sum_ >= window_ - 1e-7 ? 1.0 : sum_ / window_;
        std::swap(l, delay_[2 * slot]);
        std::swap(r, delay_[2 * slot + 1]);
        l = static_cast<float>(l * gain);
        r = static_cast<float>(r * gain);
        clock_++;
    }
}

// ---------------------------------------------------------------- spectrum

Spectrum::Spectrum() : window_(kSize), re_(kSize), im_(kSize), cos_(kSize / 2), sin_(kSize / 2), order_(kSize) {
    int bits = 0;
    while ((1 << bits) < kSize) bits++;
    for (int i = 0; i < kSize; i++) {
        window_[i] = static_cast<float>(0.5 - 0.5 * std::cos(2 * kPi * i / (kSize - 1)));
        int r = 0;
        for (int b = 0; b < bits; b++) r |= ((i >> b) & 1) << (bits - 1 - b);
        order_[i] = r;
    }
    for (int i = 0; i < kSize / 2; i++) {
        cos_[i] = static_cast<float>(std::cos(2 * kPi * i / kSize));
        sin_[i] = static_cast<float>(-std::sin(2 * kPi * i / kSize));
    }
}

void Spectrum::bars(const float *samples, int sampleRate, float *bars, int count) {
    for (int i = 0; i < kSize; i++) {
        re_[order_[i]] = samples[i] * window_[i];
        im_[i] = 0;
    }
    for (int half = 1; half < kSize; half *= 2) {
        const int stride = kSize / (2 * half);
        for (int start = 0; start < kSize; start += 2 * half)
            for (int k = 0; k < half; k++) {
                const float c = cos_[k * stride], s = sin_[k * stride];
                const int a = start + k, b = a + half;
                const float tr = re_[b] * c - im_[b] * s, ti = re_[b] * s + im_[b] * c;
                re_[b] = re_[a] - tr;
                im_[b] = im_[a] - ti;
                re_[a] += tr;
                im_[a] += ti;
            }
    }
    const double lo = 40, hi = std::min(16000.0, sampleRate * 0.45);
    for (int i = 0; i < count; i++) {
        const double f0 = lo * std::pow(hi / lo, static_cast<double>(i) / count), f1 = lo * std::pow(hi / lo, static_cast<double>(i + 1) / count);
        const int k0 = std::clamp(static_cast<int>(f0 * kSize / sampleRate), 1, kSize / 2 - 1);
        const int k1 = std::clamp(static_cast<int>(f1 * kSize / sampleRate), k0, kSize / 2 - 1);
        float peak = 0;
        for (int k = k0; k <= k1; k++) peak = std::max(peak, re_[k] * re_[k] + im_[k] * im_[k]);
        // 0 dB is a full scale sine. Music falls off towards the treble, so the display tilts it back.
        const double db = 10 * std::log10(peak * 16.0 / (static_cast<double>(kSize) * kSize) + 1e-12) + 3.0 * std::log2(std::sqrt(f0 * f1) / 1000.0);
        bars[i] = static_cast<float>(std::clamp((db + 60) / 54, 0.0, 1.0));
    }
}

} // namespace faceplate
