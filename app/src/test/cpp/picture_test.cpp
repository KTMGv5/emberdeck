// The parts of the renderers that need no graphics chip. Run by ./dev test.
#include "picture.h"
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <vector>

#define CHECK(what) do { if (!(what)) { std::printf("FAILED line %d: %s\n", __LINE__, #what); std::exit(1); } } while (0)

static void places() {
    // Upright: as wide as the phone, in the middle between the insets
    PictureRect r = placePicture(1080, 2340, 200, 1000, 1.5f);
    CHECK(r.x == 0 && r.w == 1080 && r.h == 720 && r.y == 200 + (1140 - 720) / 2);
    // Sideways: as high as the phone
    r = placePicture(2340, 1080, 0, 0, 4.0f / 3);
    CHECK(r.y == 0 && r.h == 1080 && r.w == 1440 && r.x == 450);
    // Insets that leave next to nothing are from before a rotation
    r = placePicture(2340, 1080, 200, 1000, 1.5f);
    CHECK(r.y == 0 && r.h == 1080);
    CHECK(placePicture(100, 100, -5, -5, 1.0f).h == 100);
    // Two 3DS screens side by side on an upright phone stay in their flat hole
    r = placePicture(1080, 2340, 423, 1573, 3.0f);
    CHECK(r.y >= 423 && r.y + r.h <= 2340 - 1573 && r.h > 330);
    for (int w = 1; w < 3000; w += 97) for (int h = 1; h < 3000; h += 89) for (int top : {0, 50, 400}) for (float aspect : {0.4f, 1.0f, 1.78f, 3.0f}) {
        r = placePicture(w, h, top, 100, aspect);
        CHECK(r.x >= 0 && r.y >= 0 && r.x + r.w <= w && r.y + r.h <= h);
    }
}

static void grids() {
    FilterGrid g = filterGrid(320, 288, 2, 900);
    CHECK(g.nativeW == 160 && g.nativeH == 144 && g.cellsW == 160 && g.cellsH == 144);
    // Too small to show every line: two, then four together
    CHECK(filterGrid(160, 144, 1, 300).cellsH == 72);
    CHECK(filterGrid(160, 144, 1, 150).cellsH == 36);
    CHECK(filterGrid(160, 144, 1, 1).cellsH == 18);
}

static void colors() {
    std::vector<uint8_t> out;
    // Rows can be longer than the picture
    const uint32_t wide[] = {0x00112233, 0xFFFFFFFF, 0xDEADBEEF, 0x00445566, 0x00000000, 0xDEADBEEF};
    frameToRgba(RETRO_PIXEL_FORMAT_XRGB8888, wide, 2, 2, 12, out);
    CHECK((out == std::vector<uint8_t>{0x11, 0x22, 0x33, 255, 255, 255, 255, 255, 0x44, 0x55, 0x66, 255, 0, 0, 0, 255}));
    for (unsigned v = 0; v < 65536; ++v) {
        const auto p = static_cast<uint16_t>(v);
        const auto near = [](int got, unsigned value, unsigned most) { return std::abs(got - static_cast<int>(std::lround(value * 255.0 / most))) <= 1; };
        frameToRgba(RETRO_PIXEL_FORMAT_RGB565, &p, 1, 1, 2, out);
        CHECK(near(out[0], v >> 11, 31) && near(out[1], (v >> 5) & 63, 63) && near(out[2], v & 31, 31) && out[3] == 255);
        frameToRgba(RETRO_PIXEL_FORMAT_0RGB1555, &p, 1, 1, 2, out);
        CHECK(near(out[0], (v >> 10) & 31, 31) && near(out[1], (v >> 5) & 31, 31) && near(out[2], v & 31, 31));
    }
    const uint8_t rgba[] = {1, 2, 3, 0, 4, 5, 6, 0};
    std::vector<uint32_t> argb;
    rgbaToArgb(rgba, 1, 2, false, argb);
    CHECK(argb[0] == 0xFF010203 && argb[1] == 0xFF040506);
    rgbaToArgb(rgba, 1, 2, true, argb);
    CHECK(argb[0] == 0xFF040506 && argb[1] == 0xFF010203);
}

int main() {
    places();
    grids();
    colors();
    std::puts("ok: picture");
}
