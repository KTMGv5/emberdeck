// Host-side test, run with: ./dev test
#include "rewind_buffer.h"
#include <cstdio>
#include <cstdlib>
#include <random>

#define CHECK(c) do { if (!(c)) { std::printf("FAIL %s:%d %s\n", __FILE__, __LINE__, #c); return 1; } } while (0)

int main() {
    std::mt19937 rng(7);
    for (size_t size : {1u, 7u, 8u, 4099u}) {
        RewindBuffer rb(1 << 24);
        std::vector<std::vector<uint8_t>> history;
        std::vector<uint8_t> s(size, 0), out;
        for (int i = 0; i < 200; ++i) {
            for (int k = 0; k < 5; ++k) s[rng() % size] = static_cast<uint8_t>(rng());
            history.push_back(s);
            rb.push(s);
        }
        CHECK(rb.depth() == 199);
        for (int i = 198; i >= 0; --i) {
            CHECK(rb.stepBack(out));
            CHECK(out == history[static_cast<size_t>(i)]);
        }
        CHECK(!rb.stepBack(out));
        CHECK(rb.bytes() == 0);
        // Must keep recording correctly after being rewound to the start
        rb.push(s);
        CHECK(rb.stepBack(out) && out == history[0]);
    }
    {   // Budget is respected, and what remains still decodes
        RewindBuffer rb(10000);
        std::vector<uint8_t> s(4096), prev, out;
        for (int i = 0; i < 50; ++i) { prev = s; for (auto &b : s) b = static_cast<uint8_t>(rng()); rb.push(s); }
        CHECK(rb.bytes() <= 10000 && rb.depth() == 2);
        CHECK(rb.stepBack(out) && out == prev);
        // A size change (different game/core mode) drops incompatible history
        rb.push(std::vector<uint8_t>(100, 1));
        CHECK(rb.depth() == 0 && !rb.stepBack(out));
    }
    std::puts("ok: rewind_buffer");
    return 0;
}
