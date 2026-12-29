// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once
#include <array>
#include <atomic>
#include <cstdint>
#include <deque>
#include <mutex>
#include <vector>

namespace faceplate {

constexpr int kBands = 10;
/** The centre frequencies printed on classic skins. */
constexpr std::array<double, kBands> kBandHz = {60, 170, 310, 600, 1000, 3000, 6000, 12000, 14000, 16000};

/**
 * Graphic equalizer. Neighbouring bands overlap, so the gains of the filters are solved for:
 * the response measured at each centre frequency is what the slider says.
 */
class Equalizer {
public:
    explicit Equalizer(int sampleRate);
    /** Any thread. */
    void set(bool enabled, const float *gainsDb, float preampDb);
    /** Audio thread. Interleaved stereo. */
    void process(float *samples, int frames);
    void reset();
    /** Response of the settled filters in dB, preamp included. For tests and for the curve on the screen. */
    double responseDb(double hz) const;

private:
    struct Filter {
        double cosW = 0, alpha = 0;                // fixed by frequency and width
        double b0 = 1, b1 = 0, b2 = 0, a1 = 0, a2 = 0;
        double z[2][2] = {};
    };
    using Gains = std::array<double, kBands>;
    static void design(Filter &f, double gainDb);
    static double bandDb(const Filter &shape, double gainDb, double hz, int rate);
    Gains solve(const Gains &wanted) const;

    const int rate_;
    std::array<Filter, kBands> filters_;
    std::array<std::array<double, kBands>, kBands> inverse_{};
    mutable std::mutex lock_;
    Gains target_{};           // solved filter gains
    double targetPreamp_ = 0;  // dB
    std::atomic<bool> dirty_{false};
    Gains goal_{}, now_{};     // audio thread
    double goalPreamp_ = 0, nowPreamp_ = 0;
    bool flat_ = true;
};

/** Look-ahead limiter: leaves everything below the ceiling untouched, sample for sample. */
class Limiter {
public:
    explicit Limiter(int sampleRate);
    void process(float *samples, int frames);
    void reset();
    int latencyFrames() const { return window_; }

private:
    static constexpr float kCeiling = 0.985f;
    const int window_;
    const double release_;
    std::vector<float> delay_;
    std::vector<double> box_;
    std::deque<std::pair<int64_t, double>> minima_;
    int64_t clock_ = 0;
    double envelope_ = 1, sum_ = 0;
};

/** Magnitudes for the bars of the display. */
class Spectrum {
public:
    static constexpr int kSize = 2048;
    Spectrum();
    /** samples: kSize mono samples; bars: 0..1, spaced logarithmically from 40 Hz to 16 kHz. */
    void bars(const float *samples, int sampleRate, float *bars, int count);

private:
    std::vector<float> window_, re_, im_, cos_, sin_;
    std::vector<int> order_;
};

} // namespace faceplate
