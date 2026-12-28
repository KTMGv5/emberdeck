#include "gl_renderer.h"
#include <android/log.h>
#include <cstring>
#include <algorithm>

#define LOG_TAG "Emberdeck-GL"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

GLRenderer::CoreScope::CoreScope(const GLRenderer &r) {
    previous_ = eglGetCurrentContext();
    if (r.coreContext_ == EGL_NO_CONTEXT || previous_ == EGL_NO_CONTEXT || previous_ == r.coreContext_) return;
    draw_ = eglGetCurrentSurface(EGL_DRAW);
    read_ = eglGetCurrentSurface(EGL_READ);
    if (eglMakeCurrent(r.display_, draw_, read_, r.coreContext_)) {
        display_ = r.display_;
    } else {
        LOGE("Switching to the core's context failed: 0x%x", eglGetError());
    }
}

GLRenderer::CoreScope::~CoreScope() {
    if (display_ != EGL_NO_DISPLAY && !eglMakeCurrent(display_, draw_, read_, previous_)) {
        LOGE("Switching back to the view's context failed: 0x%x", eglGetError());
    }
}

void GLRenderer::createCoreContext() {
    display_ = eglGetCurrentDisplay();
    const EGLContext view = eglGetCurrentContext();
    EGLint configId = 0;
    EGLint count = 0;
    EGLConfig config = nullptr;
    if (eglQueryContext(display_, view, EGL_CONFIG_ID, &configId)) {
        const EGLint configAttribs[] = {EGL_CONFIG_ID, configId, EGL_NONE};
        eglChooseConfig(display_, configAttribs, &config, 1, &count);
    }
    if (count > 0) {
        // The newest version available: asking for plain 3 may get no more than 3.0
        for (EGLint minor = 2; minor >= 0 && coreContext_ == EGL_NO_CONTEXT; --minor) {
            const EGLint attribs[] = {EGL_CONTEXT_MAJOR_VERSION, 3, EGL_CONTEXT_MINOR_VERSION, minor, EGL_NONE};
            coreContext_ = eglCreateContext(display_, config, view, attribs);
            if (coreContext_ != EGL_NO_CONTEXT) LOGI("Core context: OpenGL ES 3.%d", minor);
        }
    }
    if (coreContext_ == EGL_NO_CONTEXT) {
        LOGE("No separate context for the core (0x%x); 3D cores may flicker", eglGetError());
    }
}

static const char *kVertexShader = R"(#version 300 es
layout(location = 0) in vec2 aPos;
layout(location = 1) in vec2 aTexCoord;
out highp vec2 vPos;
void main() {
    gl_Position = vec4(aPos, 0.0, 1.0);
    vPos = aTexCoord;
}
)";

// vPos is 0..1 across the picture with a top-left origin; frameUv() maps that to texture space.
static const char *kFragmentShader = R"(#version 300 es
precision highp float;
in highp vec2 vPos;
out vec4 fragColor;
uniform sampler2D uTexture;
uniform vec2 uTexSize;
uniform vec2 uNative; // the picture in the console's own pixels
uniform vec2 uCells;  // cells and lines of the filters: those pixels, or groups of them if they are too small to see
uniform int uShaderMode;
uniform int uFlipY;
uniform vec2 uUvScale;

vec2 frameUv(vec2 p) {
    return vec2(p.x, uFlipY == 1 ? 1.0 - p.y : p.y) * uUvScale;
}

// Gaps between LCD cells
float lcdGrid(vec2 p, float strength) {
    vec2 cell = p * uCells;
    vec2 px = fwidth(cell);
    vec2 f = abs(fract(cell) - 0.5) * 2.0;
    vec2 edge = smoothstep(1.0 - px * 2.0, vec2(1.0), f);
    float fade = 1.0 - smoothstep(0.4, 0.6, max(px.x, px.y));
    return 1.0 - strength * fade * max(edge.x, edge.y);
}

// Hard pixel edges of even width, however the picture is scaled. Needs linear filtering.
vec3 sharp(vec2 p) {
    vec2 t = p * uTexSize;
    vec2 seam = floor(t + 0.5);
    t = seam + clamp((t - seam) / min(fwidth(t), vec2(1.0)), -0.5, 0.5);
    return texture(uTexture, frameUv(t / uTexSize)).rgb;
}

// 3D drawn finer than on the console: blend over one of the console's own pixels
vec3 soft(vec2 p) {
    vec2 d = 0.25 / uNative;
    return 0.25 * (texture(uTexture, frameUv(p + d)).rgb + texture(uTexture, frameUv(p - d)).rgb +
                   texture(uTexture, frameUv(p + vec2(d.x, -d.y))).rgb + texture(uTexture, frameUv(p + vec2(-d.x, d.y))).rgb);
}

void main() {
    vec2 p = vPos;
    vec3 color;
    if (uShaderMode == 3) {
        // CRT: curved glass, scanlines, aperture grille, vignette
        vec2 c = p * 2.0 - 1.0;
        c *= 1.0 + c.yx * c.yx * vec2(0.022, 0.034);
        p = c * 0.5 + 0.5;
        if (p.x < 0.0 || p.x > 1.0 || p.y < 0.0 || p.y > 1.0) discard;
        color = texture(uTexture, frameUv(p)).rgb;
        color *= color;
        float lines = min(uCells.y, 240.0);
        float wave = 0.5 - 0.5 * cos(p.y * lines * 6.2831853);
        float luma = dot(color, vec3(0.299, 0.587, 0.114));
        color *= mix(mix(0.45, 0.8, luma), 1.15, wave);
        int m = int(mod(gl_FragCoord.x, 3.0));
        color *= vec3(m == 0 ? 1.12 : 0.88, m == 1 ? 1.12 : 0.88, m == 2 ? 1.12 : 0.88);
        color = sqrt(color * 1.25);
        vec2 v = p * (1.0 - p);
        color *= clamp(pow(v.x * v.y * 40.0, 0.18), 0.0, 1.0);
    } else if (uShaderMode >= 4) {
        color = sharp(p);
        if (uShaderMode == 5) {
            // Original Game Boy: four shades of green
            float l = floor(dot(color, vec3(0.299, 0.587, 0.114)) * 3.0 + 0.5);
            color = l < 0.5 ? vec3(0.06, 0.22, 0.06)
                  : l < 1.5 ? vec3(0.19, 0.38, 0.19)
                  : l < 2.5 ? vec3(0.55, 0.67, 0.06)
                            : vec3(0.61, 0.74, 0.06);
        }
        color *= lcdGrid(p, 0.35);
    } else if (uShaderMode == 2) {
        color = sharp(p);
        float wave = 0.5 - 0.5 * cos(p.y * uCells.y * 6.2831853);
        color *= mix(0.55, 1.12, wave);
    } else if (uShaderMode == 1) {
        color = uNative.y < uTexSize.y ? soft(p) : texture(uTexture, frameUv(p)).rgb;
    } else {
        color = sharp(p);
    }
    fragColor = vec4(color, 1.0);
}
)";

// Averages a wide patch of the frame into a tiny texture. Blended over time so the
// glow drifts instead of flashing along with the game.
static const char *kAmbientSampleShader = R"(#version 300 es
precision highp float;
in highp vec2 vPos;
out vec4 fragColor;
uniform sampler2D uTexture;
uniform int uFlipY;
uniform vec2 uUvScale;
void main() {
    vec3 sum = vec3(0.0);
    for (int y = -2; y <= 2; ++y) {
        for (int x = -2; x <= 2; ++x) {
            vec2 p = clamp(vPos + vec2(float(x), float(y)) * 0.06, 0.01, 0.99);
            sum += texture(uTexture, vec2(p.x, uFlipY == 1 ? 1.0 - p.y : p.y) * uUvScale).rgb;
        }
    }
    fragColor = vec4(sum / 25.0, 0.15);
}
)";

static const char *kAmbientDrawShader = R"(#version 300 es
precision highp float;
in highp vec2 vPos;
out vec4 fragColor;
uniform sampler2D uTexture;
void main() {
    vec2 size = vec2(textureSize(uTexture, 0));
    vec2 st = vec2(vPos.x, 1.0 - vPos.y) * size - 0.5;
    vec2 f = fract(st);
    vec2 uv = (floor(st) + f * f * (3.0 - 2.0 * f) + 0.5) / size;
    float noise = fract(sin(dot(gl_FragCoord.xy, vec2(12.9898, 78.233))) * 43758.5453);
    vec3 color = texture(uTexture, uv).rgb * 0.55 + (noise - 0.5) / 128.0;
    fragColor = vec4(color, 1.0);
}
)";

static constexpr int kAmbientW = 32;
static constexpr int kAmbientH = 18;

GLRenderer::GLRenderer() = default;

GLRenderer::~GLRenderer() {
    destroy();
}

GLuint GLRenderer::compileShader(GLenum type, const char *src) {
    GLuint shader = glCreateShader(type);
    glShaderSource(shader, 1, &src, nullptr);
    glCompileShader(shader);
    GLint compiled = 0;
    glGetShaderiv(shader, GL_COMPILE_STATUS, &compiled);
    if (!compiled) {
        char log[512];
        glGetShaderInfoLog(shader, sizeof(log), nullptr, log);
        LOGE("Shader compile failed: %s", log);
        glDeleteShader(shader);
        return 0;
    }
    return shader;
}

GLuint GLRenderer::createProgram(const char *vertSrc, const char *fragSrc) {
    GLuint vs = compileShader(GL_VERTEX_SHADER, vertSrc);
    GLuint fs = compileShader(GL_FRAGMENT_SHADER, fragSrc);
    if (!vs || !fs) {
        if (vs) glDeleteShader(vs);
        if (fs) glDeleteShader(fs);
        return 0;
    }
    GLuint prog = glCreateProgram();
    glAttachShader(prog, vs);
    glAttachShader(prog, fs);
    glLinkProgram(prog);
    GLint linked = 0;
    glGetProgramiv(prog, GL_LINK_STATUS, &linked);
    glDeleteShader(vs);
    glDeleteShader(fs);
    if (!linked) {
        char log[512];
        glGetProgramInfoLog(prog, sizeof(log), nullptr, log);
        LOGE("Program link failed: %s", log);
        glDeleteProgram(prog);
        return 0;
    }
    return prog;
}

bool GLRenderer::init() {
    destroy();
    createCoreContext();
    program_ = createProgram(kVertexShader, kFragmentShader);
    if (!program_) return false;

    uTextureLoc_ = glGetUniformLocation(program_, "uTexture");
    uTexSizeLoc_ = glGetUniformLocation(program_, "uTexSize");
    uNativeLoc_ = glGetUniformLocation(program_, "uNative");
    uCellsLoc_ = glGetUniformLocation(program_, "uCells");
    uShaderModeLoc_ = glGetUniformLocation(program_, "uShaderMode");
    uFlipYLoc_ = glGetUniformLocation(program_, "uFlipY");
    uUvScaleLoc_ = glGetUniformLocation(program_, "uUvScale");

    ambientSampleProgram_ = createProgram(kVertexShader, kAmbientSampleShader);
    ambientDrawProgram_ = createProgram(kVertexShader, kAmbientDrawShader);

    // Full-screen quad: (x, y, u, v) with top-left UV origin for software buffers
    const float quad[] = {
        -1.0f, -1.0f,  0.0f, 1.0f,
         1.0f, -1.0f,  1.0f, 1.0f,
        -1.0f,  1.0f,  0.0f, 0.0f,
         1.0f,  1.0f,  1.0f, 0.0f,
    };

    glGenVertexArrays(1, &vao_);
    glBindVertexArray(vao_);
    glGenBuffers(1, &vbo_);
    glBindBuffer(GL_ARRAY_BUFFER, vbo_);
    glBufferData(GL_ARRAY_BUFFER, sizeof(quad), quad, GL_STATIC_DRAW);

    glEnableVertexAttribArray(0);
    glVertexAttribPointer(0, 2, GL_FLOAT, GL_FALSE, 4 * sizeof(float), (void *)0);
    glEnableVertexAttribArray(1);
    glVertexAttribPointer(1, 2, GL_FLOAT, GL_FALSE, 4 * sizeof(float), (void *)(2 * sizeof(float)));

    glBindVertexArray(0);

    glGenTextures(1, &swTex_);
    glBindTexture(GL_TEXTURE_2D, swTex_);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
    applyFilterParams(swTex_);

    glGenTextures(1, &ambientTex_);
    glBindTexture(GL_TEXTURE_2D, ambientTex_);
    glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, kAmbientW, kAmbientH, 0, GL_RGBA, GL_UNSIGNED_BYTE, nullptr);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
    glGenFramebuffers(1, &ambientFbo_);
    glBindFramebuffer(GL_FRAMEBUFFER, ambientFbo_);
    glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, ambientTex_, 0);
    glClearColor(0.0f, 0.0f, 0.0f, 1.0f);
    glClear(GL_COLOR_BUFFER_BIT);
    glBindFramebuffer(GL_FRAMEBUFFER, 0);
    glBindTexture(GL_TEXTURE_2D, 0);

    LOGI("OpenGL ES 3.0 renderer initialized (%s)", glGetString(GL_RENDERER));
    return true;
}

void GLRenderer::destroy() {
    destroyHwFramebuffer();
    if (swTex_) { glDeleteTextures(1, &swTex_); swTex_ = 0; }
    if (ambientFbo_) { glDeleteFramebuffers(1, &ambientFbo_); ambientFbo_ = 0; }
    if (ambientTex_) { glDeleteTextures(1, &ambientTex_); ambientTex_ = 0; }
    if (ambientSampleProgram_) { glDeleteProgram(ambientSampleProgram_); ambientSampleProgram_ = 0; }
    if (ambientDrawProgram_) { glDeleteProgram(ambientDrawProgram_); ambientDrawProgram_ = 0; }
    if (vbo_) { glDeleteBuffers(1, &vbo_); vbo_ = 0; }
    if (vao_) { glDeleteVertexArrays(1, &vao_); vao_ = 0; }
    if (program_) { glDeleteProgram(program_); program_ = 0; }
    if (coreContext_ != EGL_NO_CONTEXT) {
        eglDestroyContext(display_, coreContext_);
        coreContext_ = EGL_NO_CONTEXT;
    }
    swTexWidth_ = 0;
    swTexHeight_ = 0;
    hasFrame_ = false;
}

void GLRenderer::resize(int width, int height) {
    surfaceWidth_ = std::max(1, width);
    surfaceHeight_ = std::max(1, height);
}

void GLRenderer::setPixelFormat(retro_pixel_format format) {
    pixelFormat_ = format;
}

void GLRenderer::setShaderMode(ShaderMode mode) {
    shaderMode_ = mode;
}

void GLRenderer::setPictureScale(int scale) {
    pictureScale_ = std::clamp(scale, 1, 16);
}

void GLRenderer::setAspectRatio(float aspect) {
    if (aspect > 0.1f && aspect < 10.0f) {
        aspectRatio_ = aspect;
    }
}

void GLRenderer::applyFilterParams(GLuint tex) {
    if (!tex) return;
    glBindTexture(GL_TEXTURE_2D, tex);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR); // the shader makes the edges sharp
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
}

void GLRenderer::ensureSoftwareTexture(unsigned width, unsigned height) {
    if (swTexWidth_ == width && swTexHeight_ == height) return;
    glBindTexture(GL_TEXTURE_2D, swTex_);
    glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, width, height, 0, GL_RGBA, GL_UNSIGNED_BYTE, nullptr);
    swTexWidth_ = width;
    swTexHeight_ = height;
    applyFilterParams(swTex_);
}

void GLRenderer::uploadSoftwareFrame(const void *data, unsigned width, unsigned height, size_t pitch) {
    if (!data || width == 0 || height == 0 || !swTex_) return;

    frameWidth_ = width;
    frameHeight_ = height;
    ensureSoftwareTexture(width, height);

    const size_t outSize = static_cast<size_t>(width) * height * 4;
    if (convBuf_.size() < outSize) convBuf_.resize(outSize);

    const uint8_t *srcBase = static_cast<const uint8_t *>(data);
    uint8_t *dst = convBuf_.data();

    if (pixelFormat_ == RETRO_PIXEL_FORMAT_XRGB8888) {
        for (unsigned y = 0; y < height; ++y) {
            const uint32_t *row = reinterpret_cast<const uint32_t *>(srcBase + y * pitch);
            for (unsigned x = 0; x < width; ++x) {
                uint32_t p = row[x];
                dst[0] = (p >> 16) & 0xFF;
                dst[1] = (p >> 8) & 0xFF;
                dst[2] = p & 0xFF;
                dst[3] = 0xFF;
                dst += 4;
            }
        }
    } else if (pixelFormat_ == RETRO_PIXEL_FORMAT_RGB565) {
        for (unsigned y = 0; y < height; ++y) {
            const uint16_t *row = reinterpret_cast<const uint16_t *>(srcBase + y * pitch);
            for (unsigned x = 0; x < width; ++x) {
                uint16_t p = row[x];
                uint8_t r = (p >> 11) & 0x1F;
                uint8_t g = (p >> 5) & 0x3F;
                uint8_t b = p & 0x1F;
                dst[0] = (r << 3) | (r >> 2);
                dst[1] = (g << 2) | (g >> 4);
                dst[2] = (b << 3) | (b >> 2);
                dst[3] = 0xFF;
                dst += 4;
            }
        }
    } else {
        // RETRO_PIXEL_FORMAT_0RGB1555
        for (unsigned y = 0; y < height; ++y) {
            const uint16_t *row = reinterpret_cast<const uint16_t *>(srcBase + y * pitch);
            for (unsigned x = 0; x < width; ++x) {
                uint16_t p = row[x];
                uint8_t r = (p >> 10) & 0x1F;
                uint8_t g = (p >> 5) & 0x1F;
                uint8_t b = p & 0x1F;
                dst[0] = (r << 3) | (r >> 2);
                dst[1] = (g << 3) | (g >> 2);
                dst[2] = (b << 3) | (b >> 2);
                dst[3] = 0xFF;
                dst += 4;
            }
        }
    }

    glBindTexture(GL_TEXTURE_2D, swTex_);
    glPixelStorei(GL_UNPACK_ALIGNMENT, 4);
    glPixelStorei(GL_UNPACK_ROW_LENGTH, 0);
    glPixelStorei(GL_UNPACK_SKIP_ROWS, 0);
    glPixelStorei(GL_UNPACK_SKIP_PIXELS, 0);
    glTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, width, height, GL_RGBA, GL_UNSIGNED_BYTE, convBuf_.data());
    glBindTexture(GL_TEXTURE_2D, 0);
    hasFrame_ = true;
}

bool GLRenderer::setupHwFramebuffer(unsigned width, unsigned height, bool depth, bool stencil, bool bottomLeftOrigin) {
    CoreScope scope(*this); // framebuffers belong to one context, and the core draws into this one
    destroyHwFramebuffer();
    hwWidth_ = (width < 64u) ? 1280u : width;
    hwHeight_ = (height < 64u) ? 1056u : height;
    hwBottomLeftOrigin_ = bottomLeftOrigin;

    // This can run inside a core callback, in the core's context: put its bindings back after
    GLint oldDrawFbo = 0, oldReadFbo = 0, oldTex = 0, oldRbo = 0, oldUnpack = 0;
    glGetIntegerv(GL_DRAW_FRAMEBUFFER_BINDING, &oldDrawFbo);
    glGetIntegerv(GL_READ_FRAMEBUFFER_BINDING, &oldReadFbo);
    glGetIntegerv(GL_TEXTURE_BINDING_2D, &oldTex);
    glGetIntegerv(GL_RENDERBUFFER_BINDING, &oldRbo);
    glGetIntegerv(GL_PIXEL_UNPACK_BUFFER_BINDING, &oldUnpack);
    glBindBuffer(GL_PIXEL_UNPACK_BUFFER, 0);

    glGenFramebuffers(1, &hwFbo_);
    glBindFramebuffer(GL_FRAMEBUFFER, hwFbo_);

    glGenTextures(1, &hwColorTex_);
    glBindTexture(GL_TEXTURE_2D, hwColorTex_);
    glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, hwWidth_, hwHeight_, 0, GL_RGBA, GL_UNSIGNED_BYTE, nullptr);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
    applyFilterParams(hwColorTex_);
    glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, hwColorTex_, 0);

    if (depth || stencil) {
        glGenRenderbuffers(1, &hwDepthRbo_);
        glBindRenderbuffer(GL_RENDERBUFFER, hwDepthRbo_);
        if (stencil) {
            glRenderbufferStorage(GL_RENDERBUFFER, GL_DEPTH24_STENCIL8, hwWidth_, hwHeight_);
            glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_DEPTH_STENCIL_ATTACHMENT, GL_RENDERBUFFER, hwDepthRbo_);
        } else {
            glRenderbufferStorage(GL_RENDERBUFFER, GL_DEPTH_COMPONENT24, hwWidth_, hwHeight_);
            glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_DEPTH_ATTACHMENT, GL_RENDERBUFFER, hwDepthRbo_);
        }
    }

    GLenum status = glCheckFramebufferStatus(GL_FRAMEBUFFER);
    glBindFramebuffer(GL_DRAW_FRAMEBUFFER, oldDrawFbo);
    glBindFramebuffer(GL_READ_FRAMEBUFFER, oldReadFbo);
    glBindTexture(GL_TEXTURE_2D, oldTex);
    glBindRenderbuffer(GL_RENDERBUFFER, oldRbo);
    glBindBuffer(GL_PIXEL_UNPACK_BUFFER, oldUnpack);
    if (status != GL_FRAMEBUFFER_COMPLETE) {
        LOGE("HW FBO incomplete: 0x%x", status);
        destroyHwFramebuffer();
        return false;
    }
    hwEnabled_ = true;
    LOGI("HW FBO created: %ux%u (depth=%d, stencil=%d, bottomLeft=%d)",
         hwWidth_, hwHeight_, depth, stencil, bottomLeftOrigin);
    return true;
}

void GLRenderer::destroyHwFramebuffer() {
    CoreScope scope(*this);
    if (hwDepthRbo_) { glDeleteRenderbuffers(1, &hwDepthRbo_); hwDepthRbo_ = 0; }
    if (hwColorTex_) { glDeleteTextures(1, &hwColorTex_); hwColorTex_ = 0; }
    if (hwFbo_) { glDeleteFramebuffers(1, &hwFbo_); hwFbo_ = 0; }
    hwWidth_ = 0;
    hwHeight_ = 0;
    hwEnabled_ = false;
}

void GLRenderer::markHwFrameReady(unsigned width, unsigned height) {
    if (width > 0 && height > 0) {
        if (hwEnabled_ && (width > hwWidth_ || height > hwHeight_)) {
            LOGI("Growing HW FBO from %ux%u to %ux%u", hwWidth_, hwHeight_, width, height);
            setupHwFramebuffer(width, height, hwDepthRbo_ != 0, false, hwBottomLeftOrigin_);
        }
        frameWidth_ = width;
        frameHeight_ = height;
        if (aspectRatio_ <= 0.1f) {
            aspectRatio_ = static_cast<float>(width) / static_cast<float>(height);
        }
    }
    hasFrame_ = true;
}

void GLRenderer::render() {
    draw(insetTop_.load(), insetBottom_.load(), true);
}

void GLRenderer::renderAlone(int width, int height) {
    const int w = surfaceWidth_, h = surfaceHeight_;
    surfaceWidth_ = std::max(1, width);
    surfaceHeight_ = std::max(1, height);
    draw(0, 0, false);
    surfaceWidth_ = w;
    surfaceHeight_ = h;
}

void GLRenderer::draw(int insetTop, int insetBottom, bool onPhone) {
    // Only matters if createCoreContext() failed and the core shares our context
    glBindFramebuffer(GL_FRAMEBUFFER, 0);
    glDisable(GL_SCISSOR_TEST);
    glDisable(GL_STENCIL_TEST);
    glDisable(GL_DEPTH_TEST);
    glDisable(GL_CULL_FACE);
    glDisable(GL_BLEND);
    glColorMask(GL_TRUE, GL_TRUE, GL_TRUE, GL_TRUE);
    glBindBuffer(GL_PIXEL_UNPACK_BUFFER, 0);
    glActiveTexture(GL_TEXTURE0);
    glBindSampler(0, 0);

    glViewport(0, 0, surfaceWidth_, surfaceHeight_);
    glClearColor(0.03f, 0.03f, 0.05f, 1.0f);
    glClear(GL_COLOR_BUFFER_BIT);

    if (!program_ || !hasFrame_) return;

    // Aspect-ratio letterbox viewport
    float targetAspect = aspectRatio_ > 0.1f ? aspectRatio_ : (float)frameWidth_ / std::max(1u, frameHeight_);
    int areaTop = std::max(0, insetTop);
    int areaH = surfaceHeight_ - areaTop - std::max(0, insetBottom);
    if (areaH < surfaceHeight_ / 4) { // stale insets, e.g. halfway through a rotation
        areaTop = 0;
        areaH = surfaceHeight_;
    }
    float surfaceAspect = (float)surfaceWidth_ / std::max(1, areaH);
    int vpW = surfaceWidth_;
    int vpH = areaH;
    int vpX = 0;
    int vpY = 0; // from the top of the picture area

    if (surfaceAspect > targetAspect) {
        vpW = static_cast<int>(areaH * targetAspect);
        vpX = (surfaceWidth_ - vpW) / 2;
    } else {
        vpH = static_cast<int>(surfaceWidth_ / targetAspect);
        vpY = (areaH - vpH) / 2;
    }
    vpY += areaTop;
    if (onPhone) { // where touches on the picture go
        viewport_[0] = vpX;
        viewport_[1] = vpY;
        viewport_[2] = vpW;
        viewport_[3] = vpH;
    }

    const bool useHw = (hwEnabled_ && hwColorTex_ != 0);
    GLuint activeTex = useHw ? hwColorTex_ : swTex_;
    applyFilterParams(activeTex);

    float uvScaleX = 1.0f;
    float uvScaleY = 1.0f;
    if (useHw && hwWidth_ > 0 && hwHeight_ > 0 && frameWidth_ > 0 && frameHeight_ > 0) {
        uvScaleX = std::clamp(static_cast<float>(frameWidth_) / static_cast<float>(hwWidth_), 0.0f, 1.0f);
        uvScaleY = std::clamp(static_cast<float>(frameHeight_) / static_cast<float>(hwHeight_), 0.0f, 1.0f);
    }

    const int flipY = (useHw && hwBottomLeftOrigin_) ? 1 : 0;
    glBindVertexArray(vao_);
    if (ambientEnabled_ && (vpX > 0 || vpY > 0)) {
        renderAmbient(activeTex, flipY, uvScaleX, uvScaleY);
    }

    glViewport(vpX, surfaceHeight_ - vpY - vpH, vpW, vpH);
    glUseProgram(program_);
    glBindTexture(GL_TEXTURE_2D, activeTex);
    glUniform1i(uTextureLoc_, 0);
    glUniform2f(uTexSizeLoc_, static_cast<float>(frameWidth_), static_cast<float>(frameHeight_));
    const float scale = static_cast<float>(pictureScale_.load());
    const float nativeW = static_cast<float>(frameWidth_) / scale;
    const float nativeH = static_cast<float>(frameHeight_) / scale;
    float group = 1.0f;
    while (static_cast<float>(vpH) * group < nativeH * 2.8f && group < 8.0f) group *= 2.0f;
    glUniform2f(uNativeLoc_, nativeW, nativeH);
    glUniform2f(uCellsLoc_, nativeW / group, nativeH / group);
    glUniform1i(uShaderModeLoc_, static_cast<int>(shaderMode_));
    glUniform1i(uFlipYLoc_, flipY);
    glUniform2f(uUvScaleLoc_, uvScaleX, uvScaleY);

    glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
    glBindVertexArray(0);
    glUseProgram(0);
    glBindTexture(GL_TEXTURE_2D, 0);
}

void GLRenderer::renderAmbient(GLuint frameTex, int flipY, float uvScaleX, float uvScaleY) {
    if (!ambientSampleProgram_ || !ambientDrawProgram_ || !ambientFbo_) return;

    glBindFramebuffer(GL_FRAMEBUFFER, ambientFbo_);
    glViewport(0, 0, kAmbientW, kAmbientH);
    glUseProgram(ambientSampleProgram_);
    glBindTexture(GL_TEXTURE_2D, frameTex);
    glUniform1i(glGetUniformLocation(ambientSampleProgram_, "uTexture"), 0);
    glUniform1i(glGetUniformLocation(ambientSampleProgram_, "uFlipY"), flipY);
    glUniform2f(glGetUniformLocation(ambientSampleProgram_, "uUvScale"), uvScaleX, uvScaleY);
    glEnable(GL_BLEND);
    glBlendEquation(GL_FUNC_ADD);
    glBlendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA);
    glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
    glDisable(GL_BLEND);

    glBindFramebuffer(GL_FRAMEBUFFER, 0);
    glViewport(0, 0, surfaceWidth_, surfaceHeight_);
    glUseProgram(ambientDrawProgram_);
    glBindTexture(GL_TEXTURE_2D, ambientTex_);
    glUniform1i(glGetUniformLocation(ambientDrawProgram_, "uTexture"), 0);
    glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
}

bool GLRenderer::captureFrame(std::vector<uint32_t> &argb, unsigned &width, unsigned &height) {
    if (!hasFrame_ || frameWidth_ == 0 || frameHeight_ == 0) return false;
    width = frameWidth_;
    height = frameHeight_;
    const size_t count = static_cast<size_t>(width) * height;
    const bool useHw = hwEnabled_ && hwColorTex_ != 0;
    std::vector<uint8_t> readback;
    const uint8_t *rgba = convBuf_.data();
    if (useHw) {
        readback.resize(count * 4);
        GLuint fbo = 0; // framebuffers aren't shared between contexts, the texture is
        glGenFramebuffers(1, &fbo);
        glBindFramebuffer(GL_FRAMEBUFFER, fbo);
        glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, hwColorTex_, 0);
        glBindBuffer(GL_PIXEL_PACK_BUFFER, 0);
        glPixelStorei(GL_PACK_ALIGNMENT, 4);
        glPixelStorei(GL_PACK_ROW_LENGTH, 0);
        glPixelStorei(GL_PACK_SKIP_ROWS, 0);
        glPixelStorei(GL_PACK_SKIP_PIXELS, 0);
        glReadPixels(0, 0, static_cast<GLsizei>(width), static_cast<GLsizei>(height),
                     GL_RGBA, GL_UNSIGNED_BYTE, readback.data());
        glBindFramebuffer(GL_FRAMEBUFFER, 0);
        glDeleteFramebuffers(1, &fbo);
        rgba = readback.data();
    } else if (convBuf_.size() < count * 4) {
        return false;
    }
    argb.resize(count);
    for (unsigned y = 0; y < height; ++y) {
        const unsigned srcY = (useHw && hwBottomLeftOrigin_) ? height - 1 - y : y;
        const uint8_t *src = rgba + static_cast<size_t>(srcY) * width * 4;
        for (unsigned x = 0; x < width; ++x, src += 4) {
            argb[static_cast<size_t>(y) * width + x] =
                0xFF000000u | (uint32_t(src[0]) << 16) | (uint32_t(src[1]) << 8) | src[2];
        }
    }
    return true;
}
