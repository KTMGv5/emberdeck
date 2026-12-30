#ifndef LIBRETRO_HOST_H
#define LIBRETRO_HOST_H

#include "bench.h"
#include "libretro.h"
#include "netpacket_bridge.h"
#include "renderer.h"
#include "audio_engine.h"
#include "rewind_buffer.h"
#include <algorithm>
#include <array>
#include <android/native_window.h>
#include <atomic>
#include <chrono>
#include <cstdint>
#include <memory>
#include <string>
#include <unordered_map>
#include <utility>
#include <vector>
#include <mutex>

/** The question our DS core asks when the DSi menu starts the DSi Shop: is there another one to show instead? */
constexpr unsigned kOpenDsiShop = 0x20000 | 0x5348;

class LibretroHost {
public:
    std::atomic<bool> hasShop_{false};
    std::atomic<bool> shopWanted_{false};

    LibretroHost();
    ~LibretroHost();

    bool loadCoreAndGame(
        const std::string &corePath,
        const std::string &romPath,
        const std::string &systemDir,
        const std::string &saveDir,
        bool preferHwGl
    );
    void unload();

    // On the thread that draws. Whichever is called decides between OpenGL ES and Vulkan.
    bool initGL();
    /** Takes over the reference to [window], or stops drawing if it is null. False if Vulkan doesn't work. */
    bool setVulkanWindow(ANativeWindow *window);
    /** The same for a TV. Does nothing unless Vulkan is in use. */
    void setVulkanTv(ANativeWindow *window, int width, int height);
    /** The graphics chip has given up, so the game can't go on. */
    bool graphicsLost() const { return renderer_ && renderer_->lost(); }
    void resizeGL(int width, int height);
    void runFrame();
    void renderFrame();
    // Draws the same frame, alone, on a second surface that is current now (a TV)
    void renderFrameAlone(int width, int height);
    void destroyGL();

    void reset();
    /** GL thread. [console] is one of RetroAchievements' numbers, [server] is empty but for tests. */
    void startAchievements(const std::string &user, const std::string &token, const std::string &romPath, unsigned console, const std::string &server);
    /** GL thread. Replaces all cheats that are on. */
    void setCheats(const std::vector<std::string> &codes);
    /** Takes the place of our default for a core option, right away if [live], else from the next game. */
    void setCoreOption(const std::string &key, const std::string &value, bool live);
    /** A setting the core offers: fills in its default, and replaces a value it does not know. */
    struct CoreOption {
        std::string key, category, name, info;
        std::vector<std::pair<std::string, std::string>> values; // and what to call them
        std::string usual; // unless the player chooses something else
    };
    void declareOption(CoreOption option);
    /** 1 is the console's own speed. [fast] is for fast forward, where 0 is as fast as it goes. */
    void setSpeeds(double game, double fast);
    /** The console's own, as our DS and 3DS cores report them: DS power light, 3DS wireless, 3DS notification color. */
    std::array<int, 3> lights() const { return {lights_[0], lights_[1], lights_[2]}; }
    // Drawing thread, for games on more than one disc
    bool hasDiscs() const { return discs_.set_eject_state && discs_.add_image_index; }
    bool changeDisc(const std::string &path);
    /** Since the last time: frames, microseconds the core took for all and for the slowest, and how many took too long. */
    std::array<int64_t, 4> takePace();
    /** What the player wants for games loaded from now on. Comes before our own defaults. */
    void setChosenOptions(std::unordered_map<std::string, std::string> chosen);
    /** Right away, though many cores only look when a game starts. An empty value goes back to the usual. */
    void chooseOption(const std::string &key, const std::string &value);
    /** All of the running core's: records end with 1E, their fields with 1F. */
    std::string describeOptions();
    // GL thread. Ports other than the first are left unplugged.
    void setControllerDevice(unsigned device);
    void setButtonState(int port, int id, bool pressed);
    void setAnalogState(int port, int index, int axisId, int16_t value);
    void setPointerState(int16_t x, int16_t y, bool pressed);
    void setShaderMode(int mode);
    void setPictureScale(int scale) { picture_.pictureScale = std::clamp(scale, 1, 16); }
    void setFastForward(bool enabled);
    void setMuted(bool muted);
    void setAmbient(bool enabled) { picture_.ambient = enabled; }
    void setPictureInsets(int top, int bottom) {
        picture_.insetTop = top;
        picture_.insetBottom = bottom;
    }
    void getViewport(int out[4]) const {
        for (int i = 0; i < 4; ++i) out[i] = picture_.viewport[i];
    }
    void setRewinding(bool enabled);
    bool canRewind();
    /** Gets 0 to 255 when the strength changes, and again now and then while it stays above 0. */
    void setRumbleCallback(void (*callback)(int)) { rumbleCallback_ = callback; }
    bool captureFrame(std::vector<uint32_t> &argb, unsigned &w, unsigned &h) {
        return renderer_->captureFrame(argb, w, h);
    }

    /** Which sensors a core gets when it asks. Dolphin asks again with each new controller. */
    void allowMotion(bool accelerometer, bool gyroscope) { motionAllowed_ = (accelerometer ? 1 : 0) | (gyroscope ? 2 : 0); }
    bool wantsMotion() const { return gameLoaded_.load() && motionWanted_ != 0; }
    void setMotion(int sensor, float x, float y, float z) {
        if (sensor < 0 || sensor > 1) return;
        const float v[3] = {x, y, z};
        for (int i = 0; i < 3; ++i) motion_[sensor * 3 + i].store(v[i], std::memory_order_relaxed);
    }

    bool saveState(const std::string &path);
    bool loadState(const std::string &path);
    bool saveSRAM(const std::string &path);
    bool loadSRAM(const std::string &path);
    /** The clock some cartridges have. Cores store it differently, so each gets its own file. */
    std::string clockPath(const std::string &sramPath) const { return sramPath + "." + coreName_ + ".rtc"; }

    bool isLoaded() const { return gameLoaded_.load(); }
    /** True once the game has switched the console off, or crashed it. Nothing runs from then on. */
    bool hasEnded() const { return ended_.load(); }
    /** How much finer than on the console the picture is, which a core may not manage on every phone. */
    int pictureScale() const { return picture_.pictureScale; }
    bool hasNetpacketInterface() const;
    // What cores/link/linkplay.h reports, or -1 if the core links in its own way. GL thread only.
    int linkStatus();
    int linkDelay();
    /** Rooms carry the local wireless of 3DS games between several phones and computers. Game thread only. */
    void joinRoom(const std::string &name, const std::string &host, unsigned port, const std::string &password);
    void leaveRoom();
    int roomStatus();
    /** What a 3DS game that waits for a Mii wants, or null. See emberdeck_mii_request in the core. */
    const char *miiRequest();
    void answerMii(const void *data, size_t size);
    /** Linked with a phone or in a room, so this game can't stop or change its speed. */
    bool isLinked() const { return inRoom_ || gNetpacketBridge.isSessionActive(); }
    // The other phone's game, for cores that run both consoles. An empty path means it's the same game.
    bool setLinkPartnerGame(const std::string &path);
    // How many frames a second the screen should fit. 0 while the game is made to run faster.
    double fpsToShow() const {
        const double speed = isLinked() ? 1.0 : (fastForward_.load() ? fastSpeed_ : gameSpeed_).load();
        return gameLoaded_.load() && speed > 0.0 && speed <= 1.0 ? getFps() : 0.0;
    }
    double getFps() const { return avInfo_.timing.fps > 1.0 ? avInfo_.timing.fps : 60.0; }
    std::string getCoreName() const { return coreName_; }
    std::string getLastError() const { return lastError_; }

    // Libretro static callbacks
    static bool cbEnvironment(unsigned cmd, void *data);
    static void cbVideoRefresh(const void *data, unsigned width, unsigned height, size_t pitch);
    static void cbAudioSample(int16_t left, int16_t right);
    static size_t cbAudioSampleBatch(const int16_t *data, size_t frames);
    static void cbInputPoll();
    static bool cbRumble(unsigned port, enum retro_rumble_effect effect, uint16_t strength);
    static bool cbSetSensor(unsigned port, enum retro_sensor_action action, unsigned rate);
    static float cbSensorInput(unsigned port, unsigned id);
    static int16_t cbInputState(unsigned port, unsigned device, unsigned index, unsigned id);
    static void cbLog(enum retro_log_level level, const char *fmt, ...);

private:
    bool resolveSymbols();
    void runCoreFrame();
    void runRewindStep();
    void setupDefaultOptions();
    bool ensureCoreTarget();
    void notifyHwContextReset();

    void *dlHandle_ = nullptr;

    // Resolved libretro functions
    retro_set_environment_t fn_set_environment_ = nullptr;
    retro_set_video_refresh_t fn_set_video_refresh_ = nullptr;
    retro_set_audio_sample_t fn_set_audio_sample_ = nullptr;
    retro_set_audio_sample_batch_t fn_set_audio_sample_batch_ = nullptr;
    retro_set_input_poll_t fn_set_input_poll_ = nullptr;
    retro_set_input_state_t fn_set_input_state_ = nullptr;
    retro_init_t fn_init_ = nullptr;
    retro_deinit_t fn_deinit_ = nullptr;
    retro_api_version_t fn_api_version_ = nullptr;
    retro_get_system_info_t fn_get_system_info_ = nullptr;
    retro_get_system_av_info_t fn_get_system_av_info_ = nullptr;
    retro_set_controller_port_device_t fn_set_controller_port_device_ = nullptr;
    retro_reset_t fn_reset_ = nullptr;
    retro_cheat_reset_t fn_cheat_reset_ = nullptr;
    retro_cheat_set_t fn_cheat_set_ = nullptr;
    retro_run_t fn_run_ = nullptr;
    retro_serialize_size_t fn_serialize_size_ = nullptr;
    retro_serialize_t fn_serialize_ = nullptr;
    retro_unserialize_t fn_unserialize_ = nullptr;
    retro_load_game_t fn_load_game_ = nullptr;
    retro_unload_game_t fn_unload_game_ = nullptr;
    retro_get_memory_data_t fn_get_memory_data_ = nullptr;
    retro_get_memory_size_t fn_get_memory_size_ = nullptr;
    int (*fn_link_status_)() = nullptr;
    int (*fn_link_delay_)() = nullptr;
    void (*fn_room_join_)(const char *, const char *, unsigned, const char *) = nullptr;
    void (*fn_room_leave_)() = nullptr;
    int (*fn_room_status_)() = nullptr;
    const char *(*fn_mii_request_)() = nullptr;
    void (*fn_mii_answer_)(const void *, size_t) = nullptr;
    std::atomic<bool> inRoom_{false};
    void (*fn_link_partner_game_)(const void *, size_t) = nullptr;
    std::vector<uint8_t> linkPartner_;

    PictureSettings picture_;
    std::unique_ptr<Renderer> renderer_;
    /** Goes on with the renderer there is if it is one of these. */
    template <typename T> T &use();
    AudioEngine audio_;

    std::string systemDir_;
    std::string saveDir_;
    std::string corePath_;
    std::string coreName_;
    std::string lastError_;

    retro_system_info sysInfo_{};
    retro_system_av_info avInfo_{};
    retro_hw_render_callback hwCb_{};
    bool hwRenderRequested_ = false;
    bool hwContextReady_ = false;
    bool preferHwGl_ = true;
    bool rendererReady_ = false;

    std::atomic<bool> coreLoaded_{false};
    std::atomic<bool> gameLoaded_{false};
    std::atomic<bool> ended_{false};
    std::string lastMessage_; // what the core last wanted the player to know
    std::atomic<bool> fastForward_{false};
    Bench bench_;
    std::atomic<bool> varsUpdated_{false};

    // Frame-rate pacing for high-refresh-rate displays (e.g., 120 Hz)
    std::chrono::steady_clock::time_point lastFrameTime_{};
    bool hasLastFrameTime_ = false;
    double frameAccumulatorSec_ = 0.0;
    bool waitedLong_ = false; // the last frame took more than half its time

    // Rewind (GL thread only, except the request flag)
    static constexpr size_t kMaxRewindStateBytes = 4u << 20;
    static constexpr int kRewindInterval = 4;      // frames between snapshots
    static constexpr double kRewindStepSec = 1.0 / 30.0; // => plays back at about 2x
    RewindBuffer rewind_{48u << 20};
    std::vector<uint8_t> rewindScratch_;
    std::atomic<bool> rewindRequested_{false};
    bool rewinding_ = false;
    int rewindCounter_ = 0;
    bool rewindTooBig_ = false; // this game's states are over the limit

    std::unordered_map<std::string, std::string> coreOptions_;
    std::unordered_map<std::string, std::string> optionOverrides_;
    std::unordered_map<std::string, std::string> chosenOptions_;
    std::vector<CoreOption> declaredOptions_;
    std::atomic<int> lights_[3]{};
    // Not 0: another console sets the pace in local wireless. 1, and how many milliseconds this one is behind it
    std::atomic<int> following_{0};
    static constexpr int kBehindTooFar = 13;
    // The game only sends a file to another console, so nobody minds if it runs faster
    std::atomic<bool> sending_{false};
    static constexpr double kSendingSpeed = 2.0;
    double linkedPace_ = 1.0; // how fast a console that follows has run lately
    retro_disk_control_callback discs_{};
    std::atomic<double> gameSpeed_{1.0};
    std::atomic<double> fastSpeed_{2.0};
    struct {
        std::atomic<int64_t> frames{0}, spent{0}, worst{0}, late{0};
    } pace_;
    std::mutex optionsMutex_;

    void (*rumbleCallback_)(int) = nullptr;
    std::mutex rumbleMutex_;
    uint16_t rumbleMotors_[2] = {};
    int rumbleLevel_ = 0;
    std::chrono::steady_clock::time_point rumbleSent_{};

    // Input state for up to 4 ports
    static constexpr int kMaxPorts = 4;
    std::atomic<uint32_t> buttonMasks_[kMaxPorts];
    std::atomic<int16_t> analogAxes_[kMaxPorts][2][2];
    std::atomic<int16_t> pointerX_{0};
    std::atomic<int16_t> pointerY_{0};
    std::atomic<bool> pointerPressed_{false};

    // The accelerometer's x, y and z in g, then the gyroscope's in radians a second
    std::atomic<float> motion_[6]{};
    std::atomic<int> motionAllowed_{0}; // 1 for the accelerometer, 2 for the gyroscope
    std::atomic<int> motionWanted_{0};
};

extern LibretroHost gHost;

#endif
