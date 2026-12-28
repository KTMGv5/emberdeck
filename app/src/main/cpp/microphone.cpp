#include "microphone.h"
#include <android/log.h>

#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, "Emberdeck-Mic", __VA_ARGS__)

static constexpr unsigned kRate = 48000;

Microphone gMicrophone;

aaudio_data_callback_result_t Microphone::heard(AAudioStream *, void *self, void *samples, int32_t frames) {
    static_cast<Microphone *>(self)->buffer_.push(static_cast<const int16_t *>(samples), static_cast<size_t>(frames));
    return AAUDIO_CALLBACK_RESULT_CONTINUE;
}

bool Microphone::open() {
    std::lock_guard<std::mutex> lock(mutex_);
    if (stream_) return true;
    buffer_.clear();
    AAudioStreamBuilder *builder = nullptr;
    if (AAudio_createStreamBuilder(&builder) != AAUDIO_OK) return false;
    AAudioStreamBuilder_setDirection(builder, AAUDIO_DIRECTION_INPUT);
    AAudioStreamBuilder_setSharingMode(builder, AAUDIO_SHARING_MODE_SHARED);
    AAudioStreamBuilder_setFormat(builder, AAUDIO_FORMAT_PCM_I16);
    AAudioStreamBuilder_setChannelCount(builder, 1);
    AAudioStreamBuilder_setSampleRate(builder, kRate);
    AAudioStreamBuilder_setDataCallback(builder, &heard, this);
    aaudio_result_t result = AAudioStreamBuilder_openStream(builder, &stream_);
    AAudioStreamBuilder_delete(builder);
    if (result == AAUDIO_OK) result = AAudioStream_requestStart(stream_);
    if (result != AAUDIO_OK) {
        LOGI("The microphone can't be used: %s", AAudio_convertResultToText(result));
        if (stream_) AAudioStream_close(stream_);
        stream_ = nullptr;
        return false;
    }
    LOGI("Microphone on");
    return true;
}

void Microphone::close() {
    std::lock_guard<std::mutex> lock(mutex_);
    if (!stream_) return;
    AAudioStream_requestStop(stream_);
    AAudioStream_close(stream_);
    stream_ = nullptr;
    buffer_.clear();
    LOGI("Microphone off");
}

void Microphone::fill(retro_microphone_interface &out) {
    // There is only one, so its address does as the handle
    out.interface_version = RETRO_MICROPHONE_INTERFACE_VERSION;
    out.open_mic = [](const retro_microphone_params_t *) { return reinterpret_cast<retro_microphone_t *>(&gMicrophone); };
    out.close_mic = [](retro_microphone_t *) { gMicrophone.listening_ = false; };
    out.get_params = [](const retro_microphone_t *, retro_microphone_params_t *params) {
        if (params) params->rate = kRate;
        return params != nullptr;
    };
    out.set_mic_state = [](retro_microphone_t *, bool on) {
        gMicrophone.listening_ = on;
        return true;
    };
    out.get_mic_state = [](const retro_microphone_t *) { return gMicrophone.listening_.load(); };
    out.read_mic = [](retro_microphone_t *, int16_t *samples, size_t count) {
        return static_cast<int>(gMicrophone.listening_ && samples ? gMicrophone.buffer_.read(samples, count) : 0);
    };
}
