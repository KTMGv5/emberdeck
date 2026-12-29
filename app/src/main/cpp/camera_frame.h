#ifndef CAMERA_FRAME_H
#define CAMERA_FRAME_H

#include <algorithm>
#include <cstdint>

/** A picture as Android's cameras give it. The colors have half the size. */
struct CameraPicture {
    const uint8_t *y, *u, *v;
    int width, height;
    int yRow, colorRow, colorStep;
};

/**
 * Turns a picture clockwise by [turn] degrees and fills the frame with the middle of it.
 * The frame has two pixels per number, YUYV from the lowest byte up.
 */
inline void fillCameraFrame(const CameraPicture &in, int turn, uint32_t *out, int width, int height) {
    const bool onSide = turn % 180 != 0;
    const int upWidth = onSide ? in.height : in.width;
    const int upHeight = onSide ? in.width : in.height;
    const int cutWidth = std::min(upWidth, upHeight * width / height);
    const int cutHeight = std::min(upHeight, cutWidth * height / width);
    const int left = (upWidth - cutWidth) / 2, top = (upHeight - cutHeight) / 2;

    for (int row = 0; row < height; row++) {
        const int upY = top + row * cutHeight / height;
        auto place = [&](int column, int &x, int &y) {
            const int upX = left + column * cutWidth / width;
            switch (turn) {
                case 90: x = upY; y = in.height - 1 - upX; break;
                case 180: x = in.width - 1 - upX; y = in.height - 1 - upY; break;
                case 270: x = in.width - 1 - upY; y = upX; break;
                default: x = upX; y = upY;
            }
        };
        for (int column = 0; column + 1 < width; column += 2) {
            int x, y, x2, y2;
            place(column, x, y);
            place(column + 1, x2, y2);
            const int color = y / 2 * in.colorRow + x / 2 * in.colorStep;
            *out++ = static_cast<uint32_t>(in.y[y * in.yRow + x]) | static_cast<uint32_t>(in.u[color]) << 8 |
                     static_cast<uint32_t>(in.y[y2 * in.yRow + x2]) << 16 | static_cast<uint32_t>(in.v[color]) << 24;
        }
    }
}

#endif
