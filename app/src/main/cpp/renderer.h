#ifndef RENDERER_H
#define RENDERER_H

#include "libretro.h"
#include "picture.h"
#include <atomic>
#include <cstddef>
#include <cstdint>
#include <string>
#include <vector>

enum class ShaderMode : int {
    NEAREST = 0,
    LINEAR = 1,
    SCANLINES = 2,
    CRT = 3,
    LCD = 4,
    GAMEBOY = 5
};

/**
 * Shows the frames of a core. This part knows no graphics API: how the picture should look is kept
 * here, and drawing it is up to the renderer for each API. All but the atomic settings belong to
 * the thread that draws.
 */
class Renderer {
public:
    virtual ~Renderer() = default;
    Renderer(const Renderer &) = delete;
    Renderer &operator=(const Renderer &) = delete;

    /** Every call into a core has to happen inside one of these, so that it finds its own graphics state. They can be nested. */
    class CoreScope {
    public:
        explicit CoreScope(Renderer &r) : renderer_(r) { renderer_.enterCore(); }
        ~CoreScope() { renderer_.leaveCore(); }
        CoreScope(const CoreScope &) = delete;
        CoreScope &operator=(const CoreScope &) = delete;
    private:
        Renderer &renderer_;
    };

    virtual bool init() = 0;
    virtual void destroy() = 0;
    void resize(int width, int height) {
        surfaceWidth_ = std::max(1, width);
        surfaceHeight_ = std::max(1, height);
    }

    /* ---- How the picture looks ---- */

    void setPixelFormat(retro_pixel_format format) { pixelFormat_ = format; }
    void setShaderMode(ShaderMode mode) { shaderMode_ = mode; }
    /** How many times finer than on the console the core draws. */
    void setPictureScale(int scale) { pictureScale_ = std::clamp(scale, 1, 16); }
    void setAspectRatio(float aspect) {
        if (aspect > 0.1f && aspect < 10.0f) aspectRatio_ = aspect;
    }
    /** Pixels at the top and bottom of the surface the picture must stay out of. */
    void setPictureInsets(int top, int bottom) {
        insetTop_ = top;
        insetBottom_ = bottom;
    }
    void setAmbientEnabled(bool enabled) { ambientEnabled_ = enabled; }
    /** Where the picture is on the surface: x, y (from the top), width, height. */
    void getViewport(int out[4]) const {
        for (int i = 0; i < 4; ++i) out[i] = viewport_[i];
    }

    /* ---- Frames ---- */

    /** A frame the core drew on the processor. */
    virtual void uploadSoftwareFrame(const void *data, unsigned width, unsigned height, size_t pitch) = 0;
    /** The core has drawn its next frame with the graphics chip. */
    virtual void markHwFrameReady(unsigned width, unsigned height) = 0;

    virtual void render() = 0;
    /** The same on another surface of [width] x [height] with nothing around the picture to keep clear of. */
    virtual void renderAlone(int width, int height) = 0;
    /** Copies the last frame, unfiltered and with the top row first, as ARGB. */
    virtual bool captureFrame(std::vector<uint32_t> &argb, unsigned &width, unsigned &height) = 0;

    /* ---- Cores that draw with the graphics chip ---- */

    /** The API to offer to a core that asks, one of RETRO_HW_CONTEXT_*. */
    virtual retro_hw_context_type preferredContext() const = 0;
    /** Whether a core can draw the way it wants. If so, fills in what it needs, else may explain it in [error]. */
    virtual bool acceptCore(retro_hw_render_callback &wanted, std::string &error) = 0;
    virtual bool setupCoreTarget(unsigned maxWidth, unsigned maxHeight, const retro_hw_render_callback &wanted) = 0;
    virtual void destroyCoreTarget() = 0;

protected:
    Renderer() = default;
    virtual void enterCore() = 0;
    virtual void leaveCore() = 0;

    /** Where the last frame goes on a surface of that size. */
    PictureRect place(int insetTop, int insetBottom) const {
        const float aspect = aspectRatio_ > 0.1f ? aspectRatio_
                                                 : static_cast<float>(frameWidth_) / static_cast<float>(std::max(1u, frameHeight_));
        return placePicture(surfaceWidth_, surfaceHeight_, insetTop, insetBottom, aspect);
    }
    /** Touches on the picture go by this. */
    void rememberViewport(const PictureRect &r) {
        viewport_[0] = r.x;
        viewport_[1] = r.y;
        viewport_[2] = r.w;
        viewport_[3] = r.h;
    }

    std::atomic<bool> ambientEnabled_{true};
    std::atomic<int> insetTop_{0};
    std::atomic<int> insetBottom_{0};
    std::atomic<int> pictureScale_{1};
    std::atomic<int> viewport_[4]{};
    int surfaceWidth_ = 1;
    int surfaceHeight_ = 1;
    unsigned frameWidth_ = 256;
    unsigned frameHeight_ = 240;
    float aspectRatio_ = 4.0f / 3.0f;
    retro_pixel_format pixelFormat_ = RETRO_PIXEL_FORMAT_RGB565;
    ShaderMode shaderMode_ = ShaderMode::LINEAR;
    bool hasFrame_ = false;
};

#endif
