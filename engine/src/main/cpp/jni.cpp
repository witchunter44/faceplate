// SPDX-License-Identifier: GPL-3.0-or-later
#include "engine.h"
#include "loudness.h"
#include "metadata.h"
#include "usb_audio.h"

#include <jni.h>

using namespace faceplate;

namespace {

/** Java strings travel as UTF-8 bytes: JNI's own "UTF" is a different encoding and mangles emoji and rare scripts. */
std::string text(JNIEnv *env, jbyteArray bytes) {
    if (!bytes) return {};
    std::string s(static_cast<size_t>(env->GetArrayLength(bytes)), '\0');
    env->GetByteArrayRegion(bytes, 0, static_cast<jsize>(s.size()), reinterpret_cast<jbyte *>(s.data()));
    return s;
}

jbyteArray bytes(JNIEnv *env, const void *data, size_t size) {
    jbyteArray array = env->NewByteArray(static_cast<jsize>(size));
    if (array) env->SetByteArrayRegion(array, 0, static_cast<jsize>(size), static_cast<const jbyte *>(data));
    return array;
}

Engine *engine(jlong handle) { return reinterpret_cast<Engine *>(handle); }
UsbDac *dac(jlong handle) { return reinterpret_cast<UsbDac *>(handle); }
LoudnessMeter *meter(jlong handle) { return reinterpret_cast<LoudnessMeter *>(handle); }
thread_local std::string problem; // why the last call about a USB device failed

} // namespace

#define JNI(type, name) extern "C" JNIEXPORT type JNICALL Java_app_faceplate_engine_Native_##name

JNI(jlong, create)(JNIEnv *, jobject, jint rate, jboolean raw) { return reinterpret_cast<jlong>(new Engine(rate, raw)); }
JNI(void, destroy)(JNIEnv *, jobject, jlong handle) { delete engine(handle); }

/** Returns a decoder handle, or 0. info: sampleRate, channels, bits, bitrate, durationMs, raw. */
JNI(jlong, open)(JNIEnv *env, jobject, jint fd, jbyteArray name, jlong startMs, jlong endMs, jboolean keepDsd, jlongArray info) {
    std::string error;
    auto decoder = openDecoder(fd, text(env, name), startMs, endMs, error, keepDsd);
    if (!decoder) return 0;
    const StreamInfo &i = decoder->info();
    const jlong values[6] = {i.sampleRate, i.channels, i.bits, i.bitrate, i.durationMs, i.raw};
    env->SetLongArrayRegion(info, 0, 6, values);
    return reinterpret_cast<jlong>(decoder.release());
}
JNI(void, close)(JNIEnv *, jobject, jlong decoder) { delete reinterpret_cast<Decoder *>(decoder); }

// play and setNext take the decoder over
JNI(void, play)(JNIEnv *, jobject, jlong handle, jlong decoder, jlong serial, jfloat gain, jlong startMs) {
    engine(handle)->play(std::unique_ptr<Decoder>(reinterpret_cast<Decoder *>(decoder)), serial, gain, startMs);
}
JNI(void, setNext)(JNIEnv *, jobject, jlong handle, jlong after, jlong decoder, jlong serial, jfloat gain, jint fadeMs) {
    engine(handle)->setNext(after, std::unique_ptr<Decoder>(reinterpret_cast<Decoder *>(decoder)), serial, gain, fadeMs);
}
JNI(void, seek)(JNIEnv *, jobject, jlong handle, jlong ms) { engine(handle)->seek(ms); }
JNI(void, stop)(JNIEnv *, jobject, jlong handle) { engine(handle)->stop(); }
JNI(jlong, decodingSerial)(JNIEnv *, jobject, jlong handle) { return engine(handle)->decodingSerial(); }

JNI(jint, render)(JNIEnv *env, jobject, jlong handle, jobject buffer, jint frames) {
    auto *out = static_cast<float *>(env->GetDirectBufferAddress(buffer));
    if (!out || env->GetDirectBufferCapacity(buffer) < static_cast<jlong>(frames) * 8) return 0;
    return engine(handle)->render(out, frames);
}
JNI(jboolean, nextMark)(JNIEnv *env, jobject, jlong handle, jlongArray out) {
    Mark mark{};
    if (!engine(handle)->nextMark(mark)) return JNI_FALSE;
    const jlong values[3] = {mark.outFrame, mark.serial, mark.positionMs};
    env->SetLongArrayRegion(out, 0, 3, values);
    return JNI_TRUE;
}

/** mode: 0 off, 1 classic, 2 without phase shift. curve: free curve for mode 2, or null to follow the ten sliders. */
JNI(void, setEqualizer)(JNIEnv *env, jobject, jlong handle, jint mode, jfloatArray gains, jfloat preamp, jfloatArray curve) {
    float db[kBands] = {};
    if (env->GetArrayLength(gains) == kBands) env->GetFloatArrayRegion(gains, 0, kBands, db);
    if (mode == 2) {
        std::vector<float> points;
        if (curve) {
            points.resize(static_cast<size_t>(env->GetArrayLength(curve)));
            env->GetFloatArrayRegion(curve, 0, static_cast<jsize>(points.size()), points.data());
        } else {
            points = LinearEqualizer::curveOf(db);
        }
        engine(handle)->linear().set(points, preamp);
    }
    engine(handle)->setLinear(mode == 2);
    engine(handle)->equalizer().set(mode == 1, db, preamp);
}
/** The curve through ten sliders, evenly by octaves from 20 Hz to 20 kHz. */
JNI(jfloatArray, curveOf)(JNIEnv *env, jobject, jfloatArray gains) {
    float db[kBands] = {};
    if (env->GetArrayLength(gains) == kBands) env->GetFloatArrayRegion(gains, 0, kBands, db);
    const auto curve = LinearEqualizer::curveOf(db);
    jfloatArray out = env->NewFloatArray(static_cast<jsize>(curve.size()));
    if (out) env->SetFloatArrayRegion(out, 0, static_cast<jsize>(curve.size()), curve.data());
    return out;
}
JNI(void, setDirect)(JNIEnv *, jobject, jlong handle, jboolean on) { engine(handle)->setDirect(on); }
JNI(void, setGain)(JNIEnv *, jobject, jlong handle, jlong serial, jfloat gain) { engine(handle)->setGain(serial, gain); }
JNI(void, setVolume)(JNIEnv *, jobject, jlong handle, jfloat volume, jfloat balance) { engine(handle)->setVolume(volume, balance); }

JNI(void, spectrum)(JNIEnv *env, jobject, jlong handle, jlong outFrame, jfloatArray out, jboolean scope) {
    std::vector<float> values(static_cast<size_t>(env->GetArrayLength(out)));
    const auto count = static_cast<int>(values.size());
    if (scope) engine(handle)->scope(outFrame, values.data(), count);
    else engine(handle)->spectrum(outFrame, values.data(), count);
    env->SetFloatArrayRegion(out, 0, count, values.data());
}

// loudness: takes the decoder over
JNI(jlong, meterOpen)(JNIEnv *, jobject, jlong decoder) { return reinterpret_cast<jlong>(new LoudnessMeter(std::unique_ptr<Decoder>(reinterpret_cast<Decoder *>(decoder)))); }
JNI(jboolean, meterStep)(JNIEnv *, jobject, jlong handle) { return meter(handle)->step(); }
/** out: loudness in LUFS, highest sample. */
JNI(jboolean, meterResult)(JNIEnv *env, jobject, jlong handle, jfloatArray out) {
    Loudness l;
    if (!meter(handle)->result(l)) return JNI_FALSE;
    const jfloat values[2] = {static_cast<float>(l.lufs), static_cast<float>(l.peak)};
    env->SetFloatArrayRegion(out, 0, 2, values);
    return JNI_TRUE;
}
JNI(void, meterClose)(JNIEnv *, jobject, jlong handle) { delete meter(handle); }

JNI(jlong, usbOpen)(JNIEnv *, jobject, jint fd) { return reinterpret_cast<jlong>(UsbDac::open(fd, problem).release()); }
JNI(void, usbClose)(JNIEnv *, jobject, jlong handle) { delete dac(handle); }
JNI(jbyteArray, usbProblem)(JNIEnv *env, jobject) { return bytes(env, problem.data(), problem.size()); }
JNI(jbyteArray, usbDescribe)(JNIEnv *env, jobject, jlong handle) {
    const std::string s = dac(handle)->describe();
    return bytes(env, s.data(), s.size());
}
JNI(jboolean, usbSupports)(JNIEnv *, jobject, jlong handle, jint rate, jint kind) { return dac(handle)->supports(rate, static_cast<UsbKind>(kind)); }
JNI(jint, usbBits)(JNIEnv *, jobject, jlong handle) { return dac(handle)->bits(); }
JNI(jboolean, usbHasVolume)(JNIEnv *, jobject, jlong handle) { return dac(handle)->hasVolume(); }
JNI(void, usbSetVolume)(JNIEnv *, jobject, jlong handle, jfloat volume) { dac(handle)->setVolume(volume); }
JNI(jboolean, usbStart)(JNIEnv *, jobject, jlong handle, jint rate, jint kind) { return dac(handle)->start(rate, static_cast<UsbKind>(kind), problem); }
JNI(jint, usbWrite)(JNIEnv *env, jobject, jlong handle, jobject buffer, jint from, jint frames, jint waitMs) {
    const auto *samples = static_cast<const float *>(env->GetDirectBufferAddress(buffer));
    if (!samples || env->GetDirectBufferCapacity(buffer) < static_cast<jlong>(from + frames) * 8) return -1;
    return dac(handle)->write(samples + 2 * from, frames, waitMs);
}
JNI(void, usbSetPaused)(JNIEnv *, jobject, jlong handle, jboolean paused) { dac(handle)->setPaused(paused); }
JNI(void, usbFlush)(JNIEnv *, jobject, jlong handle) { dac(handle)->flush(); }
JNI(jlong, usbHeard)(JNIEnv *, jobject, jlong handle) { return dac(handle)->heard(); }

/** Key, value, key, value... in UTF-8, or null when the file cannot be played. numbers: durationMs, sampleRate, channels, bits, bitrate, writable. */
JNI(jobjectArray, readMetadata)(JNIEnv *env, jobject, jint fd, jbyteArray name, jlongArray numbers) {
    Metadata m;
    if (!readMetadata(fd, text(env, name), m)) return nullptr;
    const jlong values[6] = {m.durationMs, m.sampleRate, m.channels, m.bits, m.bitrate, m.writable};
    env->SetLongArrayRegion(numbers, 0, 6, values);
    m.tags["CODEC"] = m.codec;
    jobjectArray result = env->NewObjectArray(static_cast<jsize>(2 * m.tags.size()), env->FindClass("[B"), nullptr);
    jsize at = 0;
    for (const auto &[key, value] : m.tags)
        for (const std::string *s : {&key, &value}) {
            jbyteArray item = bytes(env, s->data(), s->size());
            env->SetObjectArrayElement(result, at++, item);
            env->DeleteLocalRef(item);
        }
    return result;
}
JNI(jbyteArray, readCover)(JNIEnv *env, jobject, jint fd, jbyteArray name) {
    const auto cover = readCover(fd, text(env, name));
    return cover.empty() ? nullptr : bytes(env, cover.data(), cover.size());
}
JNI(jboolean, writeTags)(JNIEnv *env, jobject, jint fd, jbyteArray name, jobjectArray pairs, jbyteArray cover, jbyteArray mime) {
    Tags changes;
    for (jsize i = 0; i + 1 < env->GetArrayLength(pairs); i += 2) {
        auto key = static_cast<jbyteArray>(env->GetObjectArrayElement(pairs, i));
        auto value = static_cast<jbyteArray>(env->GetObjectArrayElement(pairs, i + 1));
        changes[text(env, key)] = text(env, value);
        env->DeleteLocalRef(key);
        env->DeleteLocalRef(value);
    }
    const std::string raw = text(env, cover);
    const std::vector<uint8_t> picture(raw.begin(), raw.end());
    return writeTags(fd, text(env, name), changes, cover ? &picture : nullptr, text(env, mime));
}
