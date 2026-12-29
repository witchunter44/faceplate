// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once
#include "decoder.h"
#include "dsp.h"
#include "linear.h"

#include <condition_variable>
#include <deque>
#include <mutex>
#include <thread>
#include <vector>

struct SwrContext;

namespace faceplate {

/** From output frame outFrame on, track `serial` is heard, beginning at positionMs. */
struct Mark {
    int64_t outFrame, serial, positionMs;
};

/**
 * Decodes ahead on its own thread and hands out finished stereo float at one fixed rate.
 * Tracks follow each other without a gap, whatever their formats are.
 */
class Engine {
public:
    /** raw: the tracks are DSD bits packed by openDsd(); they pass through untouched, whatever the settings are. */
    explicit Engine(int outputRate, bool raw = false);
    ~Engine();

    /** Drops everything and starts with this track. */
    void play(std::unique_ptr<Decoder> decoder, int64_t serial, float gain, int64_t startMs);
    /** What comes after track `after`. Null: nothing. Audio decoded from any other follow-up is thrown away. fadeMs: how long the two overlap. */
    void setNext(int64_t after, std::unique_ptr<Decoder> decoder, int64_t serial, float gain, int fadeMs = 0);
    /** Glides to another gain, for a track whose loudness was measured while it was already playing. */
    void setGain(int64_t serial, float gain);
    void seek(int64_t ms);
    void stop();

    /** Audio thread. Frames delivered; 0 when the decoder is late; -1 when the last track is over. */
    int render(float *out, int frames);
    bool nextMark(Mark &mark);
    /** Track being decoded, which runs a few seconds ahead of the one being heard. */
    int64_t decodingSerial();

    Equalizer &equalizer() { return equalizer_; }
    /** The equalizer without phase shift, used instead of the other one while it is on. */
    LinearEqualizer &linear() { return linear_; }
    void setLinear(bool on) { linearWanted_ = on; }
    /** Leaves out the equalizers and the limiter: with the volume at its maximum the samples of the file come out unchanged. */
    void setDirect(bool on) { direct_ = on; }
    void setVolume(float volume, float balance);
    /** Looks at what is heard at this output frame. */
    void spectrum(int64_t outFrame, float *bars, int count);
    void scope(int64_t outFrame, float *points, int count);

private:
    struct Track {
        std::unique_ptr<Decoder> decoder;
        int64_t serial = 0;
        float gain = 1;
        float gainNow = -1; // glides to gain; negative before the first sample
    };
    struct Block {
        int64_t serial, positionMs;
        std::vector<float> samples;
        size_t used = 0; // frames
    };

    void work();
    void decodeSome(std::unique_lock<std::mutex> &hold);
    void push(int64_t serial, int64_t positionMs, const float *samples, int frames);
    std::vector<float> resample(const float *in, int frames, int rate);
    void clearQueue();
    void beginFade(int64_t serial, int64_t frames);
    int pull(float *out, int frames);
    void window(int64_t outFrame, float *out, int count);

    const int rate_;
    const bool raw_;
    Equalizer equalizer_;
    LinearEqualizer linear_;
    Limiter limiter_;
    Spectrum spectrum_;

    std::mutex lock_;
    std::condition_variable wakeWorker_, wakeReader_;
    std::thread worker_;
    bool quit_ = false;
    Track current_, next_;
    bool decoding_ = false; // the worker holds the decoder of current_ and works without the lock
    bool sourceEnded_ = true, finished_ = true;
    uint64_t generation_ = 0; // changes whenever queued audio becomes invalid
    int64_t decodedFrames_ = 0;
    int64_t seekMs_ = -1;
    std::deque<Block> queue_;
    int64_t queuedFrames_ = 0;
    int64_t fadeFrames_ = 0; // how long the end of this track will overlap with the next one
    struct {
        int64_t serial = -1, positionMs = 0;
        std::vector<float> tail; // the end of the previous track, before fading: it is needed again when the follow-up changes
        size_t mixed = 0;        // frames of it already mixed into the new track
        int64_t pushed = 0;      // frames of the new track queued since the fade began
    } fade_;
    std::deque<Mark> marks_;
    int64_t rendered_ = 0, heardSerial_ = -1;
    bool markNeeded_ = true;
    bool resetFilters_ = false;

    // audio thread: the linear equalizer holds back this many frames that were pulled but not handed out yet
    int held_ = 0;
    bool draining_ = false;
    std::atomic<bool> linearWanted_{false}, direct_{false};

    SwrContext *swr_ = nullptr; // worker thread
    int swrRate_ = 0;
    bool resetResampler_ = false;

    std::atomic<float> left_{1}, right_{1};
    float nowLeft_ = 1, nowRight_ = 1;

    std::mutex ringLock_;
    std::vector<float> ring_;
    int64_t ringEnd_ = 0;
};

} // namespace faceplate
