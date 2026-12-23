#include "../../main/cpp/decimator.h"
#include <cassert>
#include <cstdio>

// Feeds a tone in uneven pieces, as cores do, and returns how loud it comes out
static double level(double hz) {
    Decimator d;
    d.setFactor(8);
    std::vector<int16_t> in, out;
    for (int i = 0; i < 384000 / 4; ++i) {
        const auto v = int16_t(10000 * std::sin(2 * std::acos(-1.0) * hz * i / 384000));
        in.push_back(v);
        in.push_back(int16_t(-v));
    }
    for (size_t at = 0, n = 1; at < in.size() / 2; at += n, n = n * 7 % 6011 + 1) {
        const auto &part = d.process(&in[at * 2], std::min(n, in.size() / 2 - at));
        out.insert(out.end(), part.begin(), part.end());
    }
    assert(std::abs(double(out.size()) / 2 - 12000) <= 1);
    double sum = 0;
    for (size_t i = 200; i < out.size(); i += 2) {
        assert(std::abs(out[i] + out[i + 1]) <= 1); // left and right stay apart
        sum += double(out[i]) * out[i];
    }
    return std::sqrt(sum / (double(out.size()) / 2 - 100)) / (10000 / std::sqrt(2.0));
}

int main() {
    assert(std::abs(level(440) - 1) < 0.01);
    assert(std::abs(level(10000) - 1) < 0.01);
    assert(level(30000) < 0.01); // would otherwise be heard at 18 kHz
    assert(level(47000) < 0.01); // ... and this at 1 kHz
    puts("decimator ok");
}
