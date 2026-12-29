// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once
#include <cstdint>
#include <vector>

namespace faceplate {

/**
 * Inside the engine a sample of a DSD track is not a level but sixteen one-bit samples in the order of time, the first one on top.
 * A float holds them exactly. Outputs unpack them; nothing in between may calculate with them.
 */
constexpr uint16_t kDsdSilence = 0x6969;
inline float dsdSample(uint16_t bits) { return static_cast<float>(bits) / 65536.f; }
inline uint16_t dsdBits(float sample) { return static_cast<uint16_t>(static_cast<int32_t>(sample * 65536.f)); }

/** Turns stereo PCM at 352.8 kHz into DSD: 64 or 128 times 44.1 kHz. */
class DsdModulator {
public:
    static constexpr int kInputRate = 352800;
    /** dsdRate: 2822400 or 5644800. */
    explicit DsdModulator(int dsdRate);
    /** Sixteen bits per channel for every output word; words per channel = frames * dsdRate / 352800 / 16. frames must be even. */
    void process(const float *in, int frames, std::vector<uint16_t> &out);
    void reset();

private:
    struct Loop {
        double e[5], s[5];
    };
    const int times_;
    std::vector<float> phases_; // times_ rows of kTaps
    std::vector<float> past_[2];
    int at_ = 0;
    Loop loop_[2];
    double b_[5], a_[5];
    static constexpr int kTaps = 24;
};

} // namespace faceplate
