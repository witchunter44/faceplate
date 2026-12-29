// SPDX-License-Identifier: GPL-3.0-or-later
#include "decoder.h"

#include <cctype>
#include <libopenmpt/libopenmpt.h>
#include <sys/stat.h>
#include <unistd.h>
#include <vector>

namespace faceplate {
namespace {

constexpr int kRate = 48000;
constexpr int64_t kMaxModule = 64 * 1024 * 1024;

void silent(const char *, void *) {}

class ModuleDecoder : public Decoder {
public:
    explicit ModuleDecoder(openmpt_module *module) : module_(module) {
        openmpt_module_set_repeat_count(module_, 0);
        openmpt_module_set_render_param(module_, OPENMPT_MODULE_RENDER_INTERPOLATIONFILTER_LENGTH, 8);
        info_.sampleRate = kRate;
        info_.channels = openmpt_module_get_num_channels(module_);
        info_.durationMs = static_cast<int64_t>(openmpt_module_get_duration_seconds(module_) * 1000.0);
        const char *type = openmpt_module_get_metadata(module_, "type");
        info_.codec = type ? type : "module";
        openmpt_free_string(type);
        for (char &c : info_.codec) c = static_cast<char>(std::tolower(static_cast<unsigned char>(c)));
    }
    ~ModuleDecoder() override { openmpt_module_destroy(module_); }

    int read(float *out, int maxFrames) override {
        return static_cast<int>(openmpt_module_read_interleaved_float_stereo(module_, kRate, static_cast<size_t>(maxFrames), out));
    }
    bool seek(int64_t ms) override {
        openmpt_module_set_position_seconds(module_, static_cast<double>(ms) / 1000.0);
        return true;
    }

private:
    openmpt_module *module_;
};

} // namespace

std::unique_ptr<Decoder> openModule(int fd, std::string &error) {
    struct stat st {};
    if (fstat(fd, &st) != 0 || st.st_size <= 0 || st.st_size > kMaxModule) {
        error = "not a tracker module";
        return nullptr;
    }
    const auto size = static_cast<size_t>(st.st_size);
    std::vector<uint8_t> data(std::min<size_t>(size, openmpt_probe_file_header_get_recommended_size()));
    if (pread(fd, data.data(), data.size(), 0) != static_cast<ssize_t>(data.size()) ||
        openmpt_probe_file_header(OPENMPT_PROBE_FILE_HEADER_FLAGS_DEFAULT, data.data(), data.size(), size, silent, nullptr,
                                  openmpt_error_func_ignore, nullptr, nullptr, nullptr) == OPENMPT_PROBE_FILE_HEADER_RESULT_FAILURE) {
        error = "not a tracker module";
        return nullptr;
    }
    data.resize(size);
    for (size_t done = 0; done < size;) {
        const ssize_t n = pread(fd, data.data() + done, size - done, static_cast<off_t>(done));
        if (n <= 0) {
            error = "cannot read the file";
            return nullptr;
        }
        done += static_cast<size_t>(n);
    }
    openmpt_module *module = openmpt_module_create_from_memory2(data.data(), size, silent, nullptr, openmpt_error_func_ignore, nullptr,
                                                                nullptr, nullptr, nullptr);
    if (!module) {
        error = "damaged module";
        return nullptr;
    }
    return std::make_unique<ModuleDecoder>(module);
}

} // namespace faceplate
