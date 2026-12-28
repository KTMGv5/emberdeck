#include "../../main/cpp/mic_buffer.h"
#include <cassert>
#include <cstdio>

int main() {
    MicBuffer b;
    int16_t in[480], out[2048];
    int16_t next = 0, want = 0;
    auto hear = [&] { for (auto &s : in) s = next++; b.push(in, 480); };

    // Waits until there is enough for a steady flow
    for (int i = 0; i < 4; ++i) hear();
    assert(b.read(out, 800) == 0);
    hear();
    assert(b.read(out, 800) == 800);

    // Then 10 ms at a time come in and a frame's worth goes out, with nothing lost or doubled
    want = 800;
    size_t missing = 0;
    for (int frame = 0; frame < 600; ++frame) {
        for (int i = 0; i < (frame % 3 ? 2 : 1); ++i) hear();
        const size_t n = b.read(out, 800);
        missing += 800 - n;
        for (size_t i = 0; i < n; ++i) assert(out[i] == want++);
    }
    assert(missing == 0);

    // Asking for more than there is gives what there is
    const size_t rest = b.read(out, 2048);
    assert(rest > 0 && rest < 2048);
    assert(b.read(out, 800) == 0);

    // Nobody reads for a while: only the latest is kept
    for (int i = 0; i < 100; ++i) hear();
    const size_t n = b.read(out, 2048);
    assert(n == 2048);
    assert(static_cast<int16_t>(next - out[0]) <= static_cast<int>(MicBuffer::kMost));

    b.clear();
    assert(b.read(out, 800) == 0);
    puts("ok: mic_buffer");
}
