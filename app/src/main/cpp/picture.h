#ifndef PICTURE_H
#define PICTURE_H

#include "libretro.h"
#include <algorithm>
#include <cstddef>
#include <cstdint>
#include <vector>

// What every renderer has to work out about the game's picture, without any graphics API.

/** A place on the surface, in pixels from its top left. */
struct PictureRect {
    int x = 0;
    int y = 0;
    int w = 0;
    int h = 0;
};

/** The largest place for a picture of that shape between the insets. */
inline PictureRect placePicture(int surfaceW, int surfaceH, int insetTop, int insetBottom, float aspect) {
    int areaTop = std::max(0, insetTop);
    int areaH = surfaceH - areaTop - std::max(0, insetBottom);
    if (areaH < surfaceH / 10) { // stale insets, e.g. halfway through a rotation. Two 3DS screens side by side are just very flat
        areaTop = 0;
        areaH = surfaceH;
    }
    PictureRect r{0, 0, surfaceW, areaH};
    if (static_cast<float>(surfaceW) / static_cast<float>(std::max(1, areaH)) > aspect) {
        r.w = static_cast<int>(static_cast<float>(areaH) * aspect);
        r.x = (surfaceW - r.w) / 2;
    } else {
        r.h = static_cast<int>(static_cast<float>(surfaceW) / aspect);
        r.y = (areaH - r.h) / 2;
    }
    r.y += areaTop;
    return r;
}

struct FilterGrid {
    float nativeW, nativeH; // the picture in the console's own pixels
    float cellsW, cellsH;   // those pixels, or groups of them if they are too small to see
};

/** [scale]: how many times finer than on the console the frame is. [shownH]: its height on the surface. */
inline FilterGrid filterGrid(unsigned frameW, unsigned frameH, int scale, int shownH) {
    const float nativeW = static_cast<float>(frameW) / static_cast<float>(scale);
    const float nativeH = static_cast<float>(frameH) / static_cast<float>(scale);
    float group = 1.0f;
    while (static_cast<float>(shownH) * group < nativeH * 2.8f && group < 8.0f) group *= 2.0f;
    return {nativeW, nativeH, nativeW / group, nativeH / group};
}

/** Turns a core's frame into tightly packed bytes: red, green, blue, 255. [out] only ever grows. */
inline void frameToRgba(retro_pixel_format format, const void *data, unsigned width, unsigned height, size_t pitch,
                        std::vector<uint8_t> &out) {
    const size_t size = static_cast<size_t>(width) * height * 4;
    if (out.size() < size) out.resize(size);
    uint8_t *dst = out.data();
    const auto *src = static_cast<const uint8_t *>(data);
    const auto five = [](unsigned v) { return static_cast<uint8_t>((v << 3) | (v >> 2)); };
    const auto six = [](unsigned v) { return static_cast<uint8_t>((v << 2) | (v >> 4)); };
    const auto put = [&dst](uint8_t r, uint8_t g, uint8_t b) {
        dst[0] = r;
        dst[1] = g;
        dst[2] = b;
        dst[3] = 0xFF;
        dst += 4;
    };
    for (unsigned y = 0; y < height; ++y, src += pitch) {
        if (format == RETRO_PIXEL_FORMAT_XRGB8888) {
            const auto *row = reinterpret_cast<const uint32_t *>(src);
            for (unsigned x = 0; x < width; ++x) {
                put(static_cast<uint8_t>(row[x] >> 16), static_cast<uint8_t>(row[x] >> 8), static_cast<uint8_t>(row[x]));
            }
        } else if (format == RETRO_PIXEL_FORMAT_RGB565) {
            const auto *row = reinterpret_cast<const uint16_t *>(src);
            for (unsigned x = 0; x < width; ++x) put(five(row[x] >> 11), six((row[x] >> 5) & 0x3F), five(row[x] & 0x1F));
        } else { // 0RGB1555
            const auto *row = reinterpret_cast<const uint16_t *>(src);
            for (unsigned x = 0; x < width; ++x) put(five((row[x] >> 10) & 0x1F), five((row[x] >> 5) & 0x1F), five(row[x] & 0x1F));
        }
    }
}

/** Such bytes as ARGB with the top row first. */
inline void rgbaToArgb(const uint8_t *rgba, unsigned width, unsigned height, bool bottomRowFirst, std::vector<uint32_t> &argb) {
    argb.resize(static_cast<size_t>(width) * height);
    for (unsigned y = 0; y < height; ++y) {
        const uint8_t *src = rgba + static_cast<size_t>(bottomRowFirst ? height - 1 - y : y) * width * 4;
        for (unsigned x = 0; x < width; ++x, src += 4) {
            argb[static_cast<size_t>(y) * width + x] = 0xFF000000u | (uint32_t(src[0]) << 16) | (uint32_t(src[1]) << 8) | src[2];
        }
    }
}

#endif
