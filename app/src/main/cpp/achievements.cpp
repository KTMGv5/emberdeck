#include "achievements.h"
#include "rc_client.h"
#include "rc_consoles.h"
#include "libretro/rc_libretro.h"
#include <android/log.h>

#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, "Emberdeck-Achievements", __VA_ARGS__)

Achievements gAchievements;

struct Achievements::Pending {
    rc_client_server_callback_t callback;
    void *data;
};

struct Achievements::Client {
    rc_client_t *rc = nullptr;
    rc_libretro_memory_regions_t memory{};
    std::map<int64_t, Pending> pending;
};

// Never used twice, so that a late answer can't reach the next game
static int64_t gNextRequest = 1;

Achievements::Achievements() = default;
Achievements::~Achievements() = default;

void Achievements::setMemoryMap(const retro_memory_map *map) {
    descriptors_.assign(map->descriptors, map->descriptors + map->num_descriptors);
    // The names may lie on the core's stack
    spaces_.assign(descriptors_.size(), "");
    for (size_t i = 0; i < descriptors_.size(); ++i) {
        if (!descriptors_[i].addrspace) continue;
        spaces_[i] = descriptors_[i].addrspace;
        descriptors_[i].addrspace = spaces_[i].c_str();
    }
    mapChanged_ = true;
}

void Achievements::findMemory() {
    mapChanged_ = false;
    rc_libretro_memory_destroy(&client_->memory);
    const retro_memory_map map{descriptors_.data(), static_cast<unsigned>(descriptors_.size())};
    const int found = rc_libretro_memory_init(&client_->memory, descriptors_.empty() ? nullptr : &map,
        [](uint32_t id, rc_libretro_core_memory_info_t *info) {
            info->data = static_cast<uint8_t *>(gAchievements.data_(id));
            info->size = gAchievements.size_(id);
        }, console_);
    LOGI("Memory %s: %zu bytes in %u regions", found ? "found" : "not found", client_->memory.total_size, client_->memory.count);
}

void Achievements::start(const std::string &user, const std::string &token, const std::string &romPath, uint32_t console,
                         const std::string &server, retro_get_memory_data_t data, retro_get_memory_size_t size) {
    std::vector<retro_memory_descriptor> map = descriptors_; // this game's, given while it was loading
    stop();
    descriptors_ = map;
    console_ = console;
    data_ = data;
    size_ = size;
    client_ = std::make_unique<Client>();
    findMemory();

    client_->rc = rc_client_create(
        [](uint32_t address, uint8_t *buffer, uint32_t count, rc_client_t *) {
            auto &client = gAchievements.client_;
            return client ? rc_libretro_memory_read(&client->memory, address, buffer, count) : 0u;
        },
        [](const rc_api_request_t *request, rc_client_server_callback_t callback, void *data, rc_client_t *) {
            const int64_t id = gNextRequest++;
            gAchievements.client_->pending[id] = {callback, data};
            gAchievements.send_(id, request->url, request->post_data ? request->post_data : "");
        });
    rc_client_t *rc = client_->rc;
    rc_client_set_hardcore_enabled(rc, 0);
    if (!server.empty()) rc_client_set_host(rc, server.c_str());
    rc_client_enable_logging(rc, RC_CLIENT_LOG_LEVEL_WARN, [](const char *message, const rc_client_t *) { LOGI("%s", message); });
    rc_client_set_event_handler(rc, [](const rc_client_event_t *event, rc_client_t *client) {
        std::string title, text, picture;
        if (event->type == RC_CLIENT_EVENT_ACHIEVEMENT_TRIGGERED) {
            title = event->achievement->title;
            text = event->achievement->description;
            char url[256];
            if (rc_client_achievement_get_image_url(event->achievement, RC_CLIENT_ACHIEVEMENT_STATE_UNLOCKED, url, sizeof(url)) == RC_OK) picture = url;
        } else if (event->type == RC_CLIENT_EVENT_GAME_COMPLETED) {
            if (const rc_client_game_t *game = rc_client_get_game_info(client)) title = game->title;
        } else if (event->type == RC_CLIENT_EVENT_SERVER_ERROR) {
            text = event->server_error->error_message ? event->server_error->error_message : "";
        } else if (event->type != RC_CLIENT_EVENT_DISCONNECTED && event->type != RC_CLIENT_EVENT_RECONNECTED) {
            return;
        }
        gAchievements.notify_(static_cast<int>(event->type), title, text, picture);
    });
    rc_client_begin_login_with_token(rc, user.c_str(), token.c_str(), [](int result, const char *error, rc_client_t *, void *) {
        if (result != RC_OK && result != RC_ABORTED) gAchievements.notify_(kSignInFailed, "", error ? error : "", "");
    }, nullptr);
    rc_client_begin_identify_and_load_game(rc, console, romPath.c_str(), nullptr, 0, [](int result, const char *error, rc_client_t *client, void *) {
        const rc_client_game_t *game = rc_client_get_game_info(client);
        if (result == RC_OK && game) {
            rc_client_user_game_summary_t summary;
            rc_client_get_user_game_summary(client, &summary);
            char url[256];
            const std::string picture = rc_client_game_get_image_url(game, url, sizeof(url)) == RC_OK ? url : "";
            if (summary.num_promoted_achievements == 0) gAchievements.notify_(kNoneForGame, "", "", "");
            else gAchievements.notify_(kReady, game->title, std::to_string(summary.num_unlocked_achievements) + " of " +
                    std::to_string(summary.num_promoted_achievements) + " achievements earned", picture);
        } else if (result == RC_NO_GAME_LOADED) {
            gAchievements.notify_(kNoneForGame, "", "", "");
        } else if (result != RC_LOGIN_REQUIRED && result != RC_ABORTED) { // the login says so itself
            gAchievements.notify_(kFailed, "", error ? error : "", "");
        }
    }, nullptr);
}

void Achievements::answer(int64_t request, int status, const std::string &body) {
    if (!client_) return;
    auto it = client_->pending.find(request);
    if (it == client_->pending.end()) return;
    const Pending pending = it->second;
    client_->pending.erase(it);
    rc_api_server_response_t response{body.data(), body.size(), status > 0 ? status : RC_API_SERVER_RESPONSE_RETRYABLE_CLIENT_ERROR};
    pending.callback(&response, pending.data);
}

void Achievements::stop() {
    descriptors_.clear();
    if (!client_) return;
    if (client_->rc) {
        // Requests that are still out free what they hold when they hear of the end
        rc_client_unload_game(client_->rc);
        auto pending = std::move(client_->pending);
        client_->pending.clear();
        const rc_api_server_response_t gone{"", 0, RC_API_SERVER_RESPONSE_CLIENT_ERROR};
        for (auto &[id, request] : pending) request.callback(&gone, request.data);
        rc_client_destroy(client_->rc);
    }
    rc_libretro_memory_destroy(&client_->memory);
    client_.reset();
}

void Achievements::frame() {
    if (!client_) return;
    if (mapChanged_) findMemory();
    rc_client_do_frame(client_->rc);
}

void Achievements::idle() {
    if (client_) rc_client_idle(client_->rc);
}

void Achievements::consoleReset() {
    if (client_) rc_client_reset(client_->rc);
}

void Achievements::forgetProgress() {
    if (client_) rc_client_deserialize_progress(client_->rc, nullptr);
}

std::vector<Achievements::Row> Achievements::list() {
    std::vector<Row> rows;
    if (!client_ || !rc_client_is_game_loaded(client_->rc)) return rows;
    auto *all = rc_client_create_achievement_list(client_->rc, RC_CLIENT_ACHIEVEMENT_CATEGORY_PROMOTED, RC_CLIENT_ACHIEVEMENT_LIST_GROUPING_LOCK_STATE);
    if (!all) return rows;
    for (uint32_t b = 0; b < all->num_buckets; ++b) {
        for (uint32_t i = 0; i < all->buckets[b].num_achievements; ++i) {
            const rc_client_achievement_t *a = all->buckets[b].achievements[i];
            const bool earned = a->unlocked != RC_CLIENT_ACHIEVEMENT_UNLOCKED_NONE;
            char url[256];
            const int ok = rc_client_achievement_get_image_url(a, earned ? RC_CLIENT_ACHIEVEMENT_STATE_UNLOCKED : RC_CLIENT_ACHIEVEMENT_STATE_ACTIVE, url, sizeof(url));
            rows.push_back({earned, a->points, a->title, a->description, a->measured_progress, ok == RC_OK ? url : ""});
        }
    }
    rc_client_destroy_achievement_list(all);
    return rows;
}
