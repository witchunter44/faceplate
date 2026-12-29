// SPDX-License-Identifier: GPL-3.0-or-later
#include "metadata.h"
#include "decoder.h"

#include <algorithm>
#include <cctype>
#include <libopenmpt/libopenmpt.h>
#include <sys/stat.h>
#include <taglib/audioproperties.h>
#include <taglib/fileref.h>
#include <taglib/tfilestream.h>
#include <taglib/tpropertymap.h>
#include <taglib/tvariant.h>
#include <unistd.h>

extern "C" {
#include <libavformat/avformat.h>
#include <libavutil/dict.h>
}

namespace faceplate {
namespace {

std::string upper(std::string s) {
    std::transform(s.begin(), s.end(), s.begin(), [](unsigned char c) { return std::toupper(c); });
    return s;
}

/** TagLib recognises a file by its extension first, so the stream carries the name of the original file. */
class NamedStream : public TagLib::FileStream {
public:
    NamedStream(int fd, bool readOnly, std::string name) : FileStream(rewound(fd), readOnly), name_(std::move(name)) {}
    TagLib::FileName name() const override { return name_.c_str(); }

private:
    /** A private copy at the start of the file: duplicates share their position, and TagLib reads from wherever it stands. */
    static int rewound(int fd) {
        const int copy = ::dup(fd);
        ::lseek(copy, 0, SEEK_SET);
        return copy;
    }
    std::string name_;
};

/** Some old formats do not say how long they are. Decoding is hundreds of times faster than playing, so it is measured, once, when the file is added. */
int64_t measure(Decoder &decoder) {
    std::vector<float> scrap(2 * 8192);
    int64_t frames = 0;
    for (int n; (n = decoder.read(scrap.data(), 8192)) > 0;) frames += n;
    return frames * 1000 / decoder.info().sampleRate;
}

void readModule(int fd, Metadata &m) {
    struct stat st {};
    if (fstat(fd, &st) != 0 || st.st_size > 64 * 1024 * 1024) return;
    std::vector<uint8_t> data(static_cast<size_t>(st.st_size));
    if (pread(fd, data.data(), data.size(), 0) != static_cast<ssize_t>(data.size())) return;
    openmpt_module *module = openmpt_module_create_from_memory2(data.data(), data.size(), nullptr, nullptr, openmpt_error_func_ignore, nullptr,
                                                                nullptr, nullptr, nullptr);
    if (!module) return;
    const auto take = [&](const char *key, const char *tag) {
        const char *value = openmpt_module_get_metadata(module, key);
        if (value && *value) m.tags[tag] = value;
        openmpt_free_string(value);
    };
    take("title", "TITLE");
    take("artist", "ARTIST");
    take("message", "COMMENT");
    openmpt_module_destroy(module);
}

} // namespace

bool readMetadata(int fd, const std::string &name, Metadata &m) {
    std::string error;
    // The decoder is asked first: a file it cannot open has no place in the library
    const auto decoder = openDecoder(fd, name, 0, 0, error);
    if (!decoder) return false;
    const StreamInfo &info = decoder->info();
    m.durationMs = info.durationMs;
    m.sampleRate = info.sampleRate;
    m.channels = info.channels;
    m.bits = info.bits;
    m.bitrate = info.bitrate;
    m.codec = info.codec;

    if (isModuleName(name)) {
        readModule(fd, m);
        return true;
    }
    NamedStream stream(fd, true, name);
    const TagLib::FileRef file(&stream, true, TagLib::AudioProperties::Fast);
    if (!file.isNull()) {
        m.writable = true;
        for (const auto &[key, values] : file.properties()) m.tags[upper(key.to8Bit(true))] = values.toString("; ").to8Bit(true);
        if (m.durationMs <= 0 && file.audioProperties()) m.durationMs = file.audioProperties()->lengthInMilliseconds();
    }
    if (m.durationMs <= 0) m.durationMs = measure(*decoder);
    return true;
}

std::vector<uint8_t> readCover(int fd, const std::string &name) {
    if (isModuleName(name)) return {};
    NamedStream stream(fd, true, name);
    const TagLib::FileRef file(&stream, false);
    if (file.isNull()) return {};
    const auto pictures = file.complexProperties("PICTURE");
    TagLib::ByteVector best;
    for (const auto &picture : pictures) {
        const auto data = picture.value("data").toByteVector();
        const bool front = picture.value("pictureType").toString() == "Front Cover";
        if (front || best.isEmpty()) best = data;
        if (front) break;
    }
    return {best.begin(), best.end()};
}

bool writeTags(int fd, const std::string &name, const Tags &changes, const std::vector<uint8_t> *cover, const std::string &mime) {
    NamedStream stream(fd, false, name);
    TagLib::FileRef file(&stream, false);
    if (file.isNull() || !file.file() || file.file()->readOnly()) return false;
    auto properties = file.properties();
    for (const auto &[key, value] : changes) {
        const TagLib::String tag(key, TagLib::String::UTF8);
        if (value.empty()) properties.erase(tag);
        else properties.replace(tag, TagLib::StringList(TagLib::String(value, TagLib::String::UTF8)));
    }
    file.setProperties(properties);
    if (cover) {
        TagLib::List<TagLib::VariantMap> pictures;
        if (!cover->empty()) {
            TagLib::VariantMap picture;
            picture.insert("data", TagLib::ByteVector(reinterpret_cast<const char *>(cover->data()), static_cast<unsigned>(cover->size())));
            picture.insert("pictureType", TagLib::String("Front Cover"));
            picture.insert("mimeType", TagLib::String(mime, TagLib::String::UTF8));
            picture.insert("description", TagLib::String());
            pictures.append(picture);
        }
        file.setComplexProperties("PICTURE", pictures);
    }
    return file.save();
}

} // namespace faceplate
