#ifndef REWIND_BUFFER_H
#define REWIND_BUFFER_H

#include <cstdint>
#include <cstring>
#include <deque>
#include <vector>

/**
 * History of save states. Only the newest is kept whole; older ones are stored as
 * run-length-encoded XOR deltas, since consecutive states are nearly identical.
 * The oldest history is dropped once the byte budget is exceeded.
 */
class RewindBuffer {
public:
    explicit RewindBuffer(size_t maxBytes) : maxBytes_(maxBytes) {}

    void clear() {
        current_.clear();
        deltas_.clear();
        deltaBytes_ = 0;
        stateSize_ = 0;
    }

    void push(const std::vector<uint8_t> &state) {
        if (state.empty()) return;
        if (state.size() != stateSize_) clear();
        std::vector<uint64_t> next((state.size() + 7) / 8, 0);
        std::memcpy(next.data(), state.data(), state.size());
        if (stateSize_ != 0) {
            deltas_.push_back(encode(current_, next));
            deltaBytes_ += deltas_.back().size() * sizeof(uint64_t);
            while (deltaBytes_ > maxBytes_ && !deltas_.empty()) {
                deltaBytes_ -= deltas_.front().size() * sizeof(uint64_t);
                deltas_.pop_front();
            }
        }
        current_.swap(next);
        stateSize_ = state.size();
    }

    /** Steps back one state. Returns false when there is no older history. */
    bool stepBack(std::vector<uint8_t> &out) {
        if (deltas_.empty()) return false;
        const std::vector<uint64_t> &d = deltas_.back();
        size_t pos = 0;
        for (size_t i = 0; i < d.size();) {
            pos += static_cast<size_t>(d[i] >> 32);
            const size_t len = static_cast<size_t>(d[i] & 0xFFFFFFFFu);
            ++i;
            for (size_t k = 0; k < len; ++k) current_[pos++] ^= d[i++];
        }
        deltaBytes_ -= d.size() * sizeof(uint64_t);
        deltas_.pop_back();
        out.resize(stateSize_);
        std::memcpy(out.data(), current_.data(), stateSize_);
        return true;
    }

    size_t depth() const { return deltas_.size(); }
    size_t bytes() const { return deltaBytes_; }

private:
    // Stream of [skip:32 | len:32] headers, each followed by len XOR words.
    static std::vector<uint64_t> encode(const std::vector<uint64_t> &a, const std::vector<uint64_t> &b) {
        std::vector<uint64_t> out;
        const size_t n = a.size();
        size_t i = 0;
        while (i < n) {
            const size_t skipStart = i;
            while (i < n && a[i] == b[i]) ++i;
            if (i == n) break;
            const size_t start = i;
            while (i < n && a[i] != b[i]) ++i;
            out.push_back((static_cast<uint64_t>(start - skipStart) << 32) | (i - start));
            for (size_t k = start; k < i; ++k) out.push_back(a[k] ^ b[k]);
        }
        out.shrink_to_fit();
        return out;
    }

    size_t maxBytes_;
    size_t stateSize_ = 0;
    size_t deltaBytes_ = 0;
    std::vector<uint64_t> current_;
    std::deque<std::vector<uint64_t>> deltas_;
};

#endif
