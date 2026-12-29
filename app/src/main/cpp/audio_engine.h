#ifndef AUDIO_ENGINE_H
#define AUDIO_ENGINE_H

#include "decimator.h"
#include <aaudio/AAudio.h>
#include <atomic>
#include <chrono>
#include <cstdint>
#include <cstddef>
#include <vector>

class AudioEngine {
public:
    AudioEngine();
    ~AudioEngine();

    bool start(double inputSampleRate);
    void stop();
    void flush();
    void pushSamples(const int16_t *data, size_t frames);
    void setMuted(bool muted) { muted_.store(muted); }
    /** How fast the game runs. Sound gets higher or lower with it, as on a tape. */
    void setSpeed(double speed) { speed_.store(speed); }

private:
    static aaudio_data_callback_result_t dataCallback(
        AAudioStream *stream, void *userData, void *audioData, int32_t numFrames);
    static void errorCallback(AAudioStream *stream, void *userData, aaudio_result_t error);
    bool reopen();

    AAudioStream *stream_ = nullptr;
    double inputSampleRate_ = 48000.0;
    int outputSampleRate_ = 48000;
    std::atomic<bool> muted_{false};
    std::atomic<double> speed_{1.0};
    std::atomic<bool> lost_{false}; // headphones came or went, and the stream with them
    bool playing_ = false;          // between start() and stop(), whether there is a stream or not
    std::chrono::steady_clock::time_point lastTry_{};

    Decimator decimator_; // producer thread only

    // Continuous linear resampler state (producer thread only)
    double resamplePhase_ = 0.0;
    int16_t prevL_ = 0;
    int16_t prevR_ = 0;
    bool hasPrevSample_ = false;

    // Last rendered sample for smooth underrun decay (consumer thread only)
    int16_t lastOutL_ = 0;
    int16_t lastOutR_ = 0;

    // Lock-free SPSC ring buffer of stereo int16 samples (~340 ms at 48 kHz)
    static constexpr size_t kRingCapacitySamples = 32768 * 2;
    std::vector<int16_t> ring_;
    std::atomic<size_t> readPos_{0};
    std::atomic<size_t> writePos_{0};
};

#endif
