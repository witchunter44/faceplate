// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once
#include "decoder.h"

#include <vector>

namespace faceplate {

struct Loudness {
    double lufs = -70; // integrated loudness as EBU R128 defines it
    double peak = 0;   // largest sample, 1 = full scale
};

/** Measures a track piece by piece, so that the caller can give up at any time. */
class LoudnessMeter {
public:
    explicit LoudnessMeter(std::unique_ptr<Decoder> decoder);
    /** Reads some more. False at the end of the track. */
    bool step();
    /** False when the track is silent or shorter than half a second. */
    bool result(Loudness &out) const;

private:
    struct Biquad {
        double b0, b1, b2, a1, a2;
        double z[2][2] = {};
        double run(int c, double x) {
            const double y = b0 * x + z[c][0];
            z[c][0] = b1 * x - a1 * y + z[c][1];
            z[c][1] = b2 * x - a2 * y;
            return y;
        }
    };
    std::unique_ptr<Decoder> decoder_;
    Biquad shelf_{}, highpass_{};
    int hop_ = 0, filled_ = 0;
    double sum_ = 0;
    float peak_ = 0;
    std::vector<double> hops_;
};

} // namespace faceplate
