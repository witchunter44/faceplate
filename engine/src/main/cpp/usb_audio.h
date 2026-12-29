// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once
#include "dsd.h"

#include <atomic>
#include <condition_variable>
#include <cstdint>
#include <memory>
#include <mutex>
#include <string>
#include <thread>
#include <vector>

namespace faceplate {

/** What travels over the cable. */
enum class UsbKind {
    Pcm = 0,
    Dop = 1,       // engine delivers DSD bits, they go out inside 24-bit PCM
    NativeDsd = 2, // engine delivers DSD bits, they go out as they are; for DACs that announce it
    MadeDop = 3,   // engine delivers PCM at 352.8 kHz, it is turned into DSD
    MadeNative = 4,
};

/**
 * A USB audio device (class 1 or 2) driven from user space. Android's own driver and mixer are out of the way,
 * so the DAC gets the samples of the file at the rate of the file.
 */
class UsbDac {
public:
    struct Range {
        uint32_t min, max, step;
    };
    /** One alternate setting that plays stereo. */
    struct Format {
        int interface = 0, alt = 0, endpoint = 0, packetBytes = 0, interval = 1, feedback = 0, feedbackInterval = 1, feedbackBytes = 4;
        int slotBytes = 0, bits = 0, channels = 0, terminal = 0, clock = 0;
        bool dsd = false, rateOnEndpoint = false;
        std::vector<Range> rates;
        bool takes(uint32_t rate) const;
    };

    /** Works on a duplicate of fd, the open device node. Takes the audio part of the device away from Android until it is destroyed. */
    static std::unique_ptr<UsbDac> open(int fd, std::string &error);
    ~UsbDac();

    const std::vector<Format> &formats() const { return formats_; }
    /** rate: PCM or word rate of the stream. For DSD kinds: one sixteenth of the DSD rate, whatever the way it is packed. */
    bool supports(int rate, UsbKind kind) const { return pick(rate, kind) != nullptr; }
    bool hasVolume() const { return volumeUnit_ > 0; }
    int bits() const;

    /** Starts or changes the stream. engineRate(rate, kind) is what write() then expects. */
    bool start(int rate, UsbKind kind, std::string &error);
    void stop();
    /** Blocks until everything is queued or waitMs are over. Frames taken, -1 when the device is gone. */
    int write(const float *samples, int frames, int waitMs);
    void setPaused(bool paused);
    /** Forgets what is queued. */
    void flush();
    /** Frames that have left for the DAC since the last flush. */
    int64_t heard();
    /** 0..1, by the DAC itself. */
    void setVolume(float volume);
    bool gone() const { return gone_; }
    /** For tests and the information screen. */
    std::string describe() const;
    int underruns() const { return underruns_; }

private:
    struct Urb;
    struct Unit {
        int id, kind;
        std::vector<int> sources;
        int clock = 0;
        std::vector<uint32_t> controls;
    };
    UsbDac() = default;
    bool parse(const std::vector<uint8_t> &d, int configuration, std::string &error);
    bool claim(int interface);
    int control(int type, int request, int value, int index, void *data, int size) const;
    int clockOf(int entity, int depth = 0) const;
    void readRates();
    void findVolume();
    const Format *pick(int rate, UsbKind kind) const;
    bool selectRate(const Format &f, uint32_t rate);
    void loop();
    void fill(Urb &urb);
    void pack(uint8_t *out, int frames);
    void silence(uint8_t *out, int frames);
    void takeFeedback(const uint8_t *data, int size);
    void join();

    int fd_ = -1, version_ = 1, controlInterface_ = 0;
    bool highSpeed_ = false;
    std::vector<int> claimed_;
    std::vector<Unit> units_;
    std::vector<Format> formats_;
    int volumeUnit_ = 0, volumeChannels_ = 0; // 0: the master control, otherwise one control per channel
    int16_t volumeMin_ = 0, volumeMax_ = 0, volumeStep_ = 1;
    std::vector<int16_t> volumeBefore_;

    // the running stream
    Format format_;
    UsbKind kind_ = UsbKind::Pcm;
    int rate_ = 0, wireRate_ = 0, frameBytes_ = 0;
    std::unique_ptr<DsdModulator> modulator_;
    std::vector<uint16_t> made_;
    std::thread thread_;
    std::atomic<bool> quit_{false}, gone_{false};
    std::atomic<int> underruns_{0};

    std::mutex lock_;
    std::condition_variable room_;
    std::vector<uint32_t> ring_; // two words per frame, as they go out: PCM on top of 32 bits, or 16 or 32 bits of DSD
    size_t head_ = 0, count_ = 0; // frames
    int half_ = -1;               // native DSD joins two engine frames; 1 when one is waiting in halfWord_
    uint32_t halfWord_[2] = {};
    bool paused_ = false;
    int64_t heard_ = 0;
    uint32_t epoch_ = 0;

    // stream thread
    double perPacket_ = 0, nominal_ = 0, debt_ = 0;
    uint32_t noise_ = 0x12345678;
    int marker_ = 0;
    std::vector<std::unique_ptr<Urb>> lost_;
};

} // namespace faceplate
