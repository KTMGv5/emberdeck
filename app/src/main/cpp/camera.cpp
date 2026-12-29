#include "camera.h"

#include <chrono>

Camera gCamera;

static int64_t nowMs() {
    using namespace std::chrono;
    return duration_cast<milliseconds>(steady_clock::now().time_since_epoch()).count();
}

void Camera::capture(int num, uint32_t *frame, int width, int height) {
    Camera &self = gCamera;
    std::lock_guard<std::mutex> lock(self.mutex_);
    const int64_t now = nowMs();
    // Not a picture from the last time the camera was on
    if (num != self.asked_ || now - self.askedAt_ > kLingerMs) self.shown_ = -1;
    self.asked_ = num;
    self.askedAt_ = now;
    if (self.shown_ == num && width == kWidth && height == kHeight) std::copy(self.frame_.begin(), self.frame_.end(), frame);
    else std::fill_n(frame, width * height / 2, 0x80008000u);
}

int Camera::wanted() {
    std::lock_guard<std::mutex> lock(mutex_);
    return asked_ >= 0 && nowMs() - askedAt_ <= kLingerMs ? asked_ : -1;
}

void Camera::show(int num, const CameraPicture &picture, int turn) {
    next_.resize(kWidth * kHeight / 2); // only this thread uses it
    fillCameraFrame(picture, turn, next_.data(), kWidth, kHeight);
    std::lock_guard<std::mutex> lock(mutex_);
    if (num != asked_) return;
    frame_.swap(next_);
    shown_ = num;
}
