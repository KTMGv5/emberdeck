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

/** How the player wants the picture. Any thread may change it, and it outlives the renderers. */
struct PictureSettings {
    std::atomic<ShaderMode> shaderMode{ShaderMode::LINEAR};
    /** How many times finer than on the console the core draws. */
    std::atomic<int> pictureScale{1};
    std::atomic<bool> ambient{true};
    /** Pixels at the top and bottom of the surface the picture must stay out of. */
    std::atomic<int> insetTop{0};
    std::atomic<int> insetBottom{0};
    /** Where the renderer has put the picture: x, y (from the top), width, height. */
    std::atomic<int> viewport[4]{};
};

/**
 * Shows the frames of a core. This part knows no graphics API: drawing
 * is up to the renderer for each one. It belongs to the thread that draws.
 */
class Renderer {
public:
    explicit Renderer(PictureSettings &settings) : settings_(settings) {}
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

    /* ---- What the core says about its picture ---- */

    void setPixelFormat(retro_pixel_format format) { pixelFormat_ = format; }
    void setAspectRatio(float aspect) {
        if (aspect > 0.1f && aspect < 10.0f) aspectRatio_ = aspect;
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
    /** How the core wants its graphics set up, as RETRO_ENVIRONMENT_SET_HW_RENDER_CONTEXT_NEGOTIATION_INTERFACE. */
    virtual bool negotiate(const void * /*interface*/) { return false; }
    /** For RETRO_ENVIRONMENT_GET_HW_RENDER_INTERFACE, or null if there is nothing to know. */
    virtual const void *coreInterface() const { return nullptr; }
    /** The core may now throw away the last frame it handed over, so it must not be used any more. */
    virtual void letGoOfCoreFrame() {}
    /** The graphics chip has given up, and nothing can be drawn with this renderer any more. */
    virtual bool lost() const { return false; }

protected:
    virtual void enterCore() = 0;
    virtual void leaveCore() = 0;

    /** Where the last frame goes on a surface of that size. */
    PictureRect place(int width, int height, int insetTop, int insetBottom) const {
        const float aspect = aspectRatio_ > 0.1f ? aspectRatio_
                                                 : static_cast<float>(frameWidth_) / static_cast<float>(std::max(1u, frameHeight_));
        return placePicture(width, height, insetTop, insetBottom, aspect);
    }
    /** Touches on the picture go by this. */
    void rememberViewport(const PictureRect &r) {
        settings_.viewport[0] = r.x;
        settings_.viewport[1] = r.y;
        settings_.viewport[2] = r.w;
        settings_.viewport[3] = r.h;
    }

    PictureSettings &settings_;
    int surfaceWidth_ = 1;
    int surfaceHeight_ = 1;
    unsigned frameWidth_ = 256;
    unsigned frameHeight_ = 240;
    float aspectRatio_ = 4.0f / 3.0f;
    retro_pixel_format pixelFormat_ = RETRO_PIXEL_FORMAT_RGB565;
    bool hasFrame_ = false;
};

#endif
