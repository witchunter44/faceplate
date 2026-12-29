// SPDX-License-Identifier: GPL-3.0-or-later
#include "loudness.h"

#include <algorithm>
#include <cmath>

namespace faceplate {
namespace {
double toLufs(double power) { return -0.691 + 10 * std::log10(std::max(power, 1e-12)); }
} // namespace

LoudnessMeter::LoudnessMeter(std::unique_ptr<Decoder> decoder) : decoder_(std::move(decoder)) {
    // The two filters of ITU-R BS.1770, worked out for the sample rate of the file
    const double rate = decoder_->info().sampleRate;
    {
        const double q = 0.7071752369554196, k = std::tan(M_PI * 1681.974450955533 / rate), vh = std::pow(10.0, 3.999843853973347 / 20);
        const double vb = std::pow(vh, 0.4996667741545416), a0 = 1 + k / q + k * k;
        shelf_ = {(vh + vb * k / q + k * k) / a0, 2 * (k * k - vh) / a0, (vh - vb * k / q + k * k) / a0, 2 * (k * k - 1) / a0, (1 - k / q + k * k) / a0};
    }
    {
        const double q = 0.5003270373238773, k = std::tan(M_PI * 38.13547087602444 / rate), a0 = 1 + k / q + k * k;
        highpass_ = {1, -2, 1, 2 * (k * k - 1) / a0, (1 - k / q + k * k) / a0};
    }
    hop_ = std::max(1, decoder_->info().sampleRate / 10); // blocks of 400 ms, a new one every 100 ms
}

bool LoudnessMeter::step() {
    float in[2 * 4096];
    const int n = decoder_->read(in, 4096);
    for (int i = 0; i < n; i++) {
        for (int c = 0; c < 2; c++) {
            const float x = in[2 * i + c];
            if (!std::isfinite(x)) continue;
            peak_ = std::max(peak_, std::fabs(x));
            const double y = highpass_.run(c, shelf_.run(c, x));
            sum_ += y * y;
        }
        if (++filled_ == hop_) {
            hops_.push_back(sum_ / hop_);
            sum_ = 0;
            filled_ = 0;
        }
    }
    return n > 0;
}

bool LoudnessMeter::result(Loudness &out) const {
    std::vector<double> blocks;
    for (size_t i = 3; i < hops_.size(); i++) blocks.push_back((hops_[i] + hops_[i - 1] + hops_[i - 2] + hops_[i - 3]) / 4);
    const auto mean = [&](double above) {
        double total = 0;
        size_t count = 0;
        for (double b : blocks)
            if (toLufs(b) > above) {
                total += b;
                count++;
            }
        return count ? total / static_cast<double>(count) : 0;
    };
    const double loud = mean(-70);
    if (loud <= 0) return false;
    out.lufs = toLufs(mean(toLufs(loud) - 10));
    out.peak = peak_;
    return true;
}

} // namespace faceplate
