#ifndef GL_RENDERER_H
#define GL_RENDERER_H

#include "renderer.h"
#include <EGL/egl.h>
#include <GLES3/gl3.h>
#include <vector>

/** Draws with OpenGL ES 3, in the context that is current on the thread that calls. */
class GLRenderer final : public Renderer {
public:
    using Renderer::Renderer;
    ~GLRenderer() override;

    bool init() override;
    void destroy() override;

    void uploadSoftwareFrame(const void *data, unsigned width, unsigned height, size_t pitch) override;
    void markHwFrameReady(unsigned width, unsigned height) override;
    void render() override;
    void renderAlone(int width, int height) override;
    bool captureFrame(std::vector<uint32_t> &argb, unsigned &width, unsigned &height) override;

    retro_hw_context_type preferredContext() const override { return RETRO_HW_CONTEXT_OPENGLES3; }
    bool acceptCore(retro_hw_render_callback &wanted, std::string &error) override;
    bool setupCoreTarget(unsigned maxWidth, unsigned maxHeight, const retro_hw_render_callback &wanted) override;
    void destroyCoreTarget() override;

protected:
    // Makes the core's own context current. Cores such as Dolphin remember the GL state they set
    // and skip setting it again, so drawing to the screen in the same context makes them drop
    // parts of the picture (or crash).
    void enterCore() override;
    void leaveCore() override;

private:
    /** What was current before a scope, if it switched. */
    struct Before {
        bool switched = false;
        EGLContext context = EGL_NO_CONTEXT;
        EGLSurface draw = EGL_NO_SURFACE;
        EGLSurface read = EGL_NO_SURFACE;
    };
    std::vector<Before> scopes_;

    void createCoreContext();
    static uintptr_t coreFramebuffer();
    bool setupHwFramebuffer(unsigned width, unsigned height, bool depth, bool stencil, bool bottomLeftOrigin);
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

    // Frames drawn on the processor
    GLuint swTex_ = 0;
    unsigned swTexWidth_ = 0;
    unsigned swTexHeight_ = 0;
    std::vector<uint8_t> convBuf_;

    // What cores that use the graphics chip draw on (Dolphin, Azahar, melonDS)
    GLuint hwFbo_ = 0;
    GLuint hwColorTex_ = 0;
    GLuint hwDepthRbo_ = 0;
    unsigned hwWidth_ = 0;
    unsigned hwHeight_ = 0;
    bool hwEnabled_ = false;
    bool hwBottomLeftOrigin_ = true;
};

#endif
