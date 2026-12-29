#include "audio_engine.h"
#include <android/log.h>
#include <algorithm>
#include <cmath>
#include <cstring>

#define LOG_TAG "Emberdeck-Audio"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

AudioEngine::AudioEngine() : ring_(kRingCapacitySamples, 0) {}

AudioEngine::~AudioEngine() {
    stop();
}

aaudio_data_callback_result_t AudioEngine::dataCallback(
    AAudioStream * /*stream*/, void *userData, void *audioData, int32_t numFrames) {
    auto *self = static_cast<AudioEngine *>(userData);
    auto *out = static_cast<int16_t *>(audioData);
    const size_t samplesNeeded = static_cast<size_t>(numFrames) * 2;

    if (self->muted_.load(std::memory_order_relaxed)) {
        std::memset(out, 0, samplesNeeded * sizeof(int16_t));
        self->lastOutL_ = 0;
        self->lastOutR_ = 0;
        // What isn't heard is gone, or it would all come late when the sound is back
        self->readPos_.store(self->writePos_.load(std::memory_order_acquire), std::memory_order_release);
        return AAUDIO_CALLBACK_RESULT_CONTINUE;
    }

    size_t r = self->readPos_.load(std::memory_order_relaxed);
    const size_t w = self->writePos_.load(std::memory_order_acquire);
    const size_t avail = (w >= r) ? (w - r) : (kRingCapacitySamples - r + w);
    const size_t toCopy = std::min(avail, samplesNeeded);

    for (size_t i = 0; i < toCopy; ++i) {
        out[i] = self->ring_[r];
        r = (r + 1) % kRingCapacitySamples;
    }

    if (toCopy >= 2) {
        self->lastOutL_ = out[toCopy - 2];
        self->lastOutR_ = out[toCopy - 1];
    }

    // Smoothly decay on underrun instead of hard-zeroing to eliminate popping/crackling
    if (toCopy < samplesNeeded) {
        int32_t l = self->lastOutL_;
        int32_t rr = self->lastOutR_;
        for (size_t i = toCopy; i + 1 < samplesNeeded; i += 2) {
            l = (l * 15) / 16;
            rr = (rr * 15) / 16;
            out[i] = static_cast<int16_t>(l);
            out[i + 1] = static_cast<int16_t>(rr);
        }
        if ((samplesNeeded - toCopy) % 2 == 1) {
            out[samplesNeeded - 1] = 0;
        }
        self->lastOutL_ = static_cast<int16_t>(l);
        self->lastOutR_ = static_cast<int16_t>(rr);
    }

    self->readPos_.store(r, std::memory_order_release);
    return AAUDIO_CALLBACK_RESULT_CONTINUE;
}

void AudioEngine::errorCallback(AAudioStream * /*stream*/, void *userData, aaudio_result_t error) {
    // The stream can't be closed from here, so the thread that runs the game does it
    LOGI("The audio device is gone: %d", error);
    static_cast<AudioEngine *>(userData)->lost_.store(true);
}

bool AudioEngine::reopen() {
    const auto now = std::chrono::steady_clock::now();
    if (now - lastTry_ < std::chrono::milliseconds(500)) return false;
    lastTry_ = now;
    const double rate = inputSampleRate_;
    stop();
    return start(rate);
}

bool AudioEngine::start(double inputSampleRate) {
    const double sanitizedIn = (inputSampleRate > 8000.0 && inputSampleRate <= 768000.0)
        ? inputSampleRate : 48000.0;

    if (stream_ && std::abs(inputSampleRate_ - sanitizedIn) < 0.5) {
        return true;
    }
    stop();

    playing_ = true;
    lost_.store(false);
    inputSampleRate_ = sanitizedIn;
    readPos_.store(0);
    writePos_.store(0);
    resamplePhase_ = 0.0;
    prevL_ = 0;
    prevR_ = 0;
    hasPrevSample_ = false;
    lastOutL_ = 0;
    lastOutR_ = 0;

    AAudioStreamBuilder *builder = nullptr;
    if (AAudio_createStreamBuilder(&builder) != AAUDIO_OK || !builder) {
        LOGE("Failed to create AAudioStreamBuilder");
        return false;
    }

    // Request native device rate so Android uses the optimal hardware fast path
    AAudioStreamBuilder_setDirection(builder, AAUDIO_DIRECTION_OUTPUT);
    AAudioStreamBuilder_setPerformanceMode(builder, AAUDIO_PERFORMANCE_MODE_LOW_LATENCY);
    AAudioStreamBuilder_setSharingMode(builder, AAUDIO_SHARING_MODE_SHARED);
    AAudioStreamBuilder_setFormat(builder, AAUDIO_FORMAT_PCM_I16);
    AAudioStreamBuilder_setChannelCount(builder, 2);
    AAudioStreamBuilder_setSampleRate(builder, AAUDIO_UNSPECIFIED);
    AAudioStreamBuilder_setDataCallback(builder, dataCallback, this);
    AAudioStreamBuilder_setErrorCallback(builder, errorCallback, this);

    aaudio_result_t res = AAudioStreamBuilder_openStream(builder, &stream_);
    AAudioStreamBuilder_delete(builder);

    if (res != AAUDIO_OK || !stream_) {
        LOGE("AAudio openStream failed: %d", res);
        stream_ = nullptr;
        return false;
    }

    outputSampleRate_ = AAudioStream_getSampleRate(stream_);
    if (outputSampleRate_ <= 0) outputSampleRate_ = 48000;
    decimator_.setFactor(static_cast<int>(inputSampleRate_ / outputSampleRate_ + 0.01));

    const int32_t burst = AAudioStream_getFramesPerBurst(stream_);
    const int32_t capacity = AAudioStream_getBufferCapacityInFrames(stream_);
    if (burst > 0 && capacity > 0) {
        const int32_t targetFrames = std::min(capacity, burst * 3);
        AAudioStream_setBufferSizeInFrames(stream_, targetFrames);
    }

    res = AAudioStream_requestStart(stream_);
    if (res != AAUDIO_OK) {
        LOGE("AAudio requestStart failed: %d", res);
        stop();
        playing_ = true; // still wanted
        return false;
    }

    LOGI("AAudio started: input=%.1f Hz -> output=%d Hz (burst=%d)",
         inputSampleRate_, outputSampleRate_, burst);
    return true;
}

void AudioEngine::stop() {
    playing_ = false;
    if (stream_) {
        AAudioStream_requestStop(stream_);
        AAudioStream_close(stream_);
        stream_ = nullptr;
    }
}

void AudioEngine::flush() {
    decimator_.reset();
    readPos_.store(0, std::memory_order_relaxed);
    writePos_.store(0, std::memory_order_release);
    resamplePhase_ = 0.0;
    prevL_ = 0;
    prevR_ = 0;
    hasPrevSample_ = false;
    lastOutL_ = 0;
    lastOutR_ = 0;
    LOGI("Audio buffer and resampler flushed");
}

void AudioEngine::pushSamples(const int16_t *data, size_t frames) {
    if (!data || frames == 0) return;
    if (playing_ && (!stream_ || lost_.load())) reopen();
    if (!stream_) return;
    if (decimator_.factor() > 1) {
        const auto &fewer = decimator_.process(data, frames);
        if (fewer.empty()) return;
        data = fewer.data();
        frames = fewer.size() / 2;
    }

    size_t w = writePos_.load(std::memory_order_relaxed);
    const size_t r = readPos_.load(std::memory_order_acquire);
    const size_t avail = (w >= r) ? (w - r) : (kRingCapacitySamples - r + w);

    // Gentle dynamic rate control (±0.5% max) centered around ~60 ms target buffer
    const double targetSamples = static_cast<double>(outputSampleRate_) * 0.060 * 2.0;
    const double fillError = (static_cast<double>(avail) - targetSamples) / targetSamples;
    const double drc = std::clamp(1.0 + fillError * 0.005, 0.995, 1.005);

    const double baseRatio = inputSampleRate_ / decimator_.factor() / static_cast<double>(outputSampleRate_);
    const double step = baseRatio * drc * speed_.load(std::memory_order_relaxed);

    auto writeStereo = [&](int16_t l, int16_t rr) -> bool {
        const size_t next1 = (w + 1) % kRingCapacitySamples;
        const size_t next2 = (w + 2) % kRingCapacitySamples;
        if (next1 == r || next2 == r) return false;
        ring_[w] = l;
        ring_[next1] = rr;
        w = next2;
        return true;
    };

    if (!hasPrevSample_) {
        prevL_ = data[0];
        prevR_ = data[1];
        hasPrevSample_ = true;
    }

    // Clamp phase so overflow/jitter can never corrupt interpolation fractions
    double pos = std::clamp(resamplePhase_, -1.0, std::max(1.0, step));
    bool overflowed = false;

    while (pos < static_cast<double>(frames)) {
        int16_t l0, r0, l1, r1;
        double frac;
        if (pos < 0.0) {
            l0 = prevL_;
            r0 = prevR_;
            l1 = data[0];
            r1 = data[1];
            frac = std::clamp(pos + 1.0, 0.0, 1.0);
        } else {
            const size_t idx = static_cast<size_t>(pos);
            l0 = data[idx * 2];
            r0 = data[idx * 2 + 1];
            if (idx + 1 < frames) {
                l1 = data[(idx + 1) * 2];
                r1 = data[(idx + 1) * 2 + 1];
            } else {
                l1 = l0;
                r1 = r0;
            }
            frac = std::clamp(pos - static_cast<double>(idx), 0.0, 1.0);
        }

        const int32_t outL = static_cast<int32_t>(std::lround(l0 + (l1 - l0) * frac));
        const int32_t outR = static_cast<int32_t>(std::lround(r0 + (r1 - r0) * frac));
        if (!writeStereo(
                static_cast<int16_t>(std::clamp(outL, -32768, 32767)),
                static_cast<int16_t>(std::clamp(outR, -32768, 32767)))) {
            overflowed = true;
            break;
        }
        pos += step;
    }

    if (overflowed) {
        // Never leave a large negative resamplePhase_ after dropping samples on overflow
        resamplePhase_ = 0.0;
    } else {
        resamplePhase_ = std::clamp(pos - static_cast<double>(frames), -1.0, std::max(1.0, step));
    }
    prevL_ = data[(frames - 1) * 2];
    prevR_ = data[(frames - 1) * 2 + 1];

    writePos_.store(w, std::memory_order_release);
}
