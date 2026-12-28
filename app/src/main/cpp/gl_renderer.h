#ifndef GL_RENDERER_H
#define GL_RENDERER_H

#include <GLES3/gl3.h>
#include <EGL/egl.h>
#include <atomic>
#include <cstdint>
#include <cstddef>
#include <vector>
#include "libretro.h"

enum class ShaderMode : int {
    NEAREST = 0,
    LINEAR = 1,
    SCANLINES = 2,
    CRT = 3,
    LCD = 4,
    GAMEBOY = 5
};

class GLRenderer {
public:
    // Makes the core's GL context current for one scope; every call into the core needs one.
    // Cores such as Dolphin remember the GL state they set and skip setting it again, so drawing
    // to the screen in the same context makes them drop parts of the picture (or crash).
    class CoreScope {
    public:
        explicit CoreScope(const GLRenderer &r);
        ~CoreScope();
        CoreScope(const CoreScope &) = delete;
        CoreScope &operator=(const CoreScope &) = delete;
    private:
        EGLDisplay display_ = EGL_NO_DISPLAY; // set only if we switched
        EGLContext previous_ = EGL_NO_CONTEXT;
        EGLSurface draw_ = EGL_NO_SURFACE;
        EGLSurface read_ = EGL_NO_SURFACE;
    };

    GLRenderer();
    ~GLRenderer();

    bool init();
    void destroy();
    void resize(int width, int height);

    void setPixelFormat(retro_pixel_format format);
    void setShaderMode(ShaderMode mode);
    /** How many times finer than on the console the core draws. */
    void setPictureScale(int scale);
    void setAspectRatio(float aspect);
    // Pixels at the top/bottom of the surface the picture must stay out of (portrait controls)
    void setPictureInsets(int top, int bottom) { insetTop_ = top; insetBottom_ = bottom; }
    // Where the picture is on the surface: x, y (from the top), width, height
    void getViewport(int out[4]) const { for (int i = 0; i < 4; ++i) out[i] = viewport_[i]; }

    void setAmbientEnabled(bool enabled) { ambientEnabled_ = enabled; }

    // Copies the last game frame (unfiltered, top row first) as ARGB. GL thread only.
    bool captureFrame(std::vector<uint32_t> &argb, unsigned &width, unsigned &height);

    // Software framebuffer upload path
    void uploadSoftwareFrame(const void *data, unsigned width, unsigned height, size_t pitch);

    // Hardware 3D FBO path (Wii, 3DS, NDS OpenGL ES cores)
    bool setupHwFramebuffer(unsigned width, unsigned height, bool depth, bool stencil, bool bottomLeftOrigin);
    void destroyHwFramebuffer();
    uintptr_t getCurrentFramebuffer() const { return static_cast<uintptr_t>(hwFbo_); }
    void markHwFrameReady(unsigned width, unsigned height);

    // Render current frame to screen (FBO 0)
    void render();
    // The same on another surface of [width] x [height] with nothing around the picture to keep clear of
    void renderAlone(int width, int height);

    bool isHwMode() const { return hwEnabled_; }
    void setHwEnabled(bool enabled) { hwEnabled_ = enabled; }
    unsigned getFrameWidth() const { return frameWidth_; }
    unsigned getFrameHeight() const { return frameHeight_; }

private:
    void createCoreContext();
    void draw(int insetTop, int insetBottom, bool onPhone);

    // Shares textures and buffers with the view's context, which everything here draws in
    EGLDisplay display_ = EGL_NO_DISPLAY;
    EGLContext coreContext_ = EGL_NO_CONTEXT;

    GLuint compileShader(GLenum type, const char *src);
    GLuint createProgram(const char *vertSrc, const char *fragSrc);
    void ensureSoftwareTexture(unsigned width, unsigned height);
    void applyFilterParams(GLuint tex);
    void renderAmbient(GLuint frameTex, int flipY, float uvScaleX, float uvScaleY);

    GLuint ambientSampleProgram_ = 0;
    GLuint ambientDrawProgram_ = 0;
    GLuint ambientTex_ = 0;
    GLuint ambientFbo_ = 0;
    std::atomic<bool> ambientEnabled_{true};
    std::atomic<int> insetTop_{0};
    std::atomic<int> insetBottom_{0};
    std::atomic<int> viewport_[4]{};

    GLuint program_ = 0;
    GLuint vao_ = 0;
    GLuint vbo_ = 0;

    GLint uTextureLoc_ = -1;
    GLint uTexSizeLoc_ = -1;
    GLint uNativeLoc_ = -1;
    GLint uCellsLoc_ = -1;
    GLint uShaderModeLoc_ = -1;
    GLint uFlipYLoc_ = -1;
    GLint uUvScaleLoc_ = -1;

    // Software texture
    GLuint swTex_ = 0;
    unsigned swTexWidth_ = 0;
    unsigned swTexHeight_ = 0;
    std::vector<uint8_t> convBuf_;

    // Hardware FBO (for Dolphin, Citra, melonDS OpenGL)
    GLuint hwFbo_ = 0;
    GLuint hwColorTex_ = 0;
    GLuint hwDepthRbo_ = 0;
    unsigned hwWidth_ = 0;
    unsigned hwHeight_ = 0;
    bool hwEnabled_ = false;
    bool hwBottomLeftOrigin_ = true;

    int surfaceWidth_ = 1;
    int surfaceHeight_ = 1;
    unsigned frameWidth_ = 256;
    unsigned frameHeight_ = 240;
    float aspectRatio_ = 4.0f / 3.0f;
    retro_pixel_format pixelFormat_ = RETRO_PIXEL_FORMAT_RGB565;
    std::atomic<int> pictureScale_{1};
    ShaderMode shaderMode_ = ShaderMode::LINEAR;
    bool hasFrame_ = false;
};

#endif
