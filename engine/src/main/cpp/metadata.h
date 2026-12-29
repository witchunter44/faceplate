// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once
#include <cstdint>
#include <map>
#include <string>
#include <vector>

namespace faceplate {

/** Upper case keys as TagLib names them (TITLE, ARTIST, ...), values joined with "; ". */
using Tags = std::map<std::string, std::string>;

struct Metadata {
    Tags tags;
    int64_t durationMs = 0;
    int sampleRate = 0, channels = 0, bits = 0, bitrate = 0;
    std::string codec;
    bool writable = false;
};

bool readMetadata(int fd, const std::string &name, Metadata &out);
/** Embedded picture, empty when there is none. */
std::vector<uint8_t> readCover(int fd, const std::string &name);
/**
 * Changes only the given tags and leaves the rest of the file alone. An empty value removes a tag.
 * cover: null keeps the picture, empty removes it.
 */
bool writeTags(int fd, const std::string &name, const Tags &changes, const std::vector<uint8_t> *cover, const std::string &mime);

} // namespace faceplate
