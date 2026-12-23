#ifndef DECIMATOR_H
#define DECIMATOR_H

#include <algorithm>
#include <cmath>
#include <cstddef>
#include <cstdint>
#include <vector>

/**
 * Lowers the rate of stereo sound by a whole factor. SameBoy makes 384000 samples a second, and just
 * skipping most of them would fold the inaudible part of the sound back into the audible range.
 */
class Decimator {
public:
    void setFactor(int factor) {
        factor_ = std::max(factor, 1);
        taps_.assign(factor_ > 1 ? size_t(factor_) * 32 : 0, 0.0f);
        const double middle = (double(taps_.size()) - 1) / 2, cutoff = 0.46 / factor_, pi = std::acos(-1.0);
        double sum = 0;
        for (size_t i = 0; i < taps_.size(); ++i) { // a sinc under a Blackman window
            const double x = double(i) - middle, w = 2 * pi * double(i) / double(taps_.size() - 1);
            const double v = std::sin(2 * pi * cutoff * x) / (pi * x) * (0.42 - 0.5 * std::cos(w) + 0.08 * std::cos(2 * w));
            taps_[i] = float(v);
            sum += v;
        }
        for (float &t : taps_) t = float(t / sum);
        reset();
    }
    int factor() const { return factor_; }

    void reset() {
        left_.assign(taps_.size(), 0.0f);
        right_ = left_;
        skip_ = 0;
    }

    /** The result is valid until the next call. */
    const std::vector<int16_t> &process(const int16_t *data, size_t frames) {
        out_.clear();
        for (size_t i = 0; i < frames; ++i) {
            left_.push_back(data[i * 2]);
            right_.push_back(data[i * 2 + 1]);
        }
        const size_t n = taps_.size();
        size_t at = size_t(skip_);
        for (; at + n <= left_.size(); at += size_t(factor_)) {
            float l = 0, r = 0;
            for (size_t k = 0; k < n; ++k) {
                l += left_[at + k] * taps_[k];
                r += right_[at + k] * taps_[k];
            }
            out_.push_back(toSample(l));
            out_.push_back(toSample(r));
        }
        const size_t used = std::min(at, left_.size());
        skip_ = int(at - used);
        left_.erase(left_.begin(), left_.begin() + ptrdiff_t(used));
        right_.erase(right_.begin(), right_.begin() + ptrdiff_t(used));
        return out_;
    }

private:
    static int16_t toSample(float v) { return int16_t(std::lround(std::clamp(v, -32768.0f, 32767.0f))); }

    int factor_ = 1, skip_ = 0;
    std::vector<float> taps_, left_, right_;
    std::vector<int16_t> out_;
};

#endif
