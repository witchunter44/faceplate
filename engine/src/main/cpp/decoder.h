// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once
#include <cstdint>
#include <memory>
#include <string>

namespace faceplate {

struct StreamInfo {
    int sampleRate = 0;
    int channels = 0;       // channels in the file; read() always delivers stereo
    int bits = 0;           // 0 when the format has no meaningful bit depth (MP3, Opus...)
    int bitrate = 0;        // bits per second, 0 when unknown
    int64_t durationMs = 0; // 0 when unknown
    std::string codec;
    bool raw = false;       // the "samples" are DSD bits, see dsd.h
};

/** Delivers interleaved stereo float at the sample rate of the file. Not thread safe. */
class Decoder {
public:
    virtual ~Decoder() = default;
    const StreamInfo &info() const { return info_; }
    /** Frames written to out, 0 at the end of the track. Damaged parts are skipped, not reported. */
    virtual int read(float *out, int maxFrames) = 0;
    virtual bool seek(int64_t ms) = 0;

protected:
    StreamInfo info_;
};

/** Neither function takes ownership of fd: each decoder works on its own duplicate. */
std::unique_ptr<Decoder> openFfmpeg(int fd, const std::string &name, std::string &error);
/** The bits of a DSD file as they are. Fails for every other format, and for DSD that is compressed. */
std::unique_ptr<Decoder> openDsd(int fd, const std::string &name, std::string &error);
std::unique_ptr<Decoder> openModule(int fd, std::string &error);

/**
 * Opens anything the app can play. A part of a file (a CUE track) is chosen with startMs and endMs;
 * endMs <= 0 means up to the end. keepDsd: DSD files are not turned into PCM (info().raw tells).
 */
std::unique_ptr<Decoder> openDecoder(int fd, const std::string &name, int64_t startMs, int64_t endMs, std::string &error, bool keepDsd = false);

bool isModuleName(const std::string &name);
std::string lowerExtension(const std::string &name);

} // namespace faceplate
