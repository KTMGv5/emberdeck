#ifndef MIC_BUFFER_H
#define MIC_BUFFER_H

#include <algorithm>
#include <cstddef>
#include <cstdint>
#include <mutex>
#include <vector>

/** What the microphone heard and the game hasn't yet. One thread writes in bursts, another reads once per frame. */
class MicBuffer {
public:
    static constexpr size_t kStart = 2400; // 50 ms at 48 kHz, so that neither side has to be punctual
    static constexpr size_t kMost = 9600;  // 200 ms. Beyond that the game would hear the player too late

    void push(const int16_t *samples, size_t count) {
        std::lock_guard<std::mutex> lock(mutex_);
        heard_.insert(heard_.end(), samples, samples + count);
        if (heard_.size() > kMost) heard_.erase(heard_.begin(), heard_.end() - kStart);
    }

    /** Never waits. Returns how many there were, which can be none. */
    size_t read(int16_t *out, size_t count) {
        std::lock_guard<std::mutex> lock(mutex_);
        if (!flowing_ && heard_.size() < kStart) return 0;
        const size_t n = std::min(count, heard_.size());
        flowing_ = n > 0 || count == 0;
        std::copy_n(heard_.begin(), n, out);
        heard_.erase(heard_.begin(), heard_.begin() + static_cast<std::ptrdiff_t>(n));
        return n;
    }

    void clear() {
        std::lock_guard<std::mutex> lock(mutex_);
        heard_.clear();
        flowing_ = false;
    }

private:
    std::mutex mutex_;
    std::vector<int16_t> heard_;
    bool flowing_ = false;
};

#endif
