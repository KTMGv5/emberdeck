#include "libretro_host.h"
#include "microphone.h"
#include "camera.h"
#include "achievements.h"
#include "gl_renderer.h"
#include "netpacket_bridge.h"
#include "vulkan_renderer.h"

#include <android/log.h>
#include <dlfcn.h>
#include <cmath>
#include <cstdarg>
#include <cstdio>
#include <cstring>
#include <fstream>
#include <sstream>
#include <vector>
#include <algorithm>

#define LOG_TAG "Emberdeck-Host"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

LibretroHost gHost;

LibretroHost::LibretroHost() : renderer_(std::make_unique<GLRenderer>(picture_)) {
    for (int p = 0; p < kMaxPorts; ++p) {
        buttonMasks_[p].store(0);
        for (int idx = 0; idx < 2; ++idx) {
            analogAxes_[p][idx][0].store(0);
            analogAxes_[p][idx][1].store(0);
        }
    }
}

LibretroHost::~LibretroHost() {
    unload();
}

void LibretroHost::setupDefaultOptions() {
    std::lock_guard<std::mutex> lock(optionsMutex_);
    coreOptions_.clear();
    declaredOptions_.clear();
    // Sensible Android hardware OpenGL ES defaults across cores
    // melonDS DS
    coreOptions_["melonds_render_mode"] = "software";
    coreOptions_["melonds_opengl_better_polygons"] = "disabled"; // warps floor textures in some games
    coreOptions_["melonds_touch_mode"] = "touch";
    coreOptions_["melonds_show_cursor"] = "disabled";
    coreOptions_["melonds_mic_input"] = "blow"; // while its button is held, unless the player lets us use the real microphone
    coreOptions_["melonds_number_of_screen_layouts"] = "1"; // the app has its own choice
    coreOptions_["melonds_homebrew_sync_sdcard_to_host"] = "enabled"; // as files, so that they can be backed up
    // Dolphin (Wii / GameCube)
    coreOptions_["dolphin_renderer"] = "Hardware";
    coreOptions_["dolphin_efb_scale"] = "1";
    coreOptions_["dolphin_shader_compilation_mode"] = "0";
    coreOptions_["dolphin_wait_for_shaders"] = "disabled";
    coreOptions_["dolphin_osd_enabled"] = "disabled"; // its messages cover the picture
    coreOptions_["dolphin_ir_mode"] = "2"; // the Wii pointer follows touches on the picture
    // mGBA (GBA)
    coreOptions_["mgba_idle_optimization"] = "Remove Known";
    // ParaLLEl N64: only the renderers whose licence lets us share them are built in
    coreOptions_["parallel-n64-gfxplugin"] = "glide64";
    coreOptions_["parallel-n64-glide64-API"] = "opengl";
    coreOptions_["parallel-n64-alt-map"] = "enabled"; // or the C buttons only work while R2 is held
    coreOptions_["parallel-n64-pak1"] = "memory"; // some games save only there
    // Beetle VB: the right stick is the right D-pad
    coreOptions_["vb_right_analog_to_digital"] = "enabled";
    // PokeMini: we have filters of our own
    coreOptions_["pokemini_lcdfilter"] = "none";
    coreOptions_["pokemini_video_scale"] = "1x";
    // Azahar and Citra (3DS)
    coreOptions_["citra_graphics_api"] = renderer_->preferredContext() == RETRO_HW_CONTEXT_VULKAN ? "Vulkan" : "OpenGL";
    coreOptions_["citra_touch_touchscreen"] = "enabled";
    coreOptions_["citra_input_type"] = "frontend"; // the phone's microphone
    coreOptions_["citra_large_screen_proportion"] = "2.50";
    for (const auto &[key, value] : optionOverrides_) coreOptions_[key] = value;
}

bool LibretroHost::resolveSymbols() {
#define LOAD_SYM(field, name) \
    field = reinterpret_cast<decltype(field)>(dlsym(dlHandle_, name)); \
    if (!field) { \
        lastError_ = std::string("Missing libretro symbol: ") + name; \
        LOGE("%s", lastError_.c_str()); \
        return false; \
    }

    LOAD_SYM(fn_set_environment_, "retro_set_environment");
    LOAD_SYM(fn_set_video_refresh_, "retro_set_video_refresh");
    LOAD_SYM(fn_set_audio_sample_, "retro_set_audio_sample");
    LOAD_SYM(fn_set_audio_sample_batch_, "retro_set_audio_sample_batch");
    LOAD_SYM(fn_set_input_poll_, "retro_set_input_poll");
    LOAD_SYM(fn_set_input_state_, "retro_set_input_state");
    LOAD_SYM(fn_init_, "retro_init");
    LOAD_SYM(fn_deinit_, "retro_deinit");
    LOAD_SYM(fn_api_version_, "retro_api_version");
    LOAD_SYM(fn_get_system_info_, "retro_get_system_info");
    LOAD_SYM(fn_get_system_av_info_, "retro_get_system_av_info");
    LOAD_SYM(fn_set_controller_port_device_, "retro_set_controller_port_device");
    LOAD_SYM(fn_reset_, "retro_reset");
    LOAD_SYM(fn_cheat_reset_, "retro_cheat_reset");
    LOAD_SYM(fn_cheat_set_, "retro_cheat_set");
    LOAD_SYM(fn_run_, "retro_run");
    LOAD_SYM(fn_serialize_size_, "retro_serialize_size");
    LOAD_SYM(fn_serialize_, "retro_serialize");
    LOAD_SYM(fn_unserialize_, "retro_unserialize");
    LOAD_SYM(fn_load_game_, "retro_load_game");
    LOAD_SYM(fn_unload_game_, "retro_unload_game");
    LOAD_SYM(fn_get_memory_data_, "retro_get_memory_data");
    LOAD_SYM(fn_get_memory_size_, "retro_get_memory_size");

#undef LOAD_SYM
    return true;
}

bool LibretroHost::loadCoreAndGame(
    const std::string &corePath,
    const std::string &romPath,
    const std::string &systemDir,
    const std::string &saveDir,
    bool preferHwGl
) {
    Renderer::CoreScope core(*renderer_);
    unload();

    corePath_ = corePath;
    if (const std::string other = Bench::property("debug.emberdeck.core"); !other.empty()) corePath_ = other;
    systemDir_ = systemDir;
    saveDir_ = saveDir;
    preferHwGl_ = preferHwGl;
    hwRenderRequested_ = false;
    hwContextReady_ = false;
    hwCb_ = {};
    lastError_.clear();
    lastMessage_.clear();
    ended_.store(false);
    motionWanted_ = 0;

    setupDefaultOptions();
    // Aim that puts the Wii pointer under the finger, measured in Super Mario Galaxy. Discs run in
    // widescreen, where the same angle covers more of the picture than in 4:3 homebrew.
    const std::string ext = romPath.substr(std::min(romPath.rfind('.'), romPath.size()));
    const bool homebrew = ext == ".dol" || ext == ".elf";
    coreOptions_["dolphin_ir_offset"] = "13";
    coreOptions_["dolphin_ir_yaw"] = homebrew ? "25" : "19";
    coreOptions_["dolphin_ir_pitch"] = "19";
    bench_.start(saveDir, [this](const std::string &key, const std::string &value) {
        LOGI("Bench option %s=%s", key.c_str(), value.c_str());
        coreOptions_[key] = value;
    });

    dlHandle_ = dlopen(corePath_.c_str(), RTLD_LAZY | RTLD_LOCAL);
    if (!dlHandle_) {
        const char *err = dlerror();
        lastError_ = err ? err : "dlopen failed";
        LOGE("dlopen(%s) failed: %s", corePath_.c_str(), lastError_.c_str());
        return false;
    }

    if (!resolveSymbols()) {
        unload();
        return false;
    }

    fn_set_environment_(&LibretroHost::cbEnvironment);
    fn_init_(); // before the other callbacks, which some cores hand to objects made here
    fn_set_video_refresh_(&LibretroHost::cbVideoRefresh);
    fn_set_audio_sample_(&LibretroHost::cbAudioSample);
    fn_set_audio_sample_batch_(&LibretroHost::cbAudioSampleBatch);
    fn_set_input_poll_(&LibretroHost::cbInputPoll);
    fn_set_input_state_(&LibretroHost::cbInputState);

    coreLoaded_.store(true);
    fn_link_status_ = reinterpret_cast<int (*)()>(dlsym(dlHandle_, "emberdeck_link_status"));
    fn_room_join_ = reinterpret_cast<decltype(fn_room_join_)>(dlsym(dlHandle_, "emberdeck_room_join"));
    fn_room_leave_ = reinterpret_cast<decltype(fn_room_leave_)>(dlsym(dlHandle_, "emberdeck_room_leave"));
    fn_room_status_ = reinterpret_cast<decltype(fn_room_status_)>(dlsym(dlHandle_, "emberdeck_room_status"));
    fn_mii_request_ = reinterpret_cast<decltype(fn_mii_request_)>(dlsym(dlHandle_, "emberdeck_mii_request"));
    fn_mii_answer_ = reinterpret_cast<decltype(fn_mii_answer_)>(dlsym(dlHandle_, "emberdeck_mii_answer"));
    fn_link_delay_ = reinterpret_cast<int (*)()>(dlsym(dlHandle_, "emberdeck_link_delay"));
    fn_link_partner_game_ = reinterpret_cast<void (*)(const void *, size_t)>(dlsym(dlHandle_, "emberdeck_link_partner_game"));

    memset(&sysInfo_, 0, sizeof(sysInfo_));
    fn_get_system_info_(&sysInfo_);
    coreName_ = sysInfo_.library_name ? sysInfo_.library_name : "Libretro Core";
    LOGI("Loaded core: %s %s (need_fullpath=%d)",
         coreName_.c_str(),
         sysInfo_.library_version ? sysInfo_.library_version : "",
         sysInfo_.need_fullpath);

    // Prepare game info
    std::vector<uint8_t> romData;
    retro_game_info gameInfo{};
    gameInfo.path = romPath.c_str();

    if (!sysInfo_.need_fullpath) {
        std::ifstream ifs(romPath, std::ios::binary | std::ios::ate);
        if (!ifs.is_open()) {
            lastError_ = "Failed to open ROM file: " + romPath;
            LOGE("%s", lastError_.c_str());
            unload();
            return false;
        }
        std::streamsize sz = ifs.tellg();
        if (sz <= 0) {
            lastError_ = "ROM file is empty";
            unload();
            return false;
        }
        ifs.seekg(0, std::ios::beg);
        romData.resize(static_cast<size_t>(sz));
        if (!ifs.read(reinterpret_cast<char *>(romData.data()), sz)) {
            lastError_ = "Failed to read ROM file";
            unload();
            return false;
        }
        gameInfo.data = romData.data();
        gameInfo.size = romData.size();
    }

    // The DS's and DSi's own menus start without a game, see DsHome.kt
    const bool homeScreen = ext == ".dshome" || ext == ".dsihome";
    if (!fn_load_game_(homeScreen ? nullptr : &gameInfo)) {
        if (homeScreen && !lastMessage_.empty()) lastError_ = lastMessage_; // which of the player's files is wrong
        if (lastError_.empty()) lastError_ = "Core rejected ROM file (missing BIOS or unsupported format?)";
        LOGE("%s", lastError_.c_str());
        unload();
        return false;
    }

    memset(&avInfo_, 0, sizeof(avInfo_));
    fn_get_system_av_info_(&avInfo_);
    renderer_->setAspectRatio(avInfo_.geometry.aspect_ratio > 0.1f
        ? avInfo_.geometry.aspect_ratio
        : static_cast<float>(avInfo_.geometry.base_width) /
              std::max(1u, avInfo_.geometry.base_height));

    LOGI("Game loaded: %ux%u (max %ux%u) @ %.2f fps, %.0f Hz audio, hw=%d",
         avInfo_.geometry.base_width, avInfo_.geometry.base_height,
         avInfo_.geometry.max_width, avInfo_.geometry.max_height,
         avInfo_.timing.fps, avInfo_.timing.sample_rate, hwRenderRequested_);

    audio_.start(avInfo_.timing.sample_rate);
    hasLastFrameTime_ = false;
    frameAccumulatorSec_ = 0.0;
    gameLoaded_.store(true);

    if (rendererReady_ && hwRenderRequested_) {
        if (!ensureCoreTarget()) {
            lastError_ = "The graphics for this core couldn't be set up";
            unload();
            return false;
        }
        notifyHwContextReset();
    }
    if (ended_.load()) {
        if (lastError_.empty()) lastError_ = "The core gave up on this game";
        unload();
        return false;
    }
    // A core may have been refused OpenGL and draw by itself instead, as coarsely as the console did
    if (!hwRenderRequested_) picture_.pictureScale = 1;
    lastError_.clear();

    return true;
}

void LibretroHost::unload() {
    Renderer::CoreScope core(*renderer_);
    gAchievements.stop();
    gNetpacketBridge.clearCoreInterface();
    audio_.stop();
    hasLastFrameTime_ = false;
    frameAccumulatorSec_ = 0.0;
    fastForward_.store(false);
    rewindRequested_.store(false);
    rewinding_ = false;
    rewindCounter_ = 0;
    rewind_.clear();
    rewindTooBig_ = false;

    renderer_->letGoOfCoreFrame();
    if (hwContextReady_ && hwCb_.context_destroy && rendererReady_) {
        hwCb_.context_destroy();
        hwContextReady_ = false;
    }

    if (gameLoaded_.exchange(false) && fn_unload_game_) {
        fn_unload_game_();
    }
    if (coreLoaded_.exchange(false) && fn_deinit_) {
        fn_deinit_();
    }

    renderer_->destroyCoreTarget();

    if (dlHandle_) {
        dlclose(dlHandle_);
        dlHandle_ = nullptr;
    }

    discs_ = {};
    for (auto &light : lights_) light.store(0);
    following_.store(0);
    sending_.store(false);
    fn_set_environment_ = nullptr;
    fn_set_video_refresh_ = nullptr;
    fn_set_audio_sample_ = nullptr;
    fn_set_audio_sample_batch_ = nullptr;
    fn_set_input_poll_ = nullptr;
    fn_set_input_state_ = nullptr;
    fn_init_ = nullptr;
    fn_deinit_ = nullptr;
    fn_api_version_ = nullptr;
    fn_get_system_info_ = nullptr;
    fn_get_system_av_info_ = nullptr;
    fn_set_controller_port_device_ = nullptr;
    fn_reset_ = nullptr;
    fn_cheat_reset_ = nullptr;
    fn_cheat_set_ = nullptr;
    fn_run_ = nullptr;
    fn_serialize_size_ = nullptr;
    fn_serialize_ = nullptr;
    fn_unserialize_ = nullptr;
    fn_load_game_ = nullptr;
    fn_unload_game_ = nullptr;
    fn_get_memory_data_ = nullptr;
    fn_get_memory_size_ = nullptr;
    fn_link_status_ = nullptr;
    fn_link_delay_ = nullptr;
    fn_room_join_ = nullptr;
    fn_room_leave_ = nullptr;
    fn_room_status_ = nullptr;
    inRoom_ = false;
    fn_link_partner_game_ = nullptr;
    linkPartner_ = {};
}

template <typename T>
T &LibretroHost::use() {
    if (auto *same = dynamic_cast<T *>(renderer_.get())) return *same;
    auto made = std::make_unique<T>(picture_);
    T &now = *made;
    renderer_ = std::move(made);
    rendererReady_ = false;
    return now;
}

bool LibretroHost::setVulkanWindow(ANativeWindow *window) {
    auto &vulkan = use<VulkanRenderer>();
    if (!rendererReady_ && window) rendererReady_ = vulkan.init();
    return vulkan.setWindow(window) && rendererReady_;
}

void LibretroHost::setVulkanTv(ANativeWindow *window, int width, int height) {
    auto *vulkan = dynamic_cast<VulkanRenderer *>(renderer_.get());
    if (vulkan && rendererReady_) vulkan->setTvWindow(window, width, height);
    else if (window) ANativeWindow_release(window);
}

bool LibretroHost::initGL() {
    rendererReady_ = use<GLRenderer>().init();
    hwContextReady_ = false; // this is a new context, and all the core had in an old one is gone
    if (rendererReady_ && gameLoaded_.load() && hwRenderRequested_) {
        ensureCoreTarget();
        notifyHwContextReset();
    }
    return rendererReady_;
}

void LibretroHost::resizeGL(int width, int height) {
    renderer_->resize(width, height);
}

bool LibretroHost::ensureCoreTarget() {
    if (!hwRenderRequested_ || !rendererReady_) return false;
    unsigned w = avInfo_.geometry.max_width > 0 ? avInfo_.geometry.max_width : 1280;
    unsigned h = avInfo_.geometry.max_height > 0 ? avInfo_.geometry.max_height : 1056;
    return renderer_->setupCoreTarget(w, h, hwCb_);
}

void LibretroHost::notifyHwContextReset() {
    Renderer::CoreScope core(*renderer_);
    if (hwRenderRequested_ && hwCb_.context_reset && !hwContextReady_) {
        hwCb_.context_reset();
        hwContextReady_ = true;
        LOGI("Told the core that its graphics are ready");
    }
}

bool LibretroHost::canRewind() {
    Renderer::CoreScope core(*renderer_);
    if (!gameLoaded_.load() || !fn_serialize_size_ || isLinked()) return false;
    // Asking a 3D core for its state size is not free: Dolphin pauses the game and flushes its
    // GPU caches to measure it, many times a second. Their states never fit anyway.
    if (hwRenderRequested_ || rewindTooBig_) return false;
    const size_t sz = fn_serialize_size_();
    if (sz > kMaxRewindStateBytes) {
        rewindTooBig_ = true; // don't ask again for this game
        LOGI("Rewind off: save state is %zu bytes", sz);
    }
    return sz > 0 && !rewindTooBig_;
}

void LibretroHost::setRewinding(bool enabled) {
    rewindRequested_.store(enabled);
}

void LibretroHost::runCoreFrame() {
    if (ended_.load()) return;
    lastMessage_.clear(); // only what it says as it ends is about that
    const auto start = std::chrono::steady_clock::now();
    if (bench_.on()) bench_.time(fn_run_);
    else fn_run_();
    const auto took = std::chrono::duration_cast<std::chrono::microseconds>(std::chrono::steady_clock::now() - start).count();
    pace_.frames.fetch_add(1, std::memory_order_relaxed);
    pace_.spent.fetch_add(took, std::memory_order_relaxed);
    if (took > pace_.worst.load(std::memory_order_relaxed)) pace_.worst.store(took, std::memory_order_relaxed);
    if (took * getFps() > 1e6) pace_.late.fetch_add(1, std::memory_order_relaxed);
    gAchievements.frame();
    if (++rewindCounter_ < kRewindInterval) return;
    rewindCounter_ = 0;
    if (!canRewind()) return;
    rewindScratch_.resize(fn_serialize_size_());
    if (fn_serialize_(rewindScratch_.data(), rewindScratch_.size())) rewind_.push(rewindScratch_);
}

void LibretroHost::runRewindStep() {
    const auto now = std::chrono::steady_clock::now();
    if (hasLastFrameTime_ &&
        std::chrono::duration<double>(now - lastFrameTime_).count() < kRewindStepSec * 0.9) {
        return;
    }
    lastFrameTime_ = now;
    hasLastFrameTime_ = true;
    if (!rewind_.stepBack(rewindScratch_)) return; // start of history: hold the oldest frame
    if (fn_unserialize_(rewindScratch_.data(), rewindScratch_.size())) {
        fn_run_(); // redraws the picture; its audio is dropped while rewinding_
    }
}

void LibretroHost::runFrame() {
    if (!gameLoaded_.load() || !fn_run_ || ended_.load()) return;
    Renderer::CoreScope core(*renderer_);
    gNetpacketBridge.poll();
    inRoom_ = roomStatus() == 1 || roomStatus() == 2;

    const bool wantRewind = rewindRequested_.load() && !isLinked() &&
                            (rewinding_ || canRewind());
    if (wantRewind != rewinding_) {
        rewinding_ = wantRewind;
        hasLastFrameTime_ = false;
        frameAccumulatorSec_ = 0.0;
        if (!wantRewind) {
            audio_.flush();
            gAchievements.forgetProgress();
        }
    }
    if (rewinding_) {
        runRewindStep();
        return;
    }

    if (bench_.uncapped()) {
        const auto start = std::chrono::steady_clock::now();
        while (std::chrono::steady_clock::now() - start < std::chrono::milliseconds(200)) runCoreFrame();
        return;
    }

    // Two linked phones have to stay in step. While one sends the game to the other, the one that gets it keeps up by itself.
    const bool sending = isLinked() && sending_.load();
    const double speed = isLinked() ? (sending ? kSendingSpeed : 1.0) : (fastForward_.load() ? fastSpeed_ : gameSpeed_).load();
    const bool pulledAlong = isLinked() && following_.load() > 0 && linkedPace_ > 1.25;
    audio_.setSpeed(pulledAlong ? kSendingSpeed : speed > 0.0 ? speed : 4.0);
    const auto now = std::chrono::steady_clock::now();
    if (speed <= 0.0) { // as many as fit before the next picture
        hasLastFrameTime_ = false;
        frameAccumulatorSec_ = 0.0;
        do runCoreFrame(); while (std::chrono::steady_clock::now() - now < std::chrono::milliseconds(12));
        return;
    }
    if (!hasLastFrameTime_) {
        lastFrameTime_ = now;
        hasLastFrameTime_ = true;
        runCoreFrame();
        return;
    }

    double dt = std::chrono::duration<double>(now - lastFrameTime_).count();
    lastFrameTime_ = now;
    dt = std::clamp(dt, 0.0, 0.1);
    frameAccumulatorSec_ += dt;

    const bool linked = isLinked();
    // A console that follows another one's clock can't get past it. So it starts each frame as soon as the last one is
    // on its way to the screen, not with the next refresh, and its answers are there before the other one needs them.
    // It may only be one frame early, as nothing holds it while the game's radio is off.
    const bool follows = linked && following_.load() > 0;
    const double step = 1.0 / (getFps() * speed * (follows ? 1.05 : 1.0));
    const double due = follows ? 0.0 : step;
    int framesToRun = 0;
    int most = speed > 1.0 ? static_cast<int>(std::ceil(speed)) + 1 : 2;
    // A linked console that is late has mostly waited for another one. Two frames at once would show only the second,
    // which then has to wait again, so half of the pictures would be lost from then on. Drawing that is too slow is
    // the only reason to catch up.
    if (sending) most = 2;
    else if (linked && (follows || waitedLong_ || dt < step * 1.5)) most = 1;
    waitedLong_ = false;
    while (frameAccumulatorSec_ >= due && framesToRun < most) {
        const auto before = std::chrono::steady_clock::now();
        // A game that can't go that fast should still show pictures
        if (framesToRun > 1 && before - now > std::chrono::milliseconds(25)) break;
        runCoreFrame();
        frameAccumulatorSec_ -= step;
        ++framesToRun;
        if (std::chrono::duration<double>(std::chrono::steady_clock::now() - before).count() > step * 0.5) {
            waitedLong_ = true;
            // There is no hurry to show a loading screen, but it has to stay alive
            if (linked && (!sending || std::chrono::steady_clock::now() - now > std::chrono::milliseconds(10))) break;
        }
    }
    // One that is nearly a frame behind what the other console has sent answers too late, and that one then waits.
    // All it needs is here already, so this is quick.
    while (follows && framesToRun > 0 && framesToRun < 4 && following_.load() > kBehindTooFar) {
        runCoreFrame();
        ++framesToRun;
    }
    if (follows && dt > 0.0) linkedPace_ += (std::min(framesToRun / (getFps() * dt), 3.0) - linkedPace_) * std::min(dt * 2.0, 1.0);
    else linkedPace_ = 1.0;
    // Nobody has seen the ones before the last
    if (linked && !sending && framesToRun > 1) pace_.late.fetch_add(framesToRun - 1, std::memory_order_relaxed);
    // What was lost by waiting stays lost, as hurrying would only make the others wait
    if (linked && frameAccumulatorSec_ > step) frameAccumulatorSec_ = follows ? step : step * 0.5;
    // Prevent runaway catch-up bursts after hitches or app pauses
    if (frameAccumulatorSec_ > step * 2.0) {
        frameAccumulatorSec_ = step;
    }
}

void LibretroHost::renderFrameAlone(int width, int height) {
    renderer_->renderAlone(width, height);
}

void LibretroHost::renderFrame() {
    if (!rendererReady_) return;
    renderer_->render();
}

void LibretroHost::destroyGL() {
    if (hwContextReady_ && hwCb_.context_destroy) {
        Renderer::CoreScope core(*renderer_);
        hwCb_.context_destroy();
        hwContextReady_ = false;
    }
    renderer_->destroy();
    rendererReady_ = false;
}

void LibretroHost::reset() {
    Renderer::CoreScope core(*renderer_);
    if (!gameLoaded_.load() || !fn_reset_) return;
    renderer_->letGoOfCoreFrame();
    fn_reset_();
    gAchievements.consoleReset();
}

void LibretroHost::startAchievements(const std::string &user, const std::string &token, const std::string &romPath,
                                     unsigned console, const std::string &server) {
    if (gameLoaded_.load()) gAchievements.start(user, token, romPath, console, server, fn_get_memory_data_, fn_get_memory_size_);
}

void LibretroHost::setCheats(const std::vector<std::string> &codes) {
    Renderer::CoreScope core(*renderer_);
    if (!gameLoaded_.load()) return;
    fn_cheat_reset_();
    for (size_t i = 0; i < codes.size(); ++i) fn_cheat_set_(static_cast<unsigned>(i), true, codes[i].c_str());
}

void LibretroHost::setCoreOption(const std::string &key, const std::string &value, bool live) {
    std::lock_guard<std::mutex> lock(optionsMutex_);
    optionOverrides_[key] = value;
    if (live && gameLoaded_.load()) {
        coreOptions_[key] = value;
        varsUpdated_.store(true);
    }
}

void LibretroHost::setControllerDevice(unsigned device) {
    if (!gameLoaded_.load() || !fn_set_controller_port_device_) return;
    Renderer::CoreScope core(*renderer_);
    fn_set_controller_port_device_(0, device);
    for (unsigned port = 1; port < kMaxPorts; ++port) fn_set_controller_port_device_(port, RETRO_DEVICE_NONE);
    LOGI("Controller in port 1: device 0x%x", device);
}

void LibretroHost::setButtonState(int port, int id, bool pressed) {
    if (port < 0 || port >= kMaxPorts || id < 0 || id >= 16) return;
    uint32_t bit = (1u << id);
    uint32_t cur = buttonMasks_[port].load(std::memory_order_relaxed);
    if (pressed) cur |= bit;
    else cur &= ~bit;
    buttonMasks_[port].store(cur, std::memory_order_relaxed);
}

void LibretroHost::setAnalogState(int port, int index, int axisId, int16_t value) {
    if (port < 0 || port >= kMaxPorts || index < 0 || index > 1 || axisId < 0 || axisId > 1) return;
    analogAxes_[port][index][axisId].store(value, std::memory_order_relaxed);
}

void LibretroHost::setPointerState(int16_t x, int16_t y, bool pressed) {
    pointerX_.store(x, std::memory_order_relaxed);
    pointerY_.store(y, std::memory_order_relaxed);
    pointerPressed_.store(pressed, std::memory_order_relaxed);
}

void LibretroHost::setShaderMode(int mode) {
    picture_.shaderMode = static_cast<ShaderMode>(std::clamp(mode, 0, 5));
}

void LibretroHost::setFastForward(bool enabled) {
    bool wasEnabled = fastForward_.exchange(enabled);
    if (wasEnabled && !enabled) {
        audio_.flush();
        hasLastFrameTime_ = false;
        frameAccumulatorSec_ = 0.0;
    }
}

bool LibretroHost::changeDisc(const std::string &path) {
    if (!hasDiscs() || !gameLoaded_.load()) return false;
    Renderer::CoreScope core(*renderer_);
    if (!discs_.get_eject_state() && !discs_.set_eject_state(true)) return false;
    retro_game_info disc{};
    disc.path = path.c_str();
    const bool ok = discs_.add_image_index() && discs_.replace_image_index(discs_.get_num_images() - 1, &disc) &&
                    discs_.set_image_index(discs_.get_num_images() - 1);
    // Closes the lid even if that went wrong, with the old disc still in
    return discs_.set_eject_state(false) && ok;
}

void LibretroHost::setSpeeds(double game, double fast) {
    gameSpeed_.store(std::clamp(game, 0.1, 4.0));
    fastSpeed_.store(std::clamp(fast, 0.0, 10.0));
}

std::array<int64_t, 4> LibretroHost::takePace() {
    return {pace_.frames.exchange(0), pace_.spent.exchange(0), pace_.worst.exchange(0), pace_.late.exchange(0)};
}

void LibretroHost::setMuted(bool muted) {
    audio_.setMuted(muted);
}

bool LibretroHost::saveState(const std::string &path) {
    Renderer::CoreScope core(*renderer_);
    if (!gameLoaded_.load() || !fn_serialize_size_ || !fn_serialize_) return false;
    size_t sz = fn_serialize_size_();
    if (sz == 0) return false;
    std::vector<uint8_t> buf(sz);
    if (!fn_serialize_(buf.data(), sz)) return false;
    // Write to a temp file first so an interrupted save never destroys the previous one
    const std::string tmpPath = path + ".tmp";
    std::ofstream ofs(tmpPath, std::ios::binary | std::ios::trunc);
    if (!ofs.is_open()) return false;
    ofs.write(reinterpret_cast<const char *>(buf.data()), static_cast<std::streamsize>(sz));
    ofs.close();
    if (!ofs.good() || std::rename(tmpPath.c_str(), path.c_str()) != 0) {
        std::remove(tmpPath.c_str());
        return false;
    }
    return true;
}

bool LibretroHost::loadState(const std::string &path) {
    Renderer::CoreScope core(*renderer_);
    if (!gameLoaded_.load() || !fn_unserialize_) return false;
    std::ifstream ifs(path, std::ios::binary | std::ios::ate);
    if (!ifs.is_open()) return false;
    std::streamsize sz = ifs.tellg();
    if (sz <= 0) return false;
    ifs.seekg(0, std::ios::beg);
    std::vector<uint8_t> buf(static_cast<size_t>(sz));
    if (!ifs.read(reinterpret_cast<char *>(buf.data()), sz)) return false;
    gAchievements.forgetProgress();
    renderer_->letGoOfCoreFrame();
    return fn_unserialize_(buf.data(), buf.size());
}

static bool hasContent(const std::string &path, const void *data, size_t size) {
    std::ifstream file(path, std::ios::binary | std::ios::ate);
    if (!file || file.tellg() != static_cast<std::streamoff>(size)) return false;
    std::vector<char> now(size);
    file.seekg(0);
    return file.read(now.data(), static_cast<std::streamsize>(size)) && memcmp(now.data(), data, size) == 0;
}

/**
 * Goes through a temporary file, so that a crash can't leave half a save. A file that is right already
 * keeps its time, which tells whether a save or a state is newer.
 */
static bool writeFile(const std::string &path, const void *data, size_t size) {
    if (hasContent(path, data, size)) return true;
    const std::string tmpPath = path + ".tmp";
    std::ofstream ofs(tmpPath, std::ios::binary | std::ios::trunc);
    ofs.write(static_cast<const char *>(data), static_cast<std::streamsize>(size));
    ofs.close();
    if (!ofs || std::rename(tmpPath.c_str(), path.c_str()) != 0) {
        std::remove(tmpPath.c_str());
        LOGE("Writing %s failed", path.c_str());
        return false;
    }
    return true;
}

bool LibretroHost::saveSRAM(const std::string &path) {
    if (!gameLoaded_.load() || !fn_get_memory_data_ || !fn_get_memory_size_) return false;
    const size_t clockSize = fn_get_memory_size_(RETRO_MEMORY_RTC);
    const void *clock = fn_get_memory_data_(RETRO_MEMORY_RTC);
    if (clock && clockSize) writeFile(clockPath(path), clock, clockSize);

    const size_t sz = fn_get_memory_size_(RETRO_MEMORY_SAVE_RAM);
    const void *ptr = fn_get_memory_data_(RETRO_MEMORY_SAVE_RAM);
    if (!ptr || sz == 0) {
        LOGI("saveSRAM skipped: no SRAM exposed by core");
        return false;
    }
    if (!writeFile(path, ptr, sz)) return false;
    LOGI("Saved SRAM (%zu bytes) -> %s", sz, path.c_str());
    return true;
}

bool LibretroHost::loadSRAM(const std::string &path) {
    if (!gameLoaded_.load() || !fn_get_memory_data_ || !fn_get_memory_size_) return false;
    const auto clockSize = static_cast<std::streamsize>(fn_get_memory_size_(RETRO_MEMORY_RTC));
    if (void *clock = fn_get_memory_data_(RETRO_MEMORY_RTC); clock && clockSize) {
        std::ifstream file(clockPath(path), std::ios::binary | std::ios::ate);
        if (file && file.tellg() == clockSize) {
            file.seekg(0);
            file.read(static_cast<char *>(clock), clockSize);
            LOGI("Loaded the cartridge clock");
        }
    }

    size_t sz = fn_get_memory_size_(RETRO_MEMORY_SAVE_RAM);
    void *ptr = fn_get_memory_data_(RETRO_MEMORY_SAVE_RAM);
    if (!ptr || sz == 0) return false;
    std::ifstream ifs(path, std::ios::binary | std::ios::ate);
    if (!ifs.is_open()) {
        LOGI("No existing SRAM file at %s", path.c_str());
        return false;
    }
    std::streamsize fsz = ifs.tellg();
    if (fsz <= 0) return false;
    ifs.seekg(0, std::ios::beg);
    const std::streamsize toRead = std::min<std::streamsize>(fsz, static_cast<std::streamsize>(sz));
    ifs.read(static_cast<char *>(ptr), toRead);
    LOGI("Loaded SRAM (%lld bytes) <- %s", static_cast<long long>(toRead), path.c_str());
    return true;
}

int LibretroHost::linkStatus() { return fn_link_status_ ? fn_link_status_() : -1; }

int LibretroHost::roomStatus() { return fn_room_status_ ? fn_room_status_() : -1; }

const char *LibretroHost::miiRequest() { return fn_mii_request_ && fn_mii_answer_ && gameLoaded_.load() ? fn_mii_request_() : nullptr; }

void LibretroHost::answerMii(const void *data, size_t size) {
    if (fn_mii_answer_ && gameLoaded_.load()) fn_mii_answer_(data, size);
}

void LibretroHost::joinRoom(const std::string &name, const std::string &host, unsigned port, const std::string &password) {
    if (!fn_room_join_ || !gameLoaded_.load()) return;
    fn_room_join_(name.c_str(), host.c_str(), port, password.c_str());
    inRoom_ = true;
}

void LibretroHost::leaveRoom() {
    if (fn_room_leave_) fn_room_leave_();
    inRoom_ = false;
}

int LibretroHost::linkDelay() { return fn_link_delay_ ? fn_link_delay_() : 0; }

bool LibretroHost::setLinkPartnerGame(const std::string &path) {
    if (!fn_link_partner_game_) return true;
    fn_link_partner_game_(nullptr, 0);
    linkPartner_ = {};
    if (path.empty()) return true;
    std::ifstream file(path, std::ios::binary | std::ios::ate);
    const std::streamsize size = file.is_open() ? static_cast<std::streamsize>(file.tellg()) : 0;
    if (size <= 0) return false;
    linkPartner_.resize(static_cast<size_t>(size));
    file.seekg(0);
    if (!file.read(reinterpret_cast<char *>(linkPartner_.data()), size)) return false;
    fn_link_partner_game_(linkPartner_.data(), linkPartner_.size());
    return true;
}

bool LibretroHost::hasNetpacketInterface() const {
    return gNetpacketBridge.hasInterface();
}

/* ---- Static Libretro Callbacks ---- */

void LibretroHost::cbLog(enum retro_log_level level, const char *fmt, ...) {
    int prio = ANDROID_LOG_INFO;
    switch (level) {
        case RETRO_LOG_DEBUG: prio = ANDROID_LOG_DEBUG; break;
        case RETRO_LOG_INFO:  prio = ANDROID_LOG_INFO;  break;
        case RETRO_LOG_WARN:  prio = ANDROID_LOG_WARN;  break;
        case RETRO_LOG_ERROR: prio = ANDROID_LOG_ERROR; break;
        default: break;
    }
    va_list ap;
    va_start(ap, fmt);
    __android_log_vprint(prio, "LibretroCore", fmt, ap);
    va_end(ap);
}

bool LibretroHost::cbSetSensor(unsigned port, enum retro_sensor_action action, unsigned) {
    // Higher numbers are for a Nunchuk's own sensor
    const int sensor = action == RETRO_SENSOR_ACCELEROMETER_ENABLE || action == RETRO_SENSOR_ACCELEROMETER_DISABLE ? 1
        : action == RETRO_SENSOR_GYROSCOPE_ENABLE || action == RETRO_SENSOR_GYROSCOPE_DISABLE ? 2 : 0;
    if (port != 0 || !sensor) return false;
    const bool enable = action == RETRO_SENSOR_ACCELEROMETER_ENABLE || action == RETRO_SENSOR_GYROSCOPE_ENABLE;
    const bool on = enable && (gHost.motionAllowed_ & sensor);
    if (on) gHost.motionWanted_ |= sensor;
    else gHost.motionWanted_ &= ~sensor;
    return on || !enable;
}

float LibretroHost::cbSensorInput(unsigned port, unsigned id) {
    return port == 0 && id <= RETRO_SENSOR_GYROSCOPE_Z ? gHost.motion_[id].load(std::memory_order_relaxed) : 0.0f;
}

bool LibretroHost::cbRumble(unsigned port, enum retro_rumble_effect effect, uint16_t strength) {
    if (port != 0 || effect > RETRO_RUMBLE_WEAK) return false;
    int send = -1;
    {
        std::lock_guard<std::mutex> lock(gHost.rumbleMutex_);
        gHost.rumbleMotors_[effect] = strength;
        // In quarters, as some cores change it a little on every frame
        const int peak = std::max(gHost.rumbleMotors_[0], gHost.rumbleMotors_[1]);
        const int level = (peak + 0x3FFF) / 0x4000;
        const auto now = std::chrono::steady_clock::now();
        if (level != gHost.rumbleLevel_ || (level && now - gHost.rumbleSent_ > std::chrono::milliseconds(500))) {
            gHost.rumbleLevel_ = level;
            gHost.rumbleSent_ = now;
            send = std::min(level * 64, 255);
        }
    }
    if (send >= 0 && gHost.rumbleCallback_) gHost.rumbleCallback_(send);
    return true;
}

void LibretroHost::declareOption(CoreOption option) {
    std::lock_guard<std::mutex> lock(optionsMutex_);
    const auto has = [&option](const std::string &value) {
        return std::any_of(option.values.begin(), option.values.end(), [&value](const auto &v) { return v.first == value; });
    };
    auto it = coreOptions_.find(option.key);
    if (it == coreOptions_.end()) {
        it = coreOptions_.emplace(option.key, option.usual).first;
    } else if (option.key == "melonds_firmware_wfc_dns" ||
               (option.key == "melonds_mac_address_mode" && it->second.find(':') != std::string::npos)) {
        // The core takes any address, not just those on its list
    } else if (!option.values.empty() && !has(it->second)) {
        // Some cores spell a scale "3x" or "1x (Native)" where others say "3"
        const std::string scale = it->second + "x";
        const auto same = std::find_if(option.values.begin(), option.values.end(), [&scale](const auto &v) {
            return v.first == scale || v.first.rfind(scale + " ", 0) == 0;
        });
        if (same != option.values.end()) {
            it->second = same->first;
        } else {
            LOGW("Option %s has no value \"%s\", using \"%s\"", option.key.c_str(), it->second.c_str(), option.usual.c_str());
            it->second = option.usual;
        }
    }
    // Some cores declare theirs again and again, when what the player chose is already in place
    const auto before = std::find_if(declaredOptions_.begin(), declaredOptions_.end(), [&option](const auto &o) { return o.key == option.key; });
    if (before != declaredOptions_.end()) {
        option.usual = before->usual;
        *before = std::move(option);
        return;
    }
    option.usual = it->second;
    const auto chosen = chosenOptions_.find(option.key);
    if (chosen != chosenOptions_.end() && has(chosen->second)) {
        LOGI("The player chose %s=%s", chosen->first.c_str(), chosen->second.c_str());
        it->second = chosen->second;
    }
    declaredOptions_.push_back(std::move(option));
}

void LibretroHost::setChosenOptions(std::unordered_map<std::string, std::string> chosen) {
    std::lock_guard<std::mutex> lock(optionsMutex_);
    chosenOptions_ = std::move(chosen);
}

void LibretroHost::chooseOption(const std::string &key, const std::string &value) {
    std::lock_guard<std::mutex> lock(optionsMutex_);
    const auto option = std::find_if(declaredOptions_.begin(), declaredOptions_.end(), [&key](const auto &o) { return o.key == key; });
    if (option == declaredOptions_.end()) return;
    if (value.empty()) chosenOptions_.erase(key);
    else chosenOptions_[key] = value;
    coreOptions_[key] = value.empty() ? option->usual : value;
    varsUpdated_.store(true);
}

std::string LibretroHost::describeOptions() {
    std::lock_guard<std::mutex> lock(optionsMutex_);
    std::string all;
    for (const auto &o : declaredOptions_) {
        const auto add = [&all](const std::string &field) { all.append(field).push_back('\x1F'); };
        for (const std::string *field : {&o.key, &o.category, &o.name, &o.info, &o.usual}) add(*field);
        add(coreOptions_[o.key]);
        for (const auto &[value, label] : o.values) {
            add(value);
            add(label);
        }
        all.push_back('\x1E');
    }
    return all;
}

static std::string text(const char *from) { return from ? from : ""; }

template <typename Definition>
static LibretroHost::CoreOption describe(const Definition &def) {
    LibretroHost::CoreOption option;
    option.key = def.key;
    option.name = text(def.desc);
    option.info = text(def.info);
    for (const auto &v : def.values) {
        if (!v.value) break;
        option.values.emplace_back(v.value, v.label && *v.label ? v.label : v.value);
    }
    if (def.default_value) option.usual = def.default_value;
    else if (!option.values.empty()) option.usual = option.values.front().first;
    return option;
}

static void declareOptions(const retro_core_option_definition *def) {
    for (; def && def->key; ++def) gHost.declareOption(describe(*def));
}

static void declareOptions(const retro_core_options_v2 *options) {
    if (!options) return;
    for (auto *def = options->definitions; def && def->key; ++def) {
        auto option = describe(*def);
        for (auto *c = options->categories; def->category_key && c && c->key; ++c) {
            if (std::strcmp(c->key, def->category_key) != 0) continue;
            option.category = text(c->desc);
            // The short name is for a list that already says the category
            if (def->desc_categorized && *def->desc_categorized) option.name = def->desc_categorized;
        }
        gHost.declareOption(std::move(option));
    }
}

bool LibretroHost::cbEnvironment(unsigned cmd, void *data) {
    switch (cmd) {
        case RETRO_ENVIRONMENT_GET_LOG_INTERFACE: {
            if (!data) return false;
            auto *cb = static_cast<retro_log_callback *>(data);
            cb->log = &LibretroHost::cbLog;
            return true;
        }
        case RETRO_ENVIRONMENT_GET_SYSTEM_DIRECTORY: {
            if (!data) return false;
            *static_cast<const char **>(data) = gHost.systemDir_.c_str();
            return true;
        }
        case RETRO_ENVIRONMENT_GET_SAVE_DIRECTORY: {
            if (!data) return false;
            *static_cast<const char **>(data) = gHost.saveDir_.c_str();
            return true;
        }
        case RETRO_ENVIRONMENT_GET_CORE_ASSETS_DIRECTORY: {
            if (!data) return false;
            *static_cast<const char **>(data) = gHost.systemDir_.c_str();
            return true;
        }
        case RETRO_ENVIRONMENT_GET_LIBRETRO_PATH: {
            if (!data) return false;
            *static_cast<const char **>(data) = gHost.corePath_.c_str();
            return true;
        }
        case RETRO_ENVIRONMENT_SET_PIXEL_FORMAT: {
            if (!data) return false;
            auto fmt = *static_cast<const retro_pixel_format *>(data);
            gHost.renderer_->setPixelFormat(fmt);
            return fmt == RETRO_PIXEL_FORMAT_0RGB1555 ||
                   fmt == RETRO_PIXEL_FORMAT_XRGB8888 ||
                   fmt == RETRO_PIXEL_FORMAT_RGB565;
        }
        case RETRO_ENVIRONMENT_GET_CAN_DUPE: {
            if (data) *static_cast<bool *>(data) = true;
            return true;
        }
        case RETRO_ENVIRONMENT_GET_INPUT_BITMASKS: {
            if (data) *static_cast<bool *>(data) = true;
            return true;
        }
        case RETRO_ENVIRONMENT_GET_INPUT_DEVICE_CAPABILITIES: {
            if (!data) return false;
            *static_cast<uint64_t *>(data) =
                (1ULL << RETRO_DEVICE_JOYPAD) |
                (1ULL << RETRO_DEVICE_ANALOG) |
                (1ULL << RETRO_DEVICE_POINTER);
            return true;
        }
        case RETRO_ENVIRONMENT_GET_INPUT_MAX_USERS: {
            if (!data) return false;
            *static_cast<unsigned *>(data) = 4;
            return true;
        }
        case RETRO_ENVIRONMENT_GET_RUMBLE_INTERFACE: {
            if (!data) return false;
            auto *cb = static_cast<retro_rumble_interface *>(data);
            cb->set_rumble_state = &cbRumble;
            return true;
        }
        case RETRO_ENVIRONMENT_GET_SENSOR_INTERFACE: {
            if (!data) return false;
            auto *cb = static_cast<retro_sensor_interface *>(data);
            cb->set_sensor_state = &cbSetSensor;
            cb->get_sensor_input = &cbSensorInput;
            return true;
        }
        case RETRO_ENVIRONMENT_GET_MICROPHONE_INTERFACE: {
            auto *cb = static_cast<retro_microphone_interface *>(data);
            if (cb) Microphone::fill(*cb);
            return true;
        }
        case kOpenDsiShop: {
            if (!gHost.hasShop_.load()) return false;
            gHost.shopWanted_.store(true);
            return true;
        }
        case kGetDsiCamera: {
            if (data) *static_cast<decltype(&Camera::capture) *>(data) = &Camera::capture;
            return true;
        }
        case RETRO_ENVIRONMENT_GET_MESSAGE_INTERFACE_VERSION: {
            if (!data) return false;
            *static_cast<unsigned *>(data) = 0;
            return true;
        }
        case RETRO_ENVIRONMENT_GET_FASTFORWARDING: {
            if (!data) return false;
            *static_cast<bool *>(data) = gHost.fastForward_.load();
            return true;
        }
        case RETRO_ENVIRONMENT_GET_USERNAME: {
            if (!data) return false;
            *static_cast<const char **>(data) = "Player";
            return true;
        }
        case RETRO_ENVIRONMENT_GET_LANGUAGE: {
            if (!data) return false;
            *static_cast<unsigned *>(data) = 0; // RETRO_LANGUAGE_ENGLISH
            return true;
        }
        case RETRO_ENVIRONMENT_GET_OVERSCAN: {
            if (!data) return false;
            *static_cast<bool *>(data) = false;
            return true;
        }
        case RETRO_ENVIRONMENT_GET_PREFERRED_HW_RENDER: {
            if (!gHost.preferHwGl_ || !data) return false;
            *static_cast<unsigned *>(data) = gHost.renderer_->preferredContext();
            return true;
        }
        case RETRO_ENVIRONMENT_SET_HW_RENDER: {
            if (!gHost.preferHwGl_) return false;
            auto *hw = static_cast<retro_hw_render_callback *>(data);
            if (!hw) return false;
            if (!gHost.renderer_->acceptCore(*hw, gHost.lastError_)) return false;
            gHost.hwCb_ = *hw;
            gHost.hwRenderRequested_ = true;
            return true;
        }
        case RETRO_ENVIRONMENT_SET_HW_RENDER_CONTEXT_NEGOTIATION_INTERFACE:
            return gHost.renderer_->negotiate(data);
        case RETRO_ENVIRONMENT_GET_HW_RENDER_INTERFACE: {
            if (!data) return false;
            const void *interface = gHost.renderer_->coreInterface();
            *static_cast<const void **>(data) = interface;
            return interface != nullptr;
        }
        case RETRO_ENVIRONMENT_SET_GEOMETRY: {
            auto *geo = static_cast<const retro_game_geometry *>(data);
            if (geo && geo->aspect_ratio > 0.1f) {
                gHost.renderer_->setAspectRatio(geo->aspect_ratio);
            } else if (geo && geo->base_width > 0 && geo->base_height > 0) {
                gHost.renderer_->setAspectRatio(
                    static_cast<float>(geo->base_width) / static_cast<float>(geo->base_height));
            }
            return true;
        }
        case RETRO_ENVIRONMENT_SET_SYSTEM_AV_INFO: {
            auto *info = static_cast<const retro_system_av_info *>(data);
            if (info) {
                gHost.avInfo_ = *info;
                if (info->geometry.aspect_ratio > 0.1f) {
                    gHost.renderer_->setAspectRatio(info->geometry.aspect_ratio);
                }
                gHost.audio_.start(info->timing.sample_rate);
                if (gHost.hwRenderRequested_ && gHost.rendererReady_) {
                    gHost.ensureCoreTarget();
                }
            }
            return true;
        }
        case RETRO_ENVIRONMENT_GET_VARIABLE: {
            auto *var = static_cast<retro_variable *>(data);
            if (!var || !var->key) return false;
            std::lock_guard<std::mutex> lock(gHost.optionsMutex_);
            auto it = gHost.coreOptions_.find(var->key);
            if (it != gHost.coreOptions_.end()) {
                var->value = it->second.c_str();
                return true;
            }
            var->value = nullptr;
            return false;
        }
        case RETRO_ENVIRONMENT_GET_VARIABLE_UPDATE: {
            if (!data) return false;
            bool updated = gHost.varsUpdated_.exchange(false);
            *static_cast<bool *>(data) = updated;
            return true;
        }
        case RETRO_ENVIRONMENT_SET_VARIABLES: {
            // "Description; default|other|other"
            for (auto *v = static_cast<const retro_variable *>(data); v && v->key; ++v) {
                std::string text = v->value ? v->value : "";
                size_t at = text.find("; ");
                if (at == std::string::npos) continue;
                CoreOption option;
                option.key = v->key;
                option.name = text.substr(0, at);
                std::stringstream list(text.substr(at + 2));
                for (std::string item; std::getline(list, item, '|');) option.values.emplace_back(item, item);
                if (option.values.empty()) continue;
                option.usual = option.values.front().first;
                gHost.declareOption(std::move(option));
            }
            return true;
        }
        case RETRO_ENVIRONMENT_SET_CORE_OPTIONS:
            declareOptions(static_cast<const retro_core_option_definition *>(data));
            return true;
        case RETRO_ENVIRONMENT_SET_CORE_OPTIONS_INTL:
            if (data) declareOptions(static_cast<const retro_core_options_intl *>(data)->us);
            return true;
        case RETRO_ENVIRONMENT_SET_CORE_OPTIONS_V2:
            declareOptions(static_cast<const retro_core_options_v2 *>(data));
            return true;
        case RETRO_ENVIRONMENT_SET_CORE_OPTIONS_V2_INTL: {
            auto *us = data ? static_cast<const retro_core_options_v2_intl *>(data)->us : nullptr;
            declareOptions(us);
            return true;
        }
        case RETRO_ENVIRONMENT_GET_LED_INTERFACE:
            if (data) static_cast<retro_led_interface *>(data)->set_led_state = [](int led, int state) {
                if (led >= 0 && led < 3) gHost.lights_[led].store(state);
                else if (led == 3) gHost.following_.store(state);
                else if (led == 4) gHost.sending_.store(state != 0);
            };
            return true;
        case RETRO_ENVIRONMENT_SET_DISK_CONTROL_INTERFACE:
        case RETRO_ENVIRONMENT_SET_DISK_CONTROL_EXT_INTERFACE:
            gHost.discs_ = data ? *static_cast<const retro_disk_control_callback *>(data) : retro_disk_control_callback{};
            return true;
        case RETRO_ENVIRONMENT_SET_CORE_OPTIONS_DISPLAY:
        case RETRO_ENVIRONMENT_SET_INPUT_DESCRIPTORS:
        case RETRO_ENVIRONMENT_SET_CONTROLLER_INFO:
        case RETRO_ENVIRONMENT_SET_SUPPORT_NO_GAME:
        case RETRO_ENVIRONMENT_SET_PERFORMANCE_LEVEL:
        case RETRO_ENVIRONMENT_SET_SERIALIZATION_QUIRKS:
        case RETRO_ENVIRONMENT_SET_MESSAGE_EXT: // none come, as we say we only know the plain kind
        case RETRO_ENVIRONMENT_SET_ROTATION:
        case RETRO_ENVIRONMENT_SET_MINIMUM_AUDIO_LATENCY:
            return true;
        case RETRO_ENVIRONMENT_SET_MESSAGE: {
            auto *message = static_cast<const retro_message *>(data);
            if (message && message->msg) {
                gHost.lastMessage_ = message->msg;
                LOGI("The core says: %s", message->msg);
            }
            return true;
        }
        case RETRO_ENVIRONMENT_SHUTDOWN:
            LOGI("The game has ended");
            gHost.lastError_ = gHost.lastMessage_;
            gHost.ended_.store(true);
            return true;
        case RETRO_ENVIRONMENT_SET_MEMORY_MAPS: {
            gAchievements.setMemoryMap(static_cast<const retro_memory_map *>(data));
            return true;
        }
        case RETRO_ENVIRONMENT_GET_CORE_OPTIONS_VERSION: {
            if (!data) return false;
            *static_cast<unsigned *>(data) = 2;
            return true;
        }
        case RETRO_ENVIRONMENT_SET_NETPACKET_INTERFACE: {
            auto *cb = static_cast<const retro_netpacket_callback *>(data);
            if (!cb) return false;
            gNetpacketBridge.setCoreInterface(cb);
            return true;
        }
        case RETRO_ENVIRONMENT_GET_JIT_CAPABLE: {
            if (data) *static_cast<bool *>(data) = true;
            return true;
        }
        case RETRO_ENVIRONMENT_SET_HW_SHARED_CONTEXT: {
            return true;
        }
        default:
            return false;
    }
}

void LibretroHost::cbVideoRefresh(const void *data, unsigned width, unsigned height, size_t pitch) {
    if (!data) return; // duplicate frame
    if (data == RETRO_HW_FRAME_BUFFER_VALID) {
        gHost.renderer_->markHwFrameReady(width, height);
    } else {
        gHost.renderer_->uploadSoftwareFrame(data, width, height, pitch);
    }
}

void LibretroHost::cbAudioSample(int16_t left, int16_t right) {
    if (gHost.rewinding_ || gHost.bench_.uncapped()) return;
    int16_t frame[2] = {left, right};
    gHost.audio_.pushSamples(frame, 1);
}

size_t LibretroHost::cbAudioSampleBatch(const int16_t *data, size_t frames) {
    if (!gHost.rewinding_ && !gHost.bench_.uncapped()) gHost.audio_.pushSamples(data, frames);
    return frames;
}

void LibretroHost::cbInputPoll() {
    // State is updated asynchronously from Java UI/Gamepad threads via atomics
}

int16_t LibretroHost::cbInputState(unsigned port, unsigned device, unsigned index, unsigned id) {
    if (port >= kMaxPorts) return 0;

    if (device == RETRO_DEVICE_JOYPAD) {
        uint32_t mask = gHost.buttonMasks_[port].load(std::memory_order_relaxed);
        if (id == RETRO_DEVICE_ID_JOYPAD_MASK) {
            return static_cast<int16_t>(mask & 0xFFFF);
        }
        return (mask & (1u << id)) ? 1 : 0;
    }

    if (device == RETRO_DEVICE_ANALOG) {
        if (index <= 1 && id <= 1) {
            return gHost.analogAxes_[port][index][id].load(std::memory_order_relaxed);
        }
        if (index == RETRO_DEVICE_INDEX_ANALOG_BUTTON && id < 16) { // e.g. analog triggers
            return (gHost.buttonMasks_[port].load(std::memory_order_relaxed) >> id) & 1 ? 0x7FFF : 0;
        }
        return 0;
    }

    if (device == RETRO_DEVICE_POINTER && port == 0) {
        switch (id) {
            case RETRO_DEVICE_ID_POINTER_X: return gHost.pointerX_.load(std::memory_order_relaxed);
            case RETRO_DEVICE_ID_POINTER_Y: return gHost.pointerY_.load(std::memory_order_relaxed);
            case RETRO_DEVICE_ID_POINTER_PRESSED: return gHost.pointerPressed_.load(std::memory_order_relaxed) ? 1 : 0;
            default: return 0;
        }
    }

    return 0;
}
