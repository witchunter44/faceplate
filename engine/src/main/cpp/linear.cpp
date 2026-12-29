// SPDX-License-Identifier: GPL-3.0-or-later
#include "linear.h"

#include <algorithm>
#include <cmath>
#include <cstring>

extern "C" {
#include <libavutil/tx.h>
}

namespace faceplate {
namespace {
constexpr double kPi = 3.14159265358979323846;
constexpr double kLow = 20, kHigh = 20000;
} // namespace

LinearEqualizer::LinearEqualizer(int sampleRate)
    : rate_(sampleRate), block_([&] { int b = 1024; while (b * 48000ll < 1024ll * sampleRate * 0.9) b *= 2; return b; }()), size_(2 * block_) {
    const float scale = 1;
    av_tx_init(&forward_, reinterpret_cast<av_tx_fn *>(&forwardFn_), AV_TX_FLOAT_FFT, 0, size_, &scale, AV_TX_UNALIGNED);
    av_tx_init(&backward_, reinterpret_cast<av_tx_fn *>(&backwardFn_), AV_TX_FLOAT_FFT, 1, size_, &scale, AV_TX_UNALIGNED);
    input_.resize(static_cast<size_t>(size_));
    output_.resize(static_cast<size_t>(block_));
    history_.resize(static_cast<size_t>(size_) * kParts);
    work_.resize(static_cast<size_t>(size_));
    spectrum_.resize(static_cast<size_t>(size_));
    result_.resize(static_cast<size_t>(size_));
}

LinearEqualizer::~LinearEqualizer() {
    av_tx_uninit(&forward_);
    av_tx_uninit(&backward_);
}

void LinearEqualizer::transform(AVTXContext *tx, void *fn, Cpx *out, Cpx *in) const { reinterpret_cast<av_tx_fn>(fn)(tx, out, in, sizeof(Cpx)); }

std::vector<float> LinearEqualizer::curveOf(const float *gainsDb) {
    // Through the bands by octaves; slopes are limited so that the curve never swings past a slider
    double x[kBands], d[kBands] = {}, m[kBands - 1];
    for (int i = 0; i < kBands; i++) x[i] = std::log2(kBandHz[i]);
    for (int i = 0; i + 1 < kBands; i++) m[i] = (gainsDb[i + 1] - gainsDb[i]) / (x[i + 1] - x[i]);
    for (int i = 1; i + 1 < kBands; i++)
        if (m[i - 1] * m[i] > 0) {
            const double a = x[i] - x[i - 1], b = x[i + 1] - x[i], w0 = 2 * b + a, w1 = b + 2 * a;
            d[i] = (w0 + w1) / (w0 / m[i - 1] + w1 / m[i]);
        }
    std::vector<float> out(kPoints);
    for (int k = 0; k < kPoints; k++) {
        const double at = std::log2(kLow) + (std::log2(kHigh) - std::log2(kLow)) * k / (kPoints - 1);
        if (at <= x[0]) { out[k] = gainsDb[0]; continue; }
        if (at >= x[kBands - 1]) { out[k] = gainsDb[kBands - 1]; continue; }
        int i = 0;
        while (at > x[i + 1]) i++;
        const double h = x[i + 1] - x[i], t = (at - x[i]) / h, t2 = t * t, t3 = t2 * t;
        out[k] = static_cast<float>((2 * t3 - 3 * t2 + 1) * gainsDb[i] + (t3 - 2 * t2 + t) * h * d[i] + (3 * t2 - 2 * t3) * gainsDb[i + 1] + (t3 - t2) * h * d[i + 1]);
    }
    return out;
}

void LinearEqualizer::set(const std::vector<float> &curveDb, float preampDb) {
    const bool flat = preampDb == 0 && std::all_of(curveDb.begin(), curveDb.end(), [](float v) { return v == 0; });
    auto made = std::make_shared<Kernel>(static_cast<size_t>(size_) * kParts);
    if (flat || curveDb.size() < 2) {
        // a single one in the middle: the audio passes through, only later, so that switching bands never makes it jump
        std::vector<float> taps(static_cast<size_t>(block_) * kParts);
        taps[static_cast<size_t>(block_) * kParts / 2] = 1;
        AVTXContext *tx = nullptr;
        av_tx_fn fn;
        const float scale = 1;
        av_tx_init(&tx, &fn, AV_TX_FLOAT_FFT, 0, size_, &scale, AV_TX_UNALIGNED);
        for (int p = 0; p < kParts; p++) {
            std::vector<Cpx> in(static_cast<size_t>(size_));
            for (int i = 0; i < block_; i++) in[i] = taps[static_cast<size_t>(p) * block_ + i];
            fn(tx, made->data() + static_cast<size_t>(p) * size_, in.data(), sizeof(Cpx));
        }
        av_tx_uninit(&tx);
    } else {
        const int length = block_ * kParts, grid = std::max(length, std::min(4 * length, 131072)); // FFmpeg has no fast transform beyond that
        AVTXContext *big = nullptr, *tx = nullptr;
        av_tx_fn bigFn, fn;
        const double one = 1;
        const float scale = 1;
        av_tx_init(&big, &bigFn, AV_TX_DOUBLE_FFT, 1, grid, &one, AV_TX_UNALIGNED);
        av_tx_init(&tx, &fn, AV_TX_FLOAT_FFT, 0, size_, &scale, AV_TX_UNALIGNED);
        std::vector<std::complex<double>> want(static_cast<size_t>(grid)), taps(static_cast<size_t>(grid));
        const double last = static_cast<double>(curveDb.size() - 1), octaves = std::log2(kHigh / kLow);
        for (int k = 0; k <= grid / 2; k++) {
            const double hz = std::max(1e-3, static_cast<double>(k) * rate_ / grid);
            const double at = std::clamp(std::log2(hz / kLow) / octaves, 0.0, 1.0) * last;
            const auto i = std::min(static_cast<size_t>(at), curveDb.size() - 2);
            const double db = curveDb[i] + (curveDb[i + 1] - curveDb[i]) * (at - static_cast<double>(i)) + preampDb;
            want[k] = want[(grid - k) % grid] = std::pow(10.0, db / 20) / grid;
        }
        bigFn(big, taps.data(), want.data(), sizeof(std::complex<double>));
        std::vector<Cpx> in(static_cast<size_t>(size_));
        for (int p = 0; p < kParts; p++) {
            for (int i = 0; i < block_; i++) {
                const int n = p * block_ + i - length / 2;
                const double w = 2 * kPi * n / length; // Blackman, centred
                const double window = n == -length / 2 ? 0 : 0.42 + 0.5 * std::cos(w) + 0.08 * std::cos(2 * w);
                in[i] = static_cast<float>(taps[static_cast<size_t>((n + grid) % grid)].real() * window);
            }
            fn(tx, made->data() + static_cast<size_t>(p) * size_, in.data(), sizeof(Cpx));
        }
        av_tx_uninit(&big);
        av_tx_uninit(&tx);
    }
    std::lock_guard<std::mutex> hold(lock_);
    fresh_ = std::move(made);
}

void LinearEqualizer::reset() {
    std::fill(input_.begin(), input_.end(), Cpx());
    std::fill(output_.begin(), output_.end(), Cpx());
    std::fill(history_.begin(), history_.end(), Cpx());
    fill_ = slot_ = 0;
}

void LinearEqualizer::convolve(const Kernel &kernel, Cpx *out) {
    std::fill(work_.begin(), work_.end(), Cpx());
    for (int p = 0; p < kParts; p++) {
        const Cpx *x = history_.data() + static_cast<size_t>((slot_ - p + kParts) % kParts) * size_, *h = kernel.data() + static_cast<size_t>(p) * size_;
        for (int i = 0; i < size_; i++) {
            const float re = x[i].real() * h[i].real() - x[i].imag() * h[i].imag(), im = x[i].real() * h[i].imag() + x[i].imag() * h[i].real();
            work_[i] += Cpx(re, im);
        }
    }
    transform(backward_, backwardFn_, result_.data(), work_.data());
    // the first half is spoilt by the wrap-around, the second is the answer
    const float scale = 1.f / static_cast<float>(size_);
    for (int i = 0; i < block_; i++) out[i] = result_[block_ + i] * scale;
}

void LinearEqualizer::process(float *samples, int frames) {
    for (int at = 0; at < frames;) {
        const int n = std::min(frames - at, block_ - fill_);
        for (int i = 0; i < n; i++) {
            float *s = samples + 2 * (at + i);
            Cpx &slot = input_[block_ + fill_ + i];
            slot = Cpx(s[0], s[1]);
            s[0] = output_[fill_ + i].real();
            s[1] = output_[fill_ + i].imag();
        }
        fill_ += n;
        at += n;
        if (fill_ < block_) continue;
        fill_ = 0;
        slot_ = (slot_ + 1) % kParts;
        // left and right travel as the two halves of one complex signal: the filter is real, so they never mix
        spectrum_ = input_;
        transform(forward_, forwardFn_, history_.data() + static_cast<size_t>(slot_) * size_, spectrum_.data());
        std::copy(input_.begin() + block_, input_.end(), input_.begin());
        std::shared_ptr<const Kernel> next;
        {
            std::unique_lock<std::mutex> hold(lock_, std::try_to_lock);
            if (hold.owns_lock()) next = std::move(fresh_);
        }
        if (!kernel_ && next) kernel_ = std::move(next);
        if (!kernel_) {
            std::fill(output_.begin(), output_.end(), Cpx());
            continue;
        }
        convolve(*kernel_, output_.data());
        if (next) {
            std::vector<Cpx> &other = spectrum_; // big enough, and free until the next block
            convolve(*next, other.data());
            for (int i = 0; i < block_; i++) output_[i] += (other[i] - output_[i]) * (static_cast<float>(i + 1) / static_cast<float>(block_));
            kernel_ = std::move(next);
        }
    }
}

} // namespace faceplate
