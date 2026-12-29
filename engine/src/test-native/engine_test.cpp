// SPDX-License-Identifier: GPL-3.0-or-later
// Command line checks of the audio engine. tools/test-engine.sh runs them on an emulator or a phone.
#include "dsd.h"
#include "engine.h"
#include "loudness.h"
#include "metadata.h"
#include "usb_audio.h"

#include <algorithm>
#include <cmath>
#include <cstdio>
#include <cstring>
#include <fcntl.h>
#include <random>
#include <unistd.h>

using namespace faceplate;

static int failures = 0;
#define CHECK(ok, ...) do { if (!(ok)) { failures++; std::printf("FAIL "); } else std::printf("ok   "); std::printf(__VA_ARGS__); std::printf("\n"); } while (0)

static std::unique_ptr<Decoder> load(const char *path, int64_t from = 0, int64_t to = 0) {
    const int fd = ::open(path, O_RDONLY);
    std::string error;
    auto d = openDecoder(fd, path, from, to, error);
    if (!d) std::printf("     %s: %s\n", path, error.c_str());
    ::close(fd);
    return d;
}

/** Strength of one frequency in the left channel, 1 = full scale sine. */
static double tone(const std::vector<float> &s, size_t from, size_t frames, double hz, double rate) {
    double re = 0, im = 0, norm = 0;
    for (size_t i = 0; i < frames; i++) {
        const double w = 0.5 - 0.5 * std::cos(2 * M_PI * i / frames), p = 2 * M_PI * hz * i / rate;
        re += w * s[2 * (from + i)] * std::cos(p);
        im += w * s[2 * (from + i)] * std::sin(p);
        norm += w;
    }
    return 2 * std::sqrt(re * re + im * im) / norm;
}

// file <path> <expected ms> <tone Hz or 0>: plays to the end, has the right length, seeks to the right place
static void file(const char *path, double expectedMs, double hz) {
    auto d = load(path);
    if (!d) { CHECK(false, "%s opens", path); return; }
    const StreamInfo info = d->info();
    std::vector<float> all, buffer(2 * 4096);
    for (int n; (n = d->read(buffer.data(), 4096)) > 0;) all.insert(all.end(), buffer.begin(), buffer.begin() + 2 * n);
    const double ms = all.size() / 2 * 1000.0 / info.sampleRate;
    Metadata m;
    const int fd = ::open(path, O_RDONLY);
    readMetadata(fd, path, m);
    ::close(fd);
    const bool cut = expectedMs < 0; // the header of a cut off sample promises more than there is
    const bool lengthOk = std::fabs(ms - std::fabs(expectedMs)) < 100 && (cut || std::llabs(m.durationMs - std::llround(ms)) < 250);
    double level = 1, after = 1;
    if (hz > 0) level = tone(all, all.size() / 4, std::min<size_t>(all.size() / 4, info.sampleRate), hz, info.sampleRate);
    float peak = 0;
    for (float v : all) peak = std::max(peak, std::fabs(v));
    // Seek to 60% and compare with what was heard there the first time
    const auto target = static_cast<int64_t>(ms * 0.6);
    d->seek(target);
    std::vector<float> again;
    while (again.size() < 2 * 8192u) {
        const int n = d->read(buffer.data(), 4096);
        if (n <= 0) break;
        again.insert(again.end(), buffer.begin(), buffer.begin() + 2 * n);
    }
    // best match around the target, in frames
    const int64_t at = target * info.sampleRate / 1000;
    int64_t bestShift = 0;
    double best = 1e18;
    const int span = info.sampleRate / 4;
    // too little audio after the target to compare: nothing to check
    const bool comparable = all.size() / 2 - at > 9000;
    for (int64_t shift = -span; shift <= span && comparable && again.size() >= 2 * 8192u; shift++) {
        double e = 0;
        for (int i = 4096; i < 8192 && e < best; i += 3) {
            const int64_t k = 2 * (at + shift + i);
            if (k < 0 || k >= static_cast<int64_t>(all.size())) { e = 1e18; break; }
            const double diff = all[k] - again[2 * i];
            e += diff * diff;
        }
        if (e < best) { best = e; bestShift = shift; }
    }
    after = !comparable || again.size() >= 2 * 8192u ? 1 : 0;
    // these containers stamp their packets loosely; a tenth of a second is as close as they get
    const bool loose = info.codec.rfind("wma", 0) == 0 || std::strstr(path, ".ogg") || std::strstr(path, ".spx");
    const double shiftMs = bestShift * 1000.0 / info.sampleRate;
    CHECK(lengthOk && level > 0.05 && peak > 0.05f && peak < 1.2f && after > 0 && std::fabs(shiftMs) < (loose ? 150 : 30),
          "%-28s %-14s %6d Hz %d ch %2d bit %5d kb/s  %7.0f ms (says %lld)  tone %.3f  seek off by %.2f ms  title '%s'",
          std::strrchr(path, '/') ? std::strrchr(path, '/') + 1 : path, info.codec.c_str(), info.sampleRate, info.channels, info.bits,
          info.bitrate / 1000, ms, static_cast<long long>(m.durationMs), level, shiftMs, m.tags["TITLE"].c_str());
}

// Measures the equalizer with real audio: a sine at each centre frequency goes through process()
static void equalizer() {
    const int rate = 48000;
    std::mt19937 random(7);
    std::vector<std::pair<std::string, std::array<float, 10>>> cases = {
        {"flat", {}}, {"all +12", {12, 12, 12, 12, 12, 12, 12, 12, 12, 12}}, {"rock", {8, 5, -5, -8, -3, 4, 9, 11, 11, 11}},
        {"zigzag", {6, -6, 6, -6, 6, -6, 6, -6, 6, -6}}, {"one band", {0, 0, 0, 0, 12, 0, 0, 0, 0, 0}}};
    for (int k = 0; k < 6; k++) {
        std::array<float, 10> g{};
        for (float &v : g) v = std::uniform_real_distribution<float>(-12, 12)(random);
        cases.emplace_back("random " + std::to_string(k), g);
    }
    for (const auto &[name, gains] : cases) {
        double worst = 0;
        for (int b = 0; b < kBands; b++) {
            Equalizer eq(rate);
            eq.set(true, gains.data(), -3);
            std::vector<float> s(2 * rate);
            for (int i = 0; i < rate; i++) s[2 * i] = s[2 * i + 1] = 0.05f * static_cast<float>(std::sin(2 * M_PI * kBandHz[b] * i / rate));
            for (int i = 0; i < rate; i += 480) eq.process(s.data() + 2 * i, 480);
            const double db = 20 * std::log10(tone(s, rate / 2, rate / 2, kBandHz[b], rate) / 0.05);
            worst = std::max(worst, std::fabs(db - (gains[b] - 3)));
        }
        CHECK(worst < 0.5, "equalizer %-9s worst error %.3f dB", name.c_str(), worst);
    }
    // the limiter lets quiet audio through untouched and holds loud audio down
    Limiter limiter(rate);
    std::vector<float> s(2 * rate), copy;
    for (int i = 0; i < rate; i++) s[2 * i] = s[2 * i + 1] = 0.9f * static_cast<float>(std::sin(i * 0.05));
    copy = s;
    limiter.process(s.data(), rate);
    bool same = true;
    for (int i = limiter.latencyFrames(); i < rate; i++) same &= s[2 * i] == copy[2 * (i - limiter.latencyFrames())];
    CHECK(same, "limiter leaves quiet audio bit exact");
    for (int i = 0; i < rate; i++) s[2 * i] = s[2 * i + 1] = (i % 9000 < 3000 ? 3.5f : 0.3f) * static_cast<float>(std::sin(i * 0.05));
    limiter.process(s.data(), rate);
    float peak = 0;
    for (float v : s) peak = std::max(peak, std::fabs(v));
    CHECK(peak <= 1.0f, "limiter peak %.4f", peak);
}

/** paceUs: leaves the decoder time to run ahead, as it has when the music is really played. */
static std::vector<float> renderAll(Engine &e, std::vector<Mark> &marks, size_t limit = SIZE_MAX, int paceUs = 0) {
    std::vector<float> all, buffer(2 * 960);
    for (int n; all.size() / 2 < limit && (n = e.render(buffer.data(), 960)) >= 0; usleep(paceUs)) all.insert(all.end(), buffer.begin(), buffer.begin() + 2 * n);
    for (Mark m; e.nextMark(m);) marks.push_back(m);
    return all;
}

// gapless <a> <b> <hz>: one sine cut into two files must come out as one sine
static void gapless(const char *a, const char *b, double hz, int rate) {
    Engine e(rate);
    e.play(load(a), 1, 1, 0);
    e.setNext(1, load(b), 2, 1);
    std::vector<Mark> marks;
    const auto s = renderAll(e, marks);
    // A clean sine obeys x[n+1] = 2cos(w)x[n] - x[n-1]; a click breaks the rule
    const double c = 2 * std::cos(2 * M_PI * hz / rate);
    double worst = 0;
    size_t where = 0;
    for (size_t i = rate / 10; i + rate / 10 < s.size() / 2; i++) {
        const double r = std::fabs(s[2 * (i + 1)] - c * s[2 * i] + s[2 * (i - 1)]);
        if (r > worst) { worst = r; where = i; }
    }
    CHECK(marks.size() == 2 && worst < 0.002, "gapless %s + %s at %d Hz: worst step %.5f at %.3f s, %zu marks, second track at %.3f s, total %.3f s",
          std::strrchr(a, '/') + 1, std::strrchr(b, '/') + 1, rate, worst, double(where) / rate, marks.size(),
          marks.size() > 1 ? double(marks[1].outFrame) / rate : 0, s.size() / 2.0 / rate);
}

// queue <a> <b> <c>: changing the follow-up after it has been decoded, seeking, stopping
static void queue(const char *a, const char *b, const char *c) {
    {
        Engine e(48000);
        auto first = load(a);
        const int64_t length = first->info().durationMs;
        e.play(std::move(first), 1, 1, length - 1500);
        e.setNext(1, load(b), 2, 1);
        for (int i = 0; i < 200 && e.decodingSerial() != 2; i++) usleep(10000);
        CHECK(e.decodingSerial() == 2, "decoder runs ahead into the next track");
        e.setNext(1, load(c), 3, 1);
        std::vector<Mark> marks;
        const auto s = renderAll(e, marks);
        bool clean = marks.size() == 2 && marks[0].serial == 1 && marks[1].serial == 3;
        CHECK(clean && std::llabs(marks[1].outFrame - 72000) < 1500, "changed follow-up replaces audio already decoded (%zu marks, switch at %.3f s)", marks.size(),
              marks.size() > 1 ? marks[1].outFrame / 48000.0 : 0);
    }
    Engine e(48000);
    std::mt19937 random(3);
    e.play(load(a), 1, 1, 0);
    std::vector<float> buffer(2 * 960);
    for (int i = 0; i < 300; i++) {
        e.render(buffer.data(), 960);
        if (i % 3 == 0) e.seek(random() % 2000);
        if (i % 50 == 49) e.play(load(i % 100 == 99 ? b : a), i, 1, 0);
        if (i % 70 == 0) e.setNext(1, load(c), 1000 + i, 1);
    }
    e.play(load(a), 9000, 1, 500);
    std::vector<Mark> marks;
    renderAll(e, marks);
    CHECK(!marks.empty() && marks.back().serial == 9000 && std::llabs(marks.back().positionMs - 500) < 5, "survives a storm of seeks and track changes");
    e.stop();
    CHECK(e.render(buffer.data(), 960) == -1, "stop ends the audio");
}

// range <file> <hz>: two neighbouring slices of one file join like CUE tracks should
static void range(const char *path, double hz) {
    auto whole = load(path), a = load(path, 0, 1234), b = load(path, 1234, 0);
    if (!whole || !a || !b) { CHECK(false, "range opens"); return; }
    const auto all = [](Decoder &d) {
        std::vector<float> s, t(2 * 1000);
        for (int n; (n = d.read(t.data(), 1000)) > 0;) s.insert(s.end(), t.begin(), t.begin() + 2 * n);
        return s;
    };
    auto x = all(*whole), y = all(*a), z = all(*b);
    const size_t cut = y.size();
    y.insert(y.end(), z.begin(), z.end());
    CHECK(x == y, "CUE slices of %s add up to the whole file, cut at frame %zu (%.0f Hz)", std::strrchr(path, '/') + 1, cut / 2, hz);
}

// tags <file>: writes tags and a picture, reads them back, checks that the audio is still the same
static void tags(const char *path) {
    const char *name = std::strrchr(path, '/') + 1;
    const auto audio = [&] {
        auto d = load(path);
        std::vector<float> s, t(2 * 4096);
        if (d) for (int n; (n = d->read(t.data(), 4096)) > 0;) s.insert(s.end(), t.begin(), t.begin() + 2 * n);
        return s;
    };
    const auto before = audio();
    const int fd = ::open(path, O_RDWR);
    const std::vector<uint8_t> picture = {0xFF, 0xD8, 0xFF, 0xE0, 1, 2, 3, 4, 5, 6, 7, 8};
    const std::string title = "Zażółć 夜 \xF0\x9F\x8E\xB5";
    const bool wrote = writeTags(fd, path, {{"TITLE", title}, {"ARTIST", "Tester"}, {"TRACKNUMBER", "7"}}, &picture, "image/jpeg");
    Metadata m;
    readMetadata(fd, path, m);
    const auto cover = readCover(fd, path);
    ::close(fd);
    CHECK(wrote && m.tags["TITLE"] == title && m.tags["ARTIST"] == "Tester" && cover == picture && audio() == before && !before.empty(),
          "tags in %-22s written %d, title '%s', cover %zu bytes, audio %s", name, wrote, m.tags["TITLE"].c_str(), cover.size(),
          audio() == before ? "unchanged" : "CHANGED");
}

// The equalizer without phase shift: right level at every band, no change of shape in time, seamless switching
static void linear() {
    for (const int rate : {44100, 48000, 96000, 192000, 352800}) {
        const float gains[kBands] = {6, -6, 4, 0, -8, 5, 9, -3, 2, 12};
        LinearEqualizer eq(rate);
        eq.set(LinearEqualizer::curveOf(gains), -3);
        // an impulse shows the filter itself
        const int half = eq.latency(), length = 2 * half;
        std::vector<float> s(2 * static_cast<size_t>(length + half));
        s[2 * 1000] = s[2 * 1000 + 1] = 1;
        for (int i = 0; i < length + half; i += 480) eq.process(s.data() + 2 * i, std::min(480, length + half - i));
        const int centre = 1000 + half;
        double crooked = 0, worst = 0;
        for (int k = 1; k < half - 1000 && k < half; k++) crooked = std::max(crooked, static_cast<double>(std::fabs(s[2 * (centre + k)] - s[2 * (centre - k)])));
        for (int b = 0; b < kBands; b++) {
            double re = 0;
            for (int k = -(half - 1000); k < half; k++) re += s[2 * (centre + k)] * std::cos(2 * M_PI * kBandHz[b] * k / rate);
            worst = std::max(worst, std::fabs(20 * std::log10(std::fabs(re)) - (gains[b] - 3)));
        }
        CHECK(worst < 0.5 && crooked < 1e-5, "linear equalizer at %6d Hz: worst error %.3f dB, asymmetry %.1e, delay %.0f ms", rate, worst, crooked, half * 1000.0 / rate);
    }
}

/** A sine that lasts for so many seconds, for tests without files. */
class Tone : public Decoder {
public:
    Tone(int rate, double hz, double seconds, float level = 0.5f, int sides = 3) : hz_(hz), level_(level), sides_(sides), length_(static_cast<int64_t>(seconds * rate)) {
        info_.sampleRate = rate;
        info_.channels = 2;
        info_.durationMs = static_cast<int64_t>(seconds * 1000);
    }
    int read(float *out, int frames) override {
        const int n = static_cast<int>(std::min<int64_t>(frames, length_ - at_));
        for (int i = 0; i < n; i++, at_++) {
            const auto v = static_cast<float>(level_ * std::sin(2 * M_PI * hz_ * static_cast<double>(at_) / info_.sampleRate));
            out[2 * i] = sides_ & 1 ? v : 0;
            out[2 * i + 1] = sides_ & 2 ? v : 0;
        }
        return n;
    }
    bool seek(int64_t ms) override { at_ = std::min(length_, ms * info_.sampleRate / 1000); return true; }

private:
    double hz_;
    float level_;
    int sides_;
    int64_t length_, at_ = 0;
};
static std::unique_ptr<Decoder> toneOf(int rate, double hz, double seconds, float level = 0.5f, int sides = 3) { return std::make_unique<Tone>(rate, hz, seconds, level, sides); }

static double jump(const std::vector<float> &s, size_t from, size_t to, double hz, int rate, size_t &where) {
    const double c = 2 * std::cos(2 * M_PI * hz / rate);
    double worst = 0;
    for (size_t i = from + 1; i + 1 < to; i++) {
        const double r = std::fabs(s[2 * (i + 1)] - c * s[2 * i] + s[2 * (i - 1)]);
        if (r > worst) { worst = r; where = i; }
    }
    return worst;
}

// mixing: overlapping tracks, changing the follow-up during the overlap, gliding gain, switching equalizers, direct output
static void mixing() {
    const int rate = 48000;
    size_t where = 0;
    {
        Engine e(rate);
        e.play(toneOf(rate, 500, 6), 1, 1, 0);
        e.setNext(1, toneOf(rate, 2000, 6), 2, 1, 3000);
        std::vector<Mark> marks;
        const auto s = renderAll(e, marks, SIZE_MAX, 2000);
        const double total = static_cast<double>(s.size()) / 2 / rate;
        double lowest = 9, highest = 0;
        for (double t = 1; t < 8; t += 0.25) {
            const auto from = static_cast<size_t>(t * rate);
            const double a = tone(s, from, 4800, 500, rate), b = tone(s, from, 4800, 2000, rate), power = std::sqrt(a * a + b * b);
            lowest = std::min(lowest, power);
            highest = std::max(highest, power);
        }
        CHECK(marks.size() == 2 && std::fabs(total - 9) < 0.01 && std::llabs(marks[1].outFrame - 3 * rate) < 100 && marks[1].positionMs == 0 && lowest > 0.49 && highest < 0.51,
              "crossfade: %.3f s instead of 12, second track at %.3f s, level stays within %.3f..%.3f of 0.5", total, marks.size() > 1 ? marks[1].outFrame / double(rate) : 0, lowest, highest);
    }
    {
        // rates that differ, and a follow-up shorter than the overlap
        Engine e(rate);
        e.play(toneOf(44100, 500, 5), 1, 1, 0);
        e.setNext(1, toneOf(96000, 2000, 1), 2, 1, 3000);
        std::vector<Mark> marks;
        const auto s = renderAll(e, marks, SIZE_MAX, 2000);
        CHECK(marks.size() == 2 && std::fabs(s.size() / 2.0 / rate - 5) < 0.01, "crossfade into a shorter track lasts %.3f s", s.size() / 2.0 / rate);
    }
    {
        // the follow-up changes while the overlap is decoded, but not heard yet: the end of the first track must be whole again
        Engine e(rate);
        e.play(toneOf(rate, 500, 4), 1, 1, 0);
        e.setNext(1, toneOf(rate, 2000, 4), 2, 1, 2000);
        std::vector<float> s, buffer(2 * 960);
        for (int i = 0; i < 25; i++) { const int n = e.render(buffer.data(), 960); s.insert(s.end(), buffer.begin(), buffer.begin() + 2 * std::max(0, n)); }
        for (int i = 0; i < 200 && e.decodingSerial() != 2; i++) usleep(5000);
        usleep(50000);
        e.setNext(1, nullptr, 0, 1);
        std::vector<Mark> marks;
        const auto rest = renderAll(e, marks);
        s.insert(s.end(), rest.begin(), rest.end());
        const double worst = jump(s, 200, s.size() / 2 - 200, 500, rate, where);
        CHECK(marks.size() == 1 && std::fabs(s.size() / 2.0 / rate - 4) < 0.01 && worst < 0.001, "cancelled crossfade gives the end of the track back: %.3f s, worst step %.5f", s.size() / 2.0 / rate, worst);
    }
    {
        Engine e(rate);
        e.play(toneOf(rate, 500, 6), 7, 1, 0);
        std::vector<float> s, buffer(2 * 960);
        for (int i = 0; i < 20; i++) { const int n = e.render(buffer.data(), 960); s.insert(s.end(), buffer.begin(), buffer.begin() + 2 * n); }
        e.setGain(7, 0.5f);
        std::vector<Mark> marks;
        const auto rest = renderAll(e, marks);
        s.insert(s.end(), rest.begin(), rest.end());
        const double worst = jump(s, 200, s.size() / 2 - 200, 500, rate, where), end = tone(s, s.size() / 2 - 9600, 9000, 500, rate);
        CHECK(worst < 0.001 && std::fabs(end - 0.25) < 0.002, "gain glides to a half (%.4f of 0.25), worst step %.5f", end, worst);
    }
    {
        // both ways between no equalizer and the linear one, whose flat curve must not be heard
        Engine e(rate);
        e.linear().set(std::vector<float>(LinearEqualizer::kPoints), 0);
        e.play(toneOf(rate, 500, 5), 1, 1, 0);
        std::vector<float> s, buffer(2 * 960);
        for (int i = 0, n; (n = e.render(buffer.data(), 960)) >= 0; i++) {
            s.insert(s.end(), buffer.begin(), buffer.begin() + 2 * n);
            if (i == 40 || i == 160) e.setLinear(true);
            if (i == 100) e.setLinear(false);
        }
        const double worst = jump(s, 200, s.size() / 2 - 200, 500, rate, where);
        CHECK(std::fabs(s.size() / 2.0 / rate - 5) < 0.001 && worst < 0.001, "switching the linear equalizer loses nothing: %.4f s of 5, worst step %.5f at %.3f s", s.size() / 2.0 / rate, worst, where / double(rate));
        std::vector<Mark> marks;
        for (Mark m; e.nextMark(m);) marks.push_back(m);
        e.play(toneOf(rate, 500, 3), 2, 1, 1000);
        const auto again = renderAll(e, marks, 48000);
        CHECK(marks.size() == 2 && marks[1].positionMs == 1000 && marks[1].outFrame == static_cast<int64_t>(s.size() / 2) && std::fabs(tone(again, 0, 4800, 500, rate) - 0.5) < 0.01,
              "after a jump the linear equalizer answers at once");
    }
    {
        Engine e(rate);
        const float up[kBands] = {12, 12, 12, 12, 12, 12, 12, 12, 12, 12};
        e.equalizer().set(true, up, 0);
        e.setDirect(true);
        e.play(toneOf(rate, 500, 2, 1.f), 1, 1, 0);
        std::vector<Mark> marks;
        const auto s = renderAll(e, marks);
        std::vector<float> want(s.size());
        toneOf(rate, 500, 2, 1.f)->read(want.data(), static_cast<int>(want.size() / 2));
        CHECK(s == want && s.size() == 4u * rate, "direct output changes no sample, not even at full scale");
    }
}

static void loudness() {
    const auto measure = [](std::unique_ptr<Decoder> d, Loudness &l) {
        LoudnessMeter meter(std::move(d));
        while (meter.step()) {}
        return meter.result(l);
    };
    for (const int rate : {44100, 48000, 96000}) {
        Loudness a, b, c;
        const bool ok = measure(toneOf(rate, 997, 5, 1.f, 1), a) && measure(toneOf(rate, 1000, 5, 0.0707946f), b) && measure(toneOf(rate, 100, 5, 0.1f), c);
        // ITU-R BS.1770: 997 Hz at full scale in one channel is -3.01; EBU 3341: 1 kHz at -23 dB in both is -23
        CHECK(ok && std::fabs(a.lufs + 3.01) < 0.05 && std::fabs(b.lufs + 23) < 0.05 && std::fabs(a.peak - 1) < 0.001, "loudness at %d Hz: %.2f (-3.01), %.2f (-23.00), 100 Hz: %.2f LUFS", rate, a.lufs, b.lufs, c.lufs);
    }
    Loudness x;
    CHECK(!measure(toneOf(48000, 1000, 5, 0.f), x) && !measure(toneOf(48000, 1000, 0.3), x), "silence and snippets have no loudness");
}

/** Signal to noise ratio below 20 kHz of a one-bit stream with a sine on an exact bin. */
static double dsdQuality(const std::vector<float> &bits, double hz, double rate, double &level) {
    // a long decimating low-pass first, then a plain sum over the bins of the audible band
    const int down = 32, taps = 1024;
    std::vector<double> h(taps), pcm;
    double sum = 0;
    for (int i = 0; i < taps; i++) {
        const double x = i - (taps - 1) / 2.0, w = 2 * M_PI * i / (taps - 1), fc = 28000 / rate;
        h[i] = std::sin(2 * M_PI * fc * x) / (M_PI * x) * (0.35875 - 0.48829 * std::cos(w) + 0.14128 * std::cos(2 * w) - 0.01168 * std::cos(3 * w));
        sum += h[i];
    }
    for (double &v : h) v /= sum;
    for (size_t at = 0; at + taps < bits.size(); at += down) {
        double v = 0;
        for (int i = 0; i < taps; i++) v += h[i] * bits[at + i];
        pcm.push_back(v);
    }
    const size_t n = 8192, skip = 400;
    const double low = rate / down;
    double signal = 0, noise = 0, window = 0;
    std::vector<double> w(n);
    for (size_t i = 0; i < n; i++) {
        const double p = 2 * M_PI * i / n;
        w[i] = 0.35875 - 0.48829 * std::cos(p) + 0.14128 * std::cos(2 * p) - 0.01168 * std::cos(3 * p);
        window += w[i];
    }
    for (size_t k = 5; k * low / n < 20000; k++) {
        double re = 0, im = 0;
        const double c = 2 * std::cos(2 * M_PI * k / n);
        double s1 = 0, s2 = 0;
        for (size_t i = 0; i < n; i++) { const double s0 = w[i] * pcm[skip + i] + c * s1 - s2; s2 = s1; s1 = s0; }
        re = s1 - s2 * std::cos(2 * M_PI * k / n);
        im = s2 * std::sin(2 * M_PI * k / n);
        const double power = re * re + im * im;
        if (std::fabs(k * low / n - hz) < 6 * low / n) signal += power; else noise += power;
        if (std::fabs(k * low / n - hz) < low / n / 2) level = 2 * std::sqrt(power) / window;
    }
    return 10 * std::log10(signal / noise);
}

static void modulator() {
    for (const int dsd : {2822400, 5644800}) {
        DsdModulator m(dsd);
        const double hz = std::round(1000 * 8192 / (dsd / 32.0)) * (dsd / 32.0) / 8192;
        const int frames = 32 * 3528 * 10 / 32 * 2;
        for (const float level : {1.f, 0.1f}) {
            m.reset();
            std::vector<float> pcm(2 * static_cast<size_t>(frames)), bits;
            for (int i = 0; i < frames; i++) {
                pcm[2 * i] = level * static_cast<float>(std::sin(2 * M_PI * hz * i / DsdModulator::kInputRate));
                pcm[2 * i + 1] = 0;
            }
            std::vector<uint16_t> words;
            long ones = 0, all = 0;
            for (int at = 0; at < frames; at += 1764) {
                m.process(pcm.data() + 2 * at, std::min(1764, frames - at), words);
                for (size_t i = 0; i < words.size(); i += 2) {
                    for (int b = 15; b >= 0; b--) bits.push_back(words[i] >> b & 1 ? 1.f : -1.f);
                    ones += __builtin_popcount(words[i + 1]);
                    all += 16;
                }
            }
            double heard = 0;
            const double snr = dsdQuality(bits, hz, dsd, heard);
            CHECK(bits.size() == static_cast<size_t>(frames) * dsd / DsdModulator::kInputRate && snr > (level == 1 ? 100 : 80) && std::fabs(heard - level / 2) < 0.005 && std::labs(2 * ones - all) < 200,
                  "PCM to DSD%d at %3.0f dB: signal to noise %.1f dB below 20 kHz, level %.4f (half of %.1f)", dsd / 44100, 20 * std::log10(level), snr, heard, level);
        }
    }
}

// dsd <file> <hz>: the bits come out as they are in the file, also after a seek, and the engine does not touch them
static void dsd(const char *path, double hz) {
    std::string error;
    const auto open = [&](int64_t from = 0) {
        const int fd = ::open(path, O_RDONLY);
        auto d = openDecoder(fd, path, from, 0, error, true);
        ::close(fd);
        return d;
    };
    auto d = open();
    if (!d || !d->info().raw) { CHECK(false, "%s opens as DSD (%s)", path, error.c_str()); return; }
    const int rate = d->info().sampleRate;
    std::vector<float> all, t(2 * 1111);
    for (int n; (n = d->read(t.data(), 1111)) > 0;) all.insert(all.end(), t.begin(), t.begin() + 2 * n);
    std::vector<float> bits;
    for (size_t i = 0; i < all.size() && bits.size() < 1200000; i += 2) for (int b = 15; b >= 0; b--) bits.push_back(dsdBits(all[i]) >> b & 1 ? 1.f : -1.f);
    double level = 0;
    dsdQuality(bits, hz, rate * 16.0, level);
    double plain = 0; // the same tone as FFmpeg's own conversion hears it
    {
        auto pcm = load(path);
        std::vector<float> s;
        for (int n; (n = pcm->read(t.data(), 1111)) > 0;) s.insert(s.end(), t.begin(), t.begin() + 2 * n);
        plain = tone(s, s.size() / 8, s.size() / 8, hz, pcm->info().sampleRate);
    }
    d->seek(777);
    const int n = d->read(t.data(), 1000);
    const size_t at = 2 * static_cast<size_t>(777ll * rate / 1000);
    const bool sought = n > 0 && std::equal(t.begin(), t.begin() + 2 * n, all.begin() + static_cast<ptrdiff_t>(at));
    Engine e(rate, true);
    e.setVolume(0.5f, 0.5f);
    e.setLinear(true);
    e.play(open(), 1, 0.5f, 0);
    std::vector<Mark> marks;
    const auto out = renderAll(e, marks);
    float bars[20];
    e.spectrum(static_cast<int64_t>(out.size() / 2) - rate / 2, bars, 20);
    const int fd = ::open(path, O_RDONLY);
    auto normal = openDecoder(fd, path, 0, 0, error);
    ::close(fd);
    CHECK(out == all && sought && level > 0.05 && std::fabs(level / plain - 1) < 0.1 && normal && !normal->info().raw,
          "%s: %.3f s of DSD%.0f untouched, seek %s, tone %.4f (as PCM %.4f)", std::strrchr(path, '/') + 1, all.size() / 2.0 / rate, rate * 16.0 / 44100, sought ? "exact" : "WRONG", level, plain);
}

// usb <device node> <capture of fake_dac> <rate> <kind> <seconds>: what the DAC received is what was sent
static void usb(const char *node, const char *capture, int rate, int kindNumber, double seconds) {
    const auto kind = static_cast<UsbKind>(kindNumber);
    const int fd = ::open(node, O_RDWR);
    std::string error;
    auto dac = UsbDac::open(fd, error);
    if (!dac) { CHECK(false, "%s opens as a DAC: %s", node, error.c_str()); return; }
    std::printf("     %s\n", dac->describe().c_str());
    const int before = ::open(capture, O_RDONLY);
    ::lseek(before, 0, SEEK_END);
    if (dac->hasVolume()) dac->setVolume(0.5f);
    if (!dac->start(rate, kind, error)) { CHECK(false, "starts at %d Hz: %s", rate, error.c_str()); return; }
    const bool made = kind == UsbKind::MadeDop || kind == UsbKind::MadeNative, native = kind == UsbKind::NativeDsd || kind == UsbKind::MadeNative, isDsd = kind != UsbKind::Pcm;
    const int engineRate = made ? DsdModulator::kInputRate : rate, chunk = engineRate / 50, frames = static_cast<int>(seconds * 50) * chunk;
    std::mt19937 random(5);
    std::vector<float> sent(2 * static_cast<size_t>(frames));
    int depth = dac->bits();
    for (int i = 0; i < frames; i++)
        for (int c = 0; c < 2; c++) {
            float &x = sent[2 * static_cast<size_t>(i) + static_cast<size_t>(c)];
            if (made) x = 0.5f * static_cast<float>(std::sin(2 * M_PI * 1000 * i / engineRate));
            else if (isDsd) x = dsdSample(static_cast<uint16_t>(random() | 1)); // never looks like silence
            else x = (static_cast<float>(random() % (depth >= 24 ? 1 << 24 : 1 << 16)) - (depth >= 24 ? 1 << 23 : 1 << 15)) / static_cast<float>(depth >= 24 ? 1 << 23 : 1 << 15);
        }
    bool ok = true;
    int64_t paused = 0;
    for (int at = 0; at < frames && ok; at += chunk) {
        int done = 0;
        while (done < chunk && ok) {
            const int n = dac->write(sent.data() + 2 * static_cast<size_t>(at + done), chunk - done, 100);
            ok = n >= 0;
            done += std::max(0, n);
        }
        if (at / chunk == frames / chunk / 2) { // a pause in the middle must not lose anything
            dac->setPaused(true);
            usleep(200000);
            paused = dac->heard();
            usleep(100000);
            ok = ok && dac->heard() == paused;
            dac->setPaused(false);
        }
    }
    int64_t heard = 0;
    for (int i = 0; i < 100 && (heard = dac->heard()) < frames; i++) usleep(10000);
    const int underruns = dac->underruns();
    dac->stop();
    usleep(50000);
    std::vector<uint8_t> got;
    std::vector<uint8_t> part(1 << 20);
    for (ssize_t n; (n = ::read(before, part.data(), part.size())) > 0;) got.insert(got.end(), part.begin(), part.begin() + n);
    ::close(before);
    // unpack what the DAC saw; silence before, after and during the pause is left out
    const auto &formats = dac->formats();
    int slot = 4;
    for (const auto &f : formats) if (f.dsd == native && f.takes(static_cast<uint32_t>(native ? rate / 2 : rate)) && (depth == 0 || native || f.bits == depth)) slot = f.slotBytes;
    std::vector<uint32_t> want, have;
    bool marks = true;
    int lastMark = -1;
    const auto word = [&](size_t at) { uint32_t v = 0; for (int b = 0; b < slot; b++) v = native ? v << 8 | got[at + static_cast<size_t>(b)] : v | static_cast<uint32_t>(got[at + static_cast<size_t>(b)]) << (8 * (4 - slot + b)); return v; };
    for (size_t at = 0; at + 2 * static_cast<size_t>(slot) <= got.size(); at += 2 * static_cast<size_t>(slot)) {
        uint32_t l = word(at), r = word(at + static_cast<size_t>(slot));
        if (isDsd && !native) {
            const int mark = static_cast<int>(l >> 24);
            marks = marks && (mark == 0x05 || mark == 0xFA) && r >> 24 == l >> 24 && mark != lastMark;
            lastMark = mark;
            l = l >> 8 & 0xFFFF;
            r = r >> 8 & 0xFFFF;
        }
        const uint32_t quiet = native ? 0x69696969 : isDsd ? kDsdSilence : 0;
        if (l == quiet && r == quiet) continue;
        have.push_back(l);
        have.push_back(r);
    }
    if (made) {
        std::vector<float> bits;
        for (size_t i = 0; i < have.size(); i += 2) for (int b = native ? 31 : 15; b >= 0; b--) bits.push_back(have[i] >> b & 1 ? 1.f : -1.f);
        double level = 0;
        dsdQuality(bits, 1000, rate * 16.0, level);
        CHECK(ok && marks && level > 0.2 && level < 0.3 && heard >= frames - 64, "USB %d Hz kind %d: PCM arrives as DSD%d, tone %.3f of 0.250, markers %s", rate, kindNumber, rate * 16 / 44100, level, marks ? "fine" : "BROKEN");
        return;
    }
    for (int i = 0; i < frames; i++) {
        uint32_t w[2];
        for (int c = 0; c < 2; c++) {
            const float x = sent[2 * static_cast<size_t>(i) + static_cast<size_t>(c)];
            w[c] = isDsd ? dsdBits(x) : static_cast<uint32_t>(static_cast<int32_t>(static_cast<double>(x) * 2147483648.0));
        }
        if (native) {
            if (i % 2 == 0) { want.push_back(w[0] << 16); want.push_back(w[1] << 16); }
            else { want[want.size() - 2] |= w[0]; want[want.size() - 1] |= w[1]; }
            continue;
        }
        if (w[0] || w[1]) { want.push_back(w[0]); want.push_back(w[1]); }
    }
    size_t same = 0;
    while (same < want.size() && same < have.size() && want[same] == have[same]) same++;
    CHECK(ok && have == want && heard == frames && marks && underruns <= 1, "USB %d Hz kind %d, %d bytes per sample: %zu of %zu samples identical (%zu arrived), heard %lld of %d, %d underruns, pause %s", rate, kindNumber, slot, same, want.size(),
          have.size(), static_cast<long long>(heard), frames, underruns, paused > 0 ? "held" : "?");
}

int main(int argc, char **argv) {
    const std::string mode = argc > 1 ? argv[1] : "";
    if (mode == "file" && argc == 5) file(argv[2], atof(argv[3]), atof(argv[4]));
    else if (mode == "equalizer") equalizer();
    else if (mode == "linear") linear();
    else if (mode == "mixing") mixing();
    else if (mode == "loudness") loudness();
    else if (mode == "modulator") modulator();
    else if (mode == "usb" && argc == 7) usb(argv[2], argv[3], atoi(argv[4]), atoi(argv[5]), atof(argv[6]));
    else if (mode == "dsd" && argc == 4) dsd(argv[2], atof(argv[3]));
    else if (mode == "gapless" && argc == 6) gapless(argv[2], argv[3], atof(argv[4]), atoi(argv[5]));
    else if (mode == "queue" && argc == 5) queue(argv[2], argv[3], argv[4]);
    else if (mode == "range" && argc == 4) range(argv[2], atof(argv[3]));
    else if (mode == "tags" && argc == 3) tags(argv[2]);
    else std::printf("usage: engine_test file|equalizer|linear|mixing|loudness|modulator|dsd|gapless|queue|range|tags ...\n"), failures++;
    return failures ? 1 : 0;
}
