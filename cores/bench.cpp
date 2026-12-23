// Runs a core without video or sound output, as fast as it can go.
//   bench <core.so> <rom> [frames] [key=value ...]
// Prints the time per frame and a hash of all pictures and sound, so that two builds of one core
// can be compared for speed and for identical results.
// Cores that draw with OpenGL get a context without a window; hashing their pictures costs time.
// Environment: VERBOSE=1 shows the core's log, NOHASH=1 measures speed only, SRAM=<file> loads a save,
//   SRAMOUT=<file> writes the save at the end,
//   STATE=<file> loads a save state after the first 60 frames,
//   CHEATS=<code,code> turns on cheats, PEEK=<hex offset> shows a byte of work RAM at the end,
//   NOINPUT=1 presses no buttons,
//   DUMP=<prefix> DUMPEVERY=<n> writes every nth picture to <prefix><frame>.ppm
#include <dlfcn.h>
#include <EGL/egl.h>
#include <GLES3/gl3.h>
#include <algorithm>
#include <chrono>
#include <cstdarg>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <fstream>
#include <iterator>
#include <map>
#include <string>
#include <vector>
#include "src/mgba/src/platform/libretro/libretro.h"

static std::map<std::string, std::string> options;
static uint64_t hashV = 1469598103934665603ull, hashA = hashV;
static size_t bytesPerPixel = 2;
static long frame = 0;
static bool hashing = true;

static void mix(uint64_t &h, const void *data, size_t n) {
    auto *p = static_cast<const uint8_t *>(data);
    for (; n >= 8; n -= 8, p += 8) { uint64_t w; memcpy(&w, p, 8); h = (h ^ w) * 1099511628211ull; }
    for (; n; --n) h = (h ^ *p++) * 1099511628211ull;
}
static void quiet(enum retro_log_level level, const char *fmt, ...) {
    if (level < (getenv("VERBOSE") ? RETRO_LOG_DEBUG : RETRO_LOG_ERROR)) return;
    va_list a; va_start(a, fmt); vfprintf(stderr, fmt, a); va_end(a);
}
static std::string dumpPrefix;
static long dumpEvery = 0;
static void dump(const uint8_t *rgbx, unsigned w, unsigned h, size_t pitch, bool bgr, bool flip) {
    std::ofstream out(dumpPrefix + std::to_string(frame) + ".ppm", std::ios::binary);
    out << "P6\n" << w << " " << h << "\n255\n";
    for (unsigned y = 0; y < h; ++y) {
        const uint8_t *row = rgbx + (flip ? h - 1 - y : y) * pitch;
        for (unsigned x = 0; x < w; ++x, row += 4) { char c[3] = {char(row[bgr ? 2 : 0]), char(row[1]), char(row[bgr ? 0 : 2])}; out.write(c, 3); }
    }
}

// OpenGL functions are looked up at run time, as desktop and ES contexts share this code
#define GLF(name) reinterpret_cast<decltype(&::name)>(eglGetProcAddress(#name))
static retro_hw_render_callback hw{};
static GLuint fbo = 0;
static bool createContext() {
    const bool desktop = hw.context_type == RETRO_HW_CONTEXT_OPENGL || hw.context_type == RETRO_HW_CONTEXT_OPENGL_CORE;
    EGLDisplay dpy = EGL_NO_DISPLAY;
#ifndef __ANDROID__
    auto platformDisplay = reinterpret_cast<EGLDisplay (*)(EGLenum, void *, const EGLAttrib *)>(eglGetProcAddress("eglGetPlatformDisplay"));
    if (platformDisplay) dpy = platformDisplay(0x31DD /* EGL_PLATFORM_SURFACELESS_MESA */, nullptr, nullptr);
#endif
    if (dpy == EGL_NO_DISPLAY) dpy = eglGetDisplay(EGL_DEFAULT_DISPLAY);
    if (!eglInitialize(dpy, nullptr, nullptr)) return false;
    eglBindAPI(desktop ? EGL_OPENGL_API : EGL_OPENGL_ES_API);
    const EGLint want[] = {EGL_RENDERABLE_TYPE, desktop ? EGL_OPENGL_BIT : 0x40 /* ES3 */, EGL_SURFACE_TYPE, EGL_PBUFFER_BIT, EGL_NONE};
    EGLConfig config; EGLint n = 0;
    if (!eglChooseConfig(dpy, want, &config, 1, &n) || !n) return false;
    const EGLint version[] = {0x3098, EGLint(hw.version_major), 0x30FB, EGLint(hw.version_minor), EGL_NONE};
    EGLContext ctx = eglCreateContext(dpy, config, EGL_NO_CONTEXT, version);
    const EGLint size[] = {EGL_WIDTH, 16, EGL_HEIGHT, 16, EGL_NONE};
    EGLSurface surface = eglCreatePbufferSurface(dpy, config, size);
    return ctx != EGL_NO_CONTEXT && eglMakeCurrent(dpy, surface, surface, ctx);
}
static void createFramebuffer(unsigned w, unsigned h) {
    GLuint tex, depth;
    GLF(glGenTextures)(1, &tex); GLF(glBindTexture)(GL_TEXTURE_2D, tex);
    GLF(glTexImage2D)(GL_TEXTURE_2D, 0, GL_RGBA8, w, h, 0, GL_RGBA, GL_UNSIGNED_BYTE, nullptr);
    GLF(glGenRenderbuffers)(1, &depth); GLF(glBindRenderbuffer)(GL_RENDERBUFFER, depth);
    GLF(glRenderbufferStorage)(GL_RENDERBUFFER, GL_DEPTH24_STENCIL8, w, h);
    GLF(glGenFramebuffers)(1, &fbo); GLF(glBindFramebuffer)(GL_FRAMEBUFFER, fbo);
    GLF(glFramebufferTexture2D)(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, tex, 0);
    GLF(glFramebufferRenderbuffer)(GL_FRAMEBUFFER, GL_DEPTH_STENCIL_ATTACHMENT, GL_RENDERBUFFER, depth);
    GLF(glBindTexture)(GL_TEXTURE_2D, 0);
    fprintf(stderr, "%s, %s\n", GLF(glGetString)(GL_RENDERER), GLF(glGetString)(GL_VERSION));
}

static bool environment(unsigned cmd, void *data) {
    switch (cmd) {
        case RETRO_ENVIRONMENT_GET_LOG_INTERFACE: static_cast<retro_log_callback *>(data)->log = quiet; return true;
        case RETRO_ENVIRONMENT_SET_PIXEL_FORMAT:
            bytesPerPixel = *static_cast<retro_pixel_format *>(data) == RETRO_PIXEL_FORMAT_XRGB8888 ? 4 : 2; return true;
        case RETRO_ENVIRONMENT_GET_SYSTEM_DIRECTORY:
        case RETRO_ENVIRONMENT_GET_SAVE_DIRECTORY: *static_cast<const char **>(data) = "."; return true;
        case RETRO_ENVIRONMENT_GET_VARIABLE: {
            auto *v = static_cast<retro_variable *>(data);
            auto it = options.find(v->key);
            v->value = it == options.end() ? nullptr : it->second.c_str();
            return v->value != nullptr;
        }
        case RETRO_ENVIRONMENT_SET_HW_RENDER: {
            auto *want = static_cast<retro_hw_render_callback *>(data);
            if (want->context_type == RETRO_HW_CONTEXT_NONE || want->context_type == RETRO_HW_CONTEXT_VULKAN) return false;
            want->get_current_framebuffer = [] { return uintptr_t(fbo); };
            want->get_proc_address = [](const char *name) { return reinterpret_cast<retro_proc_address_t>(eglGetProcAddress(name)); };
            hw = *want;
            return true;
        }
        case RETRO_ENVIRONMENT_GET_VARIABLE_UPDATE: *static_cast<bool *>(data) = false; return true;
        case RETRO_ENVIRONMENT_GET_CAN_DUPE:
        case RETRO_ENVIRONMENT_GET_JIT_CAPABLE: *static_cast<bool *>(data) = true; return true;
        case RETRO_ENVIRONMENT_GET_CORE_OPTIONS_VERSION: *static_cast<unsigned *>(data) = 2; return true;
        case RETRO_ENVIRONMENT_SET_CORE_OPTIONS_V2:
        case RETRO_ENVIRONMENT_SET_CORE_OPTIONS_V2_INTL: return true;
        default: return false;
    }
}
static void video(const void *data, unsigned w, unsigned h, size_t pitch) {
    const bool dumping = dumpEvery && frame % dumpEvery == 0;
    if (data == RETRO_HW_FRAME_BUFFER_VALID) {
        if (!hashing && !dumping) return;
        static std::vector<uint8_t> px; px.resize(size_t(w) * h * 4);
        GLF(glBindFramebuffer)(GL_FRAMEBUFFER, fbo);
        GLF(glReadPixels)(0, 0, w, h, GL_RGBA, GL_UNSIGNED_BYTE, px.data());
        if (hashing) mix(hashV, px.data(), px.size());
        if (dumping) dump(px.data(), w, h, w * 4, false, hw.bottom_left_origin);
        return;
    }
    if (dumping && data && bytesPerPixel == 2) {
        static std::vector<uint8_t> px; px.resize(size_t(w) * h * 4);
        for (unsigned y = 0; y < h; ++y) for (unsigned x = 0; x < w; ++x) {
            uint16_t c; memcpy(&c, static_cast<const uint8_t *>(data) + y * pitch + x * 2, 2);
            uint8_t *o = &px[(size_t(y) * w + x) * 4];
            o[0] = (c & 31) << 3; o[1] = (c >> 5 & 63) << 2; o[2] = (c >> 11) << 3; o[3] = 255;
        }
        dump(px.data(), w, h, w * 4, true, false);
    }
    if (dumping && data && bytesPerPixel == 4) dump(static_cast<const uint8_t *>(data), w, h, pitch, true, false);
    if (hashing && data && data != RETRO_HW_FRAME_BUFFER_VALID)
        for (unsigned y = 0; y < h; ++y) mix(hashV, static_cast<const char *>(data) + y * pitch, w * bytesPerPixel);
}
static void sample(int16_t l, int16_t r) { int16_t s[2] = {l, r}; if (hashing) mix(hashA, s, 4); }
static size_t samples(const int16_t *d, size_t n) { if (hashing) mix(hashA, d, n * 4); return n; }
static void poll() {}
// Taps Start and A in turn to get past titles and dialogue, and walks around
static int16_t input(unsigned port, unsigned device, unsigned, unsigned id) {
    static const bool idle = getenv("NOINPUT");
    if (idle || port || (device & 0xFF) != RETRO_DEVICE_JOYPAD) return 0;
    long phase = frame % 120, turn = frame / 120 % 4;
    unsigned mask = 0;
    if (phase < 8) mask |= 1u << RETRO_DEVICE_ID_JOYPAD_START;
    else if (phase >= 40 && phase < 48) mask |= 1u << RETRO_DEVICE_ID_JOYPAD_A;
    else if (phase >= 60) mask |= 1u << (RETRO_DEVICE_ID_JOYPAD_UP + turn);
    return id == RETRO_DEVICE_ID_JOYPAD_MASK ? static_cast<int16_t>(mask) : mask >> id & 1;
}

int main(int argc, char **argv) {
    if (argc < 3) { fprintf(stderr, "bench <core.so> <rom> [frames] [key=value ...]\n"); return 2; }
    long frames = argc > 3 ? atol(argv[3]) : 3000;
    for (int i = 4; i < argc; ++i) if (char *eq = strchr(argv[i], '=')) options[std::string(argv[i], eq)] = eq + 1;
    if (getenv("NOHASH")) hashing = false;
    if (getenv("DUMP")) { dumpPrefix = getenv("DUMP"); dumpEvery = getenv("DUMPEVERY") ? atol(getenv("DUMPEVERY")) : 60; }
    void *core = dlopen(argv[1], RTLD_NOW);
    if (!core) { fprintf(stderr, "%s\n", dlerror()); return 1; }
#define SYM(name) auto name = reinterpret_cast<decltype(&::name)>(dlsym(core, #name))
    SYM(retro_set_environment); SYM(retro_set_video_refresh); SYM(retro_set_audio_sample); SYM(retro_set_audio_sample_batch);
    SYM(retro_set_input_poll); SYM(retro_set_input_state); SYM(retro_init); SYM(retro_load_game); SYM(retro_run);
    SYM(retro_get_system_info); SYM(retro_get_system_av_info); SYM(retro_unload_game); SYM(retro_deinit);
    SYM(retro_get_memory_data); SYM(retro_get_memory_size); SYM(retro_unserialize); SYM(retro_cheat_set);
    retro_set_environment(environment); retro_init(); retro_set_video_refresh(video); retro_set_audio_sample(sample);
    retro_set_audio_sample_batch(samples); retro_set_input_poll(poll); retro_set_input_state(input);
    std::ifstream f(argv[2], std::ios::binary);
    std::vector<char> rom((std::istreambuf_iterator<char>(f)), {});
    retro_game_info game{argv[2], rom.data(), rom.size(), nullptr};
    if (rom.empty() || !retro_load_game(&game)) { fprintf(stderr, "could not load %s\n", argv[2]); return 1; }
    retro_system_av_info av{}; retro_get_system_av_info(&av);
    if (hw.context_reset) {
        if (!createContext()) { fprintf(stderr, "no OpenGL context: 0x%x\n", eglGetError()); return 1; }
        createFramebuffer(av.geometry.max_width, av.geometry.max_height);
        hw.context_reset();
    }
    if (getenv("SRAM")) {
        std::ifstream save(getenv("SRAM"), std::ios::binary);
        if (void *memory = retro_get_memory_data(RETRO_MEMORY_SAVE_RAM)) save.read(static_cast<char *>(memory), retro_get_memory_size(RETRO_MEMORY_SAVE_RAM));
    }
    if (getenv("CHEATS")) {
        std::string list = getenv("CHEATS");
        unsigned n = 0;
        for (size_t at = 0, end; at < list.size(); at = end + 1) {
            end = std::min(list.find(',', at), list.size());
            retro_cheat_set(n++, true, list.substr(at, end - at).c_str());
        }
    }
    std::vector<double> ms; ms.reserve(frames);
    using clock = std::chrono::steady_clock;
    auto finish = GLF(glFinish);
    for (; frame < frames; ++frame) {
        if (frame == 60 && getenv("STATE")) {
            std::ifstream sf(getenv("STATE"), std::ios::binary);
            std::vector<char> state((std::istreambuf_iterator<char>(sf)), {});
            if (!retro_unserialize(state.data(), state.size())) { fprintf(stderr, "could not load the state\n"); return 1; }
        }
        auto t = clock::now();
        retro_run();
        if (fbo) finish(); // count the drawing too
        ms.push_back(std::chrono::duration<double, std::milli>(clock::now() - t).count());
    }
    double total = 0; for (double m : ms) total += m;
    std::sort(ms.begin(), ms.end());
    printf("%.3f ms/frame  median %.3f  p99 %.3f  worst %.2f  %.0fx speed  video %016llx audio %016llx\n", total / frames,
           ms[frames / 2], ms[frames * 99 / 100], ms.back(), 1000 / (total / frames) / 60,
           (unsigned long long) hashV, (unsigned long long) hashA);
    fflush(stdout);
    if (getenv("SRAMOUT")) {
        std::ofstream save(getenv("SRAMOUT"), std::ios::binary);
        if (void *memory = retro_get_memory_data(RETRO_MEMORY_SAVE_RAM)) save.write(static_cast<char *>(memory), retro_get_memory_size(RETRO_MEMORY_SAVE_RAM));
    }
    if (getenv("PEEK")) {
        auto *memory = static_cast<uint8_t *>(retro_get_memory_data(RETRO_MEMORY_SYSTEM_RAM));
        const size_t at = strtoul(getenv("PEEK"), nullptr, 16);
        printf("work RAM: %zu bytes, value %d\n", retro_get_memory_size(RETRO_MEMORY_SYSTEM_RAM), memory && at < retro_get_memory_size(RETRO_MEMORY_SYSTEM_RAM) ? memory[at] : -1);
    }
    retro_unload_game(); retro_deinit();
    return 0;
}
