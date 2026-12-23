#ifndef ACHIEVEMENTS_H
#define ACHIEVEMENTS_H

#include "libretro.h"
#include <cstdint>
#include <map>
#include <memory>
#include <mutex>
#include <string>
#include <vector>

struct rc_client_t;

/**
 * RetroAchievements for the running game, by way of the rcheevos library. Always in its casual mode,
 * in which save states, rewinding and cheats are allowed. Everything but the callbacks' own work
 * happens on the GL thread. Requests go out through Kotlin.
 */
class Achievements {
public:
    /** Values from 100 are our own, the others are RC_CLIENT_EVENT_... */
    enum Event { kReady = 100, kNoneForGame = 101, kFailed = 102, kSignInFailed = 103 };
    using Send = void (*)(int64_t request, const std::string &url, const std::string &post);
    using Notify = void (*)(int event, const std::string &title, const std::string &text, const std::string &picture);

    Achievements();
    ~Achievements();
    void setCallbacks(Send send, Notify notify) { send_ = send; notify_ = notify; }

    /** A core tells where the console's memory is, while it loads a game. */
    void setMemoryMap(const retro_memory_map *map);
    void start(const std::string &user, const std::string &token, const std::string &romPath, uint32_t console,
               const std::string &server, retro_get_memory_data_t data, retro_get_memory_size_t size);
    /** The answer to a request, or a [status] of -2 if it never arrived. */
    void answer(int64_t request, int status, const std::string &body);
    void stop();

    void frame();
    void idle();
    void consoleReset();
    /** After a jump in time. Otherwise achievements like "without dying" could be wrong. */
    void forgetProgress();

    struct Row { bool earned; unsigned points; std::string title, text, progress, picture; };
    std::vector<Row> list();

private:
    struct Pending;
    struct Client;
    std::unique_ptr<Client> client_;
    Send send_ = nullptr;
    Notify notify_ = nullptr;
    std::vector<retro_memory_descriptor> descriptors_;
    std::vector<std::string> spaces_;
    bool mapChanged_ = false;
    uint32_t console_ = 0;
    retro_get_memory_data_t data_ = nullptr;
    retro_get_memory_size_t size_ = nullptr;

    void findMemory();
};

extern Achievements gAchievements;

#endif
