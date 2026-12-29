// SPDX-License-Identifier: GPL-3.0-or-later
#include "decoder.h"
#include "dsd.h"

#include <algorithm>
#include <cerrno>
#include <mutex>
#include <sys/stat.h>
#include <unistd.h>
#include <vector>

extern "C" {
#include <libavcodec/avcodec.h>
#include <libavformat/avformat.h>
#include <libavutil/channel_layout.h>
#include <libavutil/opt.h>
#include <libswresample/swresample.h>
}

namespace faceplate {
namespace {

std::string describe(int code) {
    char text[AV_ERROR_MAX_STRING_SIZE] = {};
    av_strerror(code, text, sizeof text);
    return text;
}

/** Codecs need some audio before the target to settle (the MP3 bit reservoir, 80 ms for Opus). */
constexpr int64_t kPrerollMs = 120;
constexpr int kMaxErrorsInRow = 200;

class FfmpegDecoder : public Decoder {
public:
    /** raw: hands out the bits of a DSD file as dsd.h describes, and refuses everything else. */
    explicit FfmpegDecoder(bool raw = false) : raw_(raw) {}
    ~FfmpegDecoder() override {
        close();
        if (fd_ >= 0) ::close(fd_);
    }

    bool open(int fd, const std::string &name, std::string &error) {
        fd_ = ::dup(fd);
        name_ = name;
        struct stat st {};
        if (fd_ < 0 || fstat(fd_, &st) != 0) {
            error = "cannot read the file";
            return false;
        }
        size_ = st.st_size;
        return openStream(error);
    }

    int read(float *out, int maxFrames) override {
        for (;;) {
            if (pendingPos_ < pendingFrames_) {
                const int n = std::min(maxFrames, pendingFrames_ - pendingPos_);
                std::copy_n(pending_.data() + 2 * pendingPos_, 2 * n, out);
                pendingPos_ += n;
                return n;
            }
            if (!decodeFrame()) return 0;
        }
    }

    bool seek(int64_t ms) override {
        ms = std::max<int64_t>(0, ms);
        const int64_t start = stream()->start_time == AV_NOPTS_VALUE ? 0 : stream()->start_time;
        const auto ts = [&](int64_t at) { return start + av_rescale_q(at, AVRational{1, 1000}, stream()->time_base); };
        pendingFrames_ = pendingPos_ = 0;
        if (av_seek_frame(format_, streamIndex_, ts(std::max<int64_t>(0, ms - kPrerollMs)), AVSEEK_FLAG_BACKWARD) >= 0) {
            avcodec_flush_buffers(codec_);
            odd_ = -1;
            draining_ = ended_ = false;
            skipToFrame_ = av_rescale_q(start, stream()->time_base, AVRational{1, info_.sampleRate}) + ms * info_.sampleRate / 1000; // rounded as RangeDecoder does
            skipCount_ = 0;
            cursor_ = packetPts_ = AV_NOPTS_VALUE;
            // Decode up to the target now, to learn whether this container lands where it says
            if (decodeFrame()) return true;
        }
        // It does not, or it cannot seek at all: start again and throw away what comes before the target
        close();
        std::string error;
        if (!openStream(error)) return false;
        skipToFrame_ = AV_NOPTS_VALUE;
        skipCount_ = ms * info_.sampleRate / 1000;
        return true;
    }

private:
    AVStream *stream() const { return format_->streams[streamIndex_]; }

    static int readBytes(void *self, uint8_t *buffer, int size) {
        auto *d = static_cast<FfmpegDecoder *>(self);
        ssize_t n;
        do n = ::pread(d->fd_, buffer, static_cast<size_t>(size), d->offset_);
        while (n < 0 && errno == EINTR);
        if (n < 0) return AVERROR(errno);
        if (n == 0) return AVERROR_EOF;
        d->offset_ += n;
        return static_cast<int>(n);
    }

    static int64_t seekBytes(void *self, int64_t offset, int whence) {
        auto *d = static_cast<FfmpegDecoder *>(self);
        switch (whence & ~AVSEEK_FORCE) {
            case AVSEEK_SIZE: return d->size_;
            case SEEK_SET: break;
            case SEEK_CUR: offset += d->offset_; break;
            case SEEK_END: offset += d->size_; break;
            default: return AVERROR(EINVAL);
        }
        if (offset < 0) return AVERROR(EINVAL);
        return d->offset_ = offset;
    }

    bool openStream(std::string &error) {
        const auto fail = [&](const std::string &why) {
            error = why;
            close();
            return false;
        };
        offset_ = 0;
        constexpr int kIoBuffer = 64 * 1024;
        auto *buffer = static_cast<uint8_t *>(av_malloc(kIoBuffer));
        io_ = avio_alloc_context(buffer, kIoBuffer, 0, this, readBytes, nullptr, seekBytes);
        format_ = avformat_alloc_context();
        format_->pb = io_;
        format_->flags |= AVFMT_FLAG_CUSTOM_IO;
        // the name only helps to recognise formats without a signature
        int rc = avformat_open_input(&format_, name_.c_str(), nullptr, nullptr);
        if (rc < 0) return fail("unknown format: " + describe(rc));
        rc = avformat_find_stream_info(format_, nullptr);
        if (rc < 0) return fail("damaged file: " + describe(rc));

        const AVCodec *codec = nullptr;
        streamIndex_ = av_find_best_stream(format_, AVMEDIA_TYPE_AUDIO, -1, -1, &codec, 0);
        if (streamIndex_ < 0 || !codec) return fail(streamIndex_ == AVERROR_DECODER_NOT_FOUND ? "unsupported codec" : "no audio inside");
        for (unsigned i = 0; i < format_->nb_streams; i++)
            if (static_cast<int>(i) != streamIndex_) format_->streams[i]->discard = AVDISCARD_ALL;

        codec_ = avcodec_alloc_context3(codec);
        avcodec_parameters_to_context(codec_, stream()->codecpar);
        codec_->pkt_timebase = stream()->time_base;
        codec_->thread_count = 1;
        rc = avcodec_open2(codec_, codec, nullptr);
        if (rc < 0) return fail("cannot start the decoder: " + describe(rc));
        if (codec_->sample_rate <= 0 || codec_->ch_layout.nb_channels <= 0) return fail("damaged file");
        packet_ = av_packet_alloc();
        frame_ = av_frame_alloc();

        const AVCodecParameters *par = stream()->codecpar;
        const auto id = par->codec_id;
        const bool dsd = id == AV_CODEC_ID_DSD_LSBF || id == AV_CODEC_ID_DSD_MSBF || id == AV_CODEC_ID_DSD_LSBF_PLANAR || id == AV_CODEC_ID_DSD_MSBF_PLANAR;
        if (raw_ && !dsd) return fail("not a DSD file");
        info_.raw = raw_;
        info_.sampleRate = raw_ ? codec_->sample_rate / 2 : codec_->sample_rate; // FFmpeg counts bytes, we count pairs of them
        info_.channels = codec_->ch_layout.nb_channels;
        info_.codec = codec->name;
        info_.bits = par->bits_per_raw_sample ? par->bits_per_raw_sample : par->bits_per_coded_sample;
        const AVCodecDescriptor *d = avcodec_descriptor_get(par->codec_id);
        if (d && !(d->props & AV_CODEC_PROP_LOSSLESS)) info_.bits = 0;
        info_.bitrate = static_cast<int>(par->bit_rate > 0 ? par->bit_rate : format_->bit_rate);
        if (stream()->duration > 0) info_.durationMs = av_rescale_q(stream()->duration, stream()->time_base, AVRational{1, 1000});
        else if (format_->duration > 0) info_.durationMs = format_->duration / (AV_TIME_BASE / 1000);
        if (info_.bitrate <= 0 && info_.durationMs > 0) info_.bitrate = static_cast<int>(size_ * 8000 / info_.durationMs);

        draining_ = ended_ = false;
        odd_ = -1;
        errors_ = 0;
        pendingFrames_ = pendingPos_ = 0;
        skipToFrame_ = AV_NOPTS_VALUE;
        skipCount_ = 0;
        return true;
    }

    void close() {
        swr_free(&swr_);
        av_channel_layout_uninit(&swrLayout_);
        swrRate_ = 0;
        av_frame_free(&frame_);
        av_packet_free(&packet_);
        avcodec_free_context(&codec_);
        avformat_close_input(&format_);
        if (io_) {
            av_freep(&io_->buffer);
            avio_context_free(&io_);
        }
    }

    /** Reads the bits of the next packet of a DSD file. False at the end. */
    bool readBits() {
        const AVCodecID id = stream()->codecpar->codec_id;
        const bool planar = id == AV_CODEC_ID_DSD_LSBF_PLANAR || id == AV_CODEC_ID_DSD_MSBF_PLANAR;
        const bool lowFirst = id == AV_CODEC_ID_DSD_LSBF || id == AV_CODEC_ID_DSD_LSBF_PLANAR;
        const auto turn = [&](uint8_t v) -> int { return lowFirst ? static_cast<int>(((v * 0x0802u & 0x22110u) | (v * 0x8020u & 0x88440u)) * 0x10101u >> 16 & 0xFF) : v; };
        const int channels = info_.channels, right = channels > 1 ? 1 : 0;
        while (!ended_ && av_read_frame(format_, packet_) >= 0) {
            if (packet_->stream_index != streamIndex_ || packet_->size < channels) {
                av_packet_unref(packet_);
                continue;
            }
            const int each = packet_->size / channels;
            const auto at = [&](int channel, int i) { return turn(packet_->data[planar ? channel * each + i : i * channels + channel]); };
            if (static_cast<int>(pending_.size()) < each + 2) pending_.resize(static_cast<size_t>(each) + 2);
            int n = 0, i = 0;
            const auto put = [&](int l0, int r0, int l1, int r1) {
                pending_[2 * n] = dsdSample(static_cast<uint16_t>(l0 << 8 | l1));
                pending_[2 * n + 1] = dsdSample(static_cast<uint16_t>(r0 << 8 | r1));
                n++;
            };
            if (odd_ >= 0) {
                put(odd_ >> 8, odd_ & 0xFF, at(0, 0), at(right, 0));
                i = 1;
                odd_ = -1;
            }
            for (; i + 1 < each; i += 2) put(at(0, i), at(right, i), at(0, i + 1), at(right, i + 1));
            if (i < each) odd_ = at(0, i) << 8 | at(right, i);
            const int64_t pts = packet_->pts;
            av_packet_unref(packet_);
            if (keep(n, pts)) return true;
        }
        ended_ = true;
        return false;
    }

    /** Decodes until some audio waits in pending_. False at the end. */
    bool decodeFrame() {
        if (!codec_) return false;
        if (raw_) return readBits();
        while (!ended_) {
            int rc = avcodec_receive_frame(codec_, frame_);
            if (rc == 0) {
                errors_ = 0;
                const bool got = takeFrame();
                av_frame_unref(frame_);
                if (got) return true;
                continue;
            }
            if (rc == AVERROR_EOF) break;
            if (rc != AVERROR(EAGAIN) && ++errors_ > kMaxErrorsInRow) break;
            if (draining_) {
                if (rc == AVERROR(EAGAIN)) break;
                continue;
            }
            rc = av_read_frame(format_, packet_);
            if (rc < 0) {
                draining_ = true;
                avcodec_send_packet(codec_, nullptr);
                continue;
            }
            if (packet_->stream_index == streamIndex_) {
                if (packet_->pts != AV_NOPTS_VALUE) packetPts_ = packet_->pts;
                rc = avcodec_send_packet(codec_, packet_);
                if (rc < 0 && rc != AVERROR(EAGAIN) && ++errors_ > kMaxErrorsInRow) {
                    av_packet_unref(packet_);
                    break;
                }
            }
            av_packet_unref(packet_);
        }
        ended_ = true;
        return false;
    }

    bool prepareConverter() {
        const auto fmt = static_cast<AVSampleFormat>(frame_->format);
        if (swr_ && fmt == swrFormat_ && frame_->sample_rate == swrRate_ && av_channel_layout_compare(&frame_->ch_layout, &swrLayout_) == 0)
            return true;
        swr_free(&swr_);
        av_channel_layout_uninit(&swrLayout_);
        av_channel_layout_copy(&swrLayout_, &frame_->ch_layout);
        swrFormat_ = fmt;
        swrRate_ = frame_->sample_rate;
        AVChannelLayout in{};
        if (frame_->ch_layout.order == AV_CHANNEL_ORDER_UNSPEC) av_channel_layout_default(&in, frame_->ch_layout.nb_channels);
        else av_channel_layout_copy(&in, &frame_->ch_layout);
        const AVChannelLayout stereo = AV_CHANNEL_LAYOUT_STEREO;
        // A few files change their rate half way; those parts are brought to the rate the track started with
        int rc = swr_alloc_set_opts2(&swr_, &stereo, AV_SAMPLE_FMT_FLT, info_.sampleRate, &in, fmt, frame_->sample_rate, 0, nullptr);
        av_channel_layout_uninit(&in);
        // surround mixed down to stereo is scaled so that it cannot overload
        if (rc >= 0 && frame_->ch_layout.nb_channels > 2) av_opt_set_double(swr_, "rematrix_maxval", 1.0, 0);
        if (rc < 0 || (rc = swr_init(swr_)) < 0) {
            swr_free(&swr_);
            return false;
        }
        return true;
    }

    bool takeFrame() {
        if (frame_->nb_samples <= 0 || !prepareConverter()) return false;
        const int room = swr_get_out_samples(swr_, frame_->nb_samples);
        if (static_cast<int>(pending_.size()) < room * 2) pending_.resize(room * 2);
        auto *out = reinterpret_cast<uint8_t *>(pending_.data());
        const int n = swr_convert(swr_, &out, room, const_cast<const uint8_t **>(frame_->extended_data), frame_->nb_samples);
        return n > 0 && keep(n, frame_->pts);
    }

    /** Drops what lies before the target of a seek from the n frames in pending_. False when nothing is left. */
    bool keep(int n, int64_t framePts) {
        int drop = 0;
        if (skipToFrame_ != AV_NOPTS_VALUE) {
            // Many containers stamp packets only, and one packet can hold minutes of audio (APE),
            // so frames without a time of their own are counted on from the last one that had it
            const int64_t pts = framePts != AV_NOPTS_VALUE ? framePts : cursor_ == AV_NOPTS_VALUE ? packetPts_ : AV_NOPTS_VALUE;
            if (pts != AV_NOPTS_VALUE) cursor_ = av_rescale_q(pts, stream()->time_base, AVRational{1, info_.sampleRate});
            if (cursor_ == AV_NOPTS_VALUE) {
                ended_ = true; // nothing says where this audio comes from
                return false;
            }
            const int64_t at = cursor_;
            cursor_ += n;
            if (at + n <= skipToFrame_) return false;
            drop = static_cast<int>(std::max<int64_t>(0, skipToFrame_ - at));
            skipToFrame_ = AV_NOPTS_VALUE;
        } else if (skipCount_ > 0) {
            drop = static_cast<int>(std::min<int64_t>(n, skipCount_));
            skipCount_ -= drop;
        }
        pendingPos_ = drop;
        pendingFrames_ = n;
        return pendingPos_ < pendingFrames_;
    }

    const bool raw_;
    int odd_ = -1; // a byte of each channel that waits for its other half
    int fd_ = -1;
    std::string name_;
    int64_t size_ = 0, offset_ = 0;
    AVIOContext *io_ = nullptr;
    AVFormatContext *format_ = nullptr;
    AVCodecContext *codec_ = nullptr;
    AVPacket *packet_ = nullptr;
    AVFrame *frame_ = nullptr;
    int streamIndex_ = -1;

    SwrContext *swr_ = nullptr;
    AVChannelLayout swrLayout_{};
    AVSampleFormat swrFormat_ = AV_SAMPLE_FMT_NONE;
    int swrRate_ = 0;

    std::vector<float> pending_;
    int pendingFrames_ = 0, pendingPos_ = 0;
    int64_t skipToFrame_ = AV_NOPTS_VALUE; // absolute frame, used when the container can seek
    int64_t cursor_ = AV_NOPTS_VALUE;      // absolute frame that the next decoded frame starts at
    int64_t packetPts_ = AV_NOPTS_VALUE;
    int64_t skipCount_ = 0;                // frames still to throw away, used when it cannot
    bool draining_ = false, ended_ = false;
    int errors_ = 0;
};

} // namespace

static std::unique_ptr<Decoder> openWith(bool raw, int fd, const std::string &name, std::string &error) {
    static std::once_flag quiet;
    std::call_once(quiet, [] { av_log_set_level(AV_LOG_QUIET); });
    auto decoder = std::make_unique<FfmpegDecoder>(raw);
    if (!decoder->open(fd, name, error)) return nullptr;
    return decoder;
}

std::unique_ptr<Decoder> openFfmpeg(int fd, const std::string &name, std::string &error) { return openWith(false, fd, name, error); }
std::unique_ptr<Decoder> openDsd(int fd, const std::string &name, std::string &error) { return openWith(true, fd, name, error); }

} // namespace faceplate
