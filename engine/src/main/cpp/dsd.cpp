// SPDX-License-Identifier: GPL-3.0-or-later
#include "dsd.h"

#include <algorithm>
#include <cmath>
#include <cstring>

namespace faceplate {

// Noise shaping of the fifth order, with zeros spread over the audible band and an out-of-band gain of 1.5 (tools/dsd-design.py)
constexpr double kB64[6] = {1, -4.997797625736987, 9.993393812694599, -9.993393812694599, 4.997797625736987, -1};
constexpr double kA64[6] = {1, -4.191193805243007, 7.0822792632136435, -6.0253104948509195, 2.5788498070866335, -0.44395521418124295};
constexpr double kB128[6] = {1, -4.999449359870997, 9.998348138088769, -9.998348138088769, 4.999449359870997, -1};
constexpr double kA128[6] = {1, -4.192010072904596, 7.084913302720994, -6.028532958315382, 2.5806182387972023, -0.44432209120818317};

DsdModulator::DsdModulator(int dsdRate) : times_(dsdRate / kInputRate) {
    const double *b = times_ > 8 ? kB128 : kB64, *a = times_ > 8 ? kA128 : kA64;
    for (int i = 0; i < 5; i++) {
        a_[i] = a[i + 1];
        b_[i] = b[i + 1] - a[i + 1];
    }
    // Low-pass that removes the images around multiples of the input rate; what is audible lies far below its edge
    phases_.resize(static_cast<size_t>(times_) * kTaps);
    const int length = times_ * kTaps;
    const double cutoff = 0.36 / times_; // of the DSD rate: 127 kHz
    for (int p = 0; p < times_; p++) {
        double sum = 0;
        for (int t = 0; t < kTaps; t++) {
            const int n = t * times_ + p;
            const double x = n - (length - 1) / 2.0, w = 2 * M_PI * n / (length - 1);
            const double sinc = x == 0 ? 2 * cutoff : std::sin(2 * M_PI * cutoff * x) / (M_PI * x);
            const double v = sinc * (0.35875 - 0.48829 * std::cos(w) + 0.14128 * std::cos(2 * w) - 0.01168 * std::cos(3 * w));
            phases_[static_cast<size_t>(p) * kTaps + t] = static_cast<float>(v);
            sum += v;
        }
        for (int t = 0; t < kTaps; t++) phases_[static_cast<size_t>(p) * kTaps + t] /= static_cast<float>(sum);
    }
    reset();
}

void DsdModulator::reset() {
    for (auto &p : past_) p.assign(2 * kTaps, 0.f);
    at_ = 0;
    std::memset(loop_, 0, sizeof loop_);
}

void DsdModulator::process(const float *in, int frames, std::vector<uint16_t> &out) {
    const int words = frames * times_ / 16;
    out.resize(2 * static_cast<size_t>(words));
    int at = at_;
    for (int c = 0; c < 2; c++) {
        Loop l = loop_[c];
        float *past = past_[c].data();
        at = at_;
        uint32_t word = 0;
        int bits = 0, w = 0;
        for (int i = 0; i < frames; i++) {
            at = (at + kTaps - 1) % kTaps;
            // SACD puts full scale at half of what one bit can express; beyond that the loop would lose its footing
            past[at] = past[at + kTaps] = std::clamp(in[2 * i + c], -1.f, 1.f) * 0.5f;
            const float *x = past + at;
            for (int p = 0; p < times_; p++) {
                const float *h = phases_.data() + static_cast<size_t>(p) * kTaps;
                float u = 0;
                for (int t = 0; t < kTaps; t++) u += h[t] * x[t];
                const double q = b_[0] * l.e[0] + b_[1] * l.e[1] + b_[2] * l.e[2] + b_[3] * l.e[3] + b_[4] * l.e[4] -
                                 a_[0] * l.s[0] - a_[1] * l.s[1] - a_[2] * l.s[2] - a_[3] * l.s[3] - a_[4] * l.s[4];
                const double v = u + q;
                const bool one = v >= 0;
                if (std::fabs(v) > 8) {
                    std::memset(&l, 0, sizeof l);
                } else {
                    l.e[4] = l.e[3]; l.e[3] = l.e[2]; l.e[2] = l.e[1]; l.e[1] = l.e[0]; l.e[0] = (one ? 1.0 : -1.0) - v;
                    l.s[4] = l.s[3]; l.s[3] = l.s[2]; l.s[2] = l.s[1]; l.s[1] = l.s[0]; l.s[0] = q;
                }
                word = word << 1 | one;
                if (++bits == 16) {
                    out[2 * static_cast<size_t>(w++) + c] = static_cast<uint16_t>(word);
                    bits = 0;
                }
            }
        }
        loop_[c] = l;
    }
    at_ = at;
}

} // namespace faceplate
