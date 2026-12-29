// SPDX-License-Identifier: GPL-3.0-or-later
#include "decoder.h"

#include <algorithm>
#include <cctype>
#include <set>

namespace faceplate {

std::string lowerExtension(const std::string &name) {
    const auto dot = name.find_last_of('.');
    if (dot == std::string::npos) return {};
    std::string ext = name.substr(dot + 1);
    std::transform(ext.begin(), ext.end(), ext.begin(), [](unsigned char c) { return std::tolower(c); });
    return ext;
}

bool isModuleName(const std::string &name) {
    static const std::set<std::string> extensions = {
        "mod", "xm", "s3m", "it", "mptm", "stm", "nst", "m15", "stk", "wow", "ult", "669", "mtm", "med", "far", "mdl", "ams",
        "dsm", "amf", "okt", "dmf", "ptm", "psm", "mt2", "dbm", "digi", "imf", "j2b", "gdm", "umx", "plm", "mo3", "xpk", "ppm",
        "mmcmp", "sfx", "sfx2", "mms", "pt36", "ice", "st26", "stp", "stx", "symmod", "gt2", "gtk", "c67", "fmt", "dtm", "rtm"};
    if (extensions.count(lowerExtension(name))) return true;
    // Amiga habit: the type comes first, as in "mod.cream of the earth"
    std::string head = name.substr(0, 4);
    std::transform(head.begin(), head.end(), head.begin(), [](unsigned char c) { return std::tolower(c); });
    return head == "mod.";
}

namespace {

/** A slice of another decoder, cut on exact sample frames so that neighbouring CUE tracks join without a gap. */
class RangeDecoder : public Decoder {
public:
    RangeDecoder(std::unique_ptr<Decoder> inner, int64_t startMs, int64_t endMs) : inner_(std::move(inner)), startMs_(startMs) {
        info_ = inner_->info();
        const int64_t total = info_.durationMs;
        if (endMs <= 0 || (total > 0 && endMs >= total)) endMs = 0; // runs to the end of the file
        if (endMs > 0) lengthFrames_ = frames(endMs) - frames(startMs);
        if (endMs > 0 || total > 0) info_.durationMs = std::max<int64_t>(0, (endMs > 0 ? endMs : total) - startMs);
    }
    bool begin() { return startMs_ == 0 || inner_->seek(startMs_); }

    int read(float *out, int maxFrames) override {
        if (lengthFrames_ >= 0) maxFrames = static_cast<int>(std::min<int64_t>(maxFrames, lengthFrames_ - position_));
        if (maxFrames <= 0) return 0;
        const int n = inner_->read(out, maxFrames);
        if (n > 0) position_ += n;
        return n;
    }
    bool seek(int64_t ms) override {
        position_ = frames(startMs_ + ms) - frames(startMs_);
        return inner_->seek(startMs_ + ms);
    }

private:
    int64_t frames(int64_t ms) const { return ms * info_.sampleRate / 1000; }
    std::unique_ptr<Decoder> inner_;
    int64_t startMs_;
    int64_t lengthFrames_ = -1;
    int64_t position_ = 0;
};

} // namespace

std::unique_ptr<Decoder> openDecoder(int fd, const std::string &name, int64_t startMs, int64_t endMs, std::string &error, bool keepDsd) {
    std::unique_ptr<Decoder> decoder;
    std::string secondError;
    if (keepDsd) decoder = openDsd(fd, name, secondError);
    if (decoder) {
        // DSD, as it is
    } else if (isModuleName(name)) {
        decoder = openModule(fd, error);
        if (!decoder) decoder = openFfmpeg(fd, name, secondError);
    } else {
        decoder = openFfmpeg(fd, name, error);
        if (!decoder) decoder = openModule(fd, secondError);
    }
    if (!decoder) return nullptr;
    error.clear();
    if (startMs <= 0 && endMs <= 0) return decoder;
    auto range = std::make_unique<RangeDecoder>(std::move(decoder), std::max<int64_t>(0, startMs), endMs);
    if (!range->begin()) {
        error = "cannot seek in this file";
        return nullptr;
    }
    return range;
}

} // namespace faceplate
