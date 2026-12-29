// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once
#include "dsp.h"

#include <complex>
#include <memory>
#include <mutex>
#include <vector>

struct AVTXContext;

namespace faceplate {

/**
 * Equalizer without phase shift: one long symmetric filter (8192 taps at 48 kHz, more at higher rates, so that it always
 * resolves about 6 Hz). The curve is free: the ten sliders are only one way to describe it.
 */
class LinearEqualizer {
public:
    explicit LinearEqualizer(int sampleRate);
    ~LinearEqualizer();
    LinearEqualizer(const LinearEqualizer &) = delete;

    /** Points of a curve in dB, spread evenly by octaves from 20 Hz to 20 kHz. Any thread. */
    void set(const std::vector<float> &curveDb, float preampDb);
    /** Audio thread. Interleaved stereo; comes out latency() frames later. */
    void process(float *samples, int frames);
    void reset();
    int latency() const { return block_ + kParts * block_ / 2; }
    /** The smooth curve through the ten bands, for set(). */
    static std::vector<float> curveOf(const float *gainsDb);

    static constexpr int kPoints = 121;

private:
    using Cpx = std::complex<float>;
    using Kernel = std::vector<Cpx>; // kParts spectra, one after another
    void transform(AVTXContext *tx, void *fn, Cpx *out, Cpx *in) const;
    void convolve(const Kernel &kernel, Cpx *out);

    static constexpr int kParts = 8;
    const int rate_, block_, size_;
    AVTXContext *forward_ = nullptr, *backward_ = nullptr;
    void *forwardFn_ = nullptr, *backwardFn_ = nullptr;

    std::mutex lock_;
    std::shared_ptr<const Kernel> fresh_;
    std::shared_ptr<const Kernel> kernel_; // audio thread
    std::vector<Cpx> input_, output_, history_, work_, spectrum_, result_;
    int fill_ = 0, slot_ = 0;
};

} // namespace faceplate
