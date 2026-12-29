#ifndef CAMERA_H
#define CAMERA_H

#include "camera_frame.h"

#include <mutex>
#include <vector>

/** What the phone's cameras see, for the DSi's two cameras. Whether one is on is up to the app, see [wanted]. */
class Camera {
public:
    static constexpr int kWidth = 640, kHeight = 480;

    /** For the core: the newest picture from its outer (0) or inner (1) camera, or black. */
    static void capture(int num, uint32_t *frame, int width, int height);

    /** The camera that the game has been taking pictures with just now, or -1. */
    int wanted();
    void show(int num, const CameraPicture &picture, int turn);

private:
    static constexpr int64_t kLingerMs = 1000; // games take about 15 pictures a second

    std::mutex mutex_;
    std::vector<uint32_t> frame_, next_;
    int shown_ = -1;
    int asked_ = -1;
    int64_t askedAt_ = 0;
};

/** The question our DS core asks to get [Camera::capture]. libretro's own camera interface knows only one camera. */
constexpr unsigned kGetDsiCamera = 0x20000 | 0x4443; // 0x20000 marks private ones

extern Camera gCamera;

#endif
