#ifndef MICROPHONE_H
#define MICROPHONE_H

#include "libretro.h"
#include "mic_buffer.h"
#include <aaudio/AAudio.h>
#include <atomic>
#include <mutex>

/** The phone's microphone. It only records between [open] and [close], whatever a core asks for. */
class Microphone {
public:
    /** False if the phone doesn't let us. Can take a moment, so not for the game's thread. */
    bool open();
    void close();
    static void fill(retro_microphone_interface &out);

private:
    static aaudio_data_callback_result_t heard(AAudioStream *stream, void *self, void *samples, int32_t frames);

    std::mutex mutex_;
    AAudioStream *stream_ = nullptr;
    MicBuffer buffer_;
    std::atomic<bool> listening_{false}; // the core wants to hear it
};

extern Microphone gMicrophone;

#endif
