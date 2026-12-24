// Plays one game on two copies of a core joined by link play, with a made-up slow connection between them.
//   linktest <a.so> <b.so> <rom A> <rom B> <frames> [script A] [script B]
// b.so must be a copy of a.so under another name, so that the two don't share their variables.
// A script is "frame:button,frame:button-frame..." with buttons A B S(tart) E(select) U D L R l r; e.g. "100:S,200:A-400" (held).
// Environment: DELAY=<ms one way> JITTER=<ms> CONNECT=<frame> DROP=<frame> DUMP=<prefix> DUMPEVERY=<n> VERBOSE=1
//   KEY_<name>=<value> sets a core option, FORCEDESYNC=<frame> spoils one console's memory,
//   PEEK=<n> shows the first n bytes of work RAM at the end
#include <dlfcn.h>
#include <chrono>
#include <cstdarg>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <deque>
#include <fstream>
#include <iterator>
#include <string>
#include <thread>
#include <vector>
#include "src/mgba/src/platform/libretro/libretro.h"

using Clock = std::chrono::steady_clock;
struct Message { Clock::time_point due; std::vector<uint8_t> data; };
struct Press { long from, to; int button; };
struct Phone {
    void *lib = nullptr; int id = 0; long shown = 0, stalled = 0; long callFrame = 0;
    retro_netpacket_callback net{}; bool hasNet = false, linked = false;
    std::deque<Message> in; std::vector<Press> script; std::vector<uint8_t> rom;
    std::vector<uint32_t> picture; unsigned w = 0, h = 0; long audio = 0;
    std::string dir;
    template <class T> T fn(const char *n) { return reinterpret_cast<T>(dlsym(lib, n)); }
} phones[2];
static Phone *cur;
static int delayMs = 0, jitterMs = 0;
static retro_pixel_format format = RETRO_PIXEL_FORMAT_0RGB1555;

static void logf(retro_log_level l, const char *f, ...) {
    if (l < (getenv("VERBOSE") ? RETRO_LOG_DEBUG : RETRO_LOG_ERROR)) return;
    va_list a; va_start(a, f); fprintf(stderr, "[%d] ", cur->id); vfprintf(stderr, f, a); va_end(a);
}
static bool env(unsigned cmd, void *d) {
    switch (cmd) {
    case RETRO_ENVIRONMENT_SET_PIXEL_FORMAT: format = *static_cast<retro_pixel_format *>(d); return true;
    case RETRO_ENVIRONMENT_GET_LOG_INTERFACE: static_cast<retro_log_callback *>(d)->log = logf; return true;
    case RETRO_ENVIRONMENT_GET_SYSTEM_DIRECTORY: case RETRO_ENVIRONMENT_GET_SAVE_DIRECTORY: *static_cast<const char **>(d) = "/nonexistent"; return true;
    case RETRO_ENVIRONMENT_GET_INPUT_BITMASKS: return true;
    case RETRO_ENVIRONMENT_GET_VARIABLE: {
        auto *v = static_cast<retro_variable *>(d);
        v->value = getenv((std::string("KEY_") + v->key).c_str());
        return v->value != nullptr;
    }
    case RETRO_ENVIRONMENT_SET_NETPACKET_INTERFACE: cur->net = *static_cast<retro_netpacket_callback *>(d); cur->hasNet = true; return true;
    case RETRO_ENVIRONMENT_SET_MEMORY_MAPS: return true;
    }
    return false;
}
static void video(const void *p, unsigned w, unsigned h, size_t pitch) {
    if (!p) { ++cur->stalled; return; }
    ++cur->shown; cur->w = w; cur->h = h; cur->picture.resize(w * h);
    for (unsigned y = 0; y < h; ++y) for (unsigned x = 0; x < w; ++x) {
        const auto *row = static_cast<const uint8_t *>(p) + y * pitch;
        if (format == RETRO_PIXEL_FORMAT_XRGB8888) cur->picture[y * w + x] = reinterpret_cast<const uint32_t *>(row)[x] & 0xFFFFFF;
        else { unsigned v = reinterpret_cast<const uint16_t *>(row)[x]; cur->picture[y * w + x] = (v >> 11) << 19 | (v >> 5 & 63) << 10 | (v & 31) << 3; }
    }
}
static void sample(int16_t, int16_t) { ++cur->audio; }
static size_t batch(const int16_t *, size_t n) { cur->audio += n; return n; }
static void pollInput() {}
static int16_t input(unsigned port, unsigned dev, unsigned, unsigned id) {
    if (port || dev != RETRO_DEVICE_JOYPAD) return 0;
    int mask = 0;
    for (auto &p : cur->script) if (cur->callFrame >= p.from && cur->callFrame <= p.to) mask |= 1 << p.button;
    return id == RETRO_DEVICE_ID_JOYPAD_MASK ? mask : mask >> id & 1;
}
static void deliver() {
    while (!cur->in.empty() && cur->in.front().due <= Clock::now()) {
        auto m = std::move(cur->in.front()); cur->in.pop_front();
        cur->net.receive(m.data.data(), m.data.size(), !cur->id);
    }
}
static void sendTo(int, const void *buf, size_t len, uint16_t) {
    if (!buf || !len) return;
    auto &q = phones[!cur->id].in;
    auto due = Clock::now() + std::chrono::milliseconds(delayMs + (jitterMs ? rand() % jitterMs : 0));
    if (!q.empty() && q.back().due > due) due = q.back().due; // arrives in order
    auto *p = static_cast<const uint8_t *>(buf);
    q.push_back({due, {p, p + len}});
}
static std::vector<Press> parse(const char *s) {
    std::vector<Press> out; const std::string names = "BYESUDLRAXlr";
    while (s && *s) {
        char *e; Press p; p.from = strtol(s, &e, 10); p.button = names.find(e[1]); s = e + 2;
        p.to = p.from + 5; if (*s == '-') { p.to = strtol(s + 1, &e, 10); s = e; }
        out.push_back(p); if (*s == ',') ++s; else break;
    }
    return out;
}
static void dump(const std::string &prefix, long frame) {
    for (auto &p : phones) {
        std::ofstream o(prefix + std::to_string(frame) + (p.id ? "b" : "a") + ".ppm", std::ios::binary);
        o << "P6\n" << p.w << " " << p.h << "\n255\n";
        for (uint32_t c : p.picture) { char b[3] = {char(c >> 16), char(c >> 8), char(c)}; o.write(b, 3); }
    }
}

int main(int argc, char **argv) {
    if (argc < 6) return 1;
    auto num = [](const char *n, long d) { const char *v = getenv(n); return v ? atol(v) : d; };
    delayMs = num("DELAY", 0); jitterMs = num("JITTER", 0);
    const long frames = atol(argv[5]), connect = num("CONNECT", 60), drop = num("DROP", -1), every = num("DUMPEVERY", 0), spoil = num("FORCEDESYNC", -1);
    const std::string prefix = getenv("DUMP") ? getenv("DUMP") : "";
    auto read = [](const char *f) { std::ifstream i(f, std::ios::binary); return std::vector<uint8_t>(std::istreambuf_iterator<char>(i), {}); };
    for (int i = 0; i < 2; ++i) {
        Phone &p = phones[i]; cur = &p; p.id = i;
        p.lib = dlopen(argv[1 + i], RTLD_NOW | RTLD_LOCAL);
        if (!p.lib) { fprintf(stderr, "%s\n", dlerror()); return 1; }
        p.rom = read(argv[3 + i]); p.script = parse(argc > 6 + i ? argv[6 + i] : "");
        p.fn<void (*)(retro_environment_t)>("retro_set_environment")(env);
        p.fn<void (*)(retro_video_refresh_t)>("retro_set_video_refresh")(video);
        p.fn<void (*)(retro_audio_sample_t)>("retro_set_audio_sample")(sample);
        p.fn<void (*)(retro_audio_sample_batch_t)>("retro_set_audio_sample_batch")(batch);
        p.fn<void (*)(retro_input_poll_t)>("retro_set_input_poll")(pollInput);
        p.fn<void (*)(retro_input_state_t)>("retro_set_input_state")(input);
        p.fn<void (*)()>("retro_init")();
        retro_game_info g{argv[3 + i], p.rom.data(), p.rom.size(), nullptr};
        if (!p.fn<bool (*)(const retro_game_info *)>("retro_load_game")(&g)) { fprintf(stderr, "load failed\n"); return 1; }
    }
    if (!phones[0].hasNet) { fprintf(stderr, "this core has no link play\n"); return 1; }
    const bool paced = delayMs || jitterMs || getenv("PACED");
    const auto start = Clock::now();
    double busy = 0; int lastStatus = -1;
    for (long f = 0; f < frames; ++f) {
        for (Phone &p : phones) {
            cur = &p; p.callFrame = f;
            auto status = p.fn<int (*)()>("emberdeck_link_status");
            if (f == connect) {
                if (memcmp(argv[3], argv[4], strlen(argv[3]) + 1) && !getenv("NOPARTNER"))
                    p.fn<void (*)(const void *, size_t)>("emberdeck_link_partner_game")(phones[!p.id].rom.data(), phones[!p.id].rom.size());
                p.net.start(p.id, sendTo, deliver); p.net.connected(!p.id); p.linked = true;
            }
            if (f == drop) { p.net.disconnected(!p.id); p.net.stop(); p.linked = false; }
            if (f == spoil && p.id == 0) static_cast<uint8_t *>(p.fn<void *(*)(unsigned)>("retro_get_memory_data")(RETRO_MEMORY_SYSTEM_RAM))[0x100] ^= 0x55;
            if (p.linked) deliver();
            auto t = Clock::now();
            p.fn<void (*)()>("retro_run")();
            busy += std::chrono::duration<double>(Clock::now() - t).count();
            if (status && p.id == 0 && status() != lastStatus) printf("frame %ld: status %d\n", f, lastStatus = status());
        }
        if (every && f % every == 0) dump(prefix, f);
        if (paced) std::this_thread::sleep_until(start + std::chrono::microseconds(16743) * (f + 1));
    }
    for (Phone &p : phones) {
        cur = &p;
        printf("phone %d: %ld pictures, %ld stalls, delay %d, resyncs %d, status %d, %ld sound samples\n", p.id, p.shown, p.stalled,
               p.fn<int (*)()>("emberdeck_link_delay")(), p.fn<int (*)()>("emberdeck_link_resyncs")(), p.fn<int (*)()>("emberdeck_link_status")(), p.audio);
    }
    if (long n = num("PEEK", 0)) for (Phone &p : phones) { // the start of each console's work RAM
        auto *m = static_cast<uint8_t *>(p.fn<void *(*)(unsigned)>("retro_get_memory_data")(RETRO_MEMORY_SYSTEM_RAM));
        printf("memory %d:", p.id); for (long i = 0; i < n; ++i) printf(" %02x", m[i]); printf("\n");
    }
    printf("%.2f ms per frame and phone\n", busy * 1000 / frames / 2);
    if (every) dump(prefix, frames);
    for (Phone &p : phones) { cur = &p; if (p.linked) p.net.stop(); p.fn<void (*)()>("retro_unload_game")(); p.fn<void (*)()>("retro_deinit")(); }
}
