#ifndef NETPACKET_BRIDGE_H
#define NETPACKET_BRIDGE_H

#include "libretro.h"
#include <atomic>
#include <cstdint>
#include <cstddef>
#include <mutex>
#include <queue>
#include <vector>
#include <functional>

struct IncomingPacket {
    uint16_t clientId;
    std::vector<uint8_t> payload;
};

class NetpacketBridge {
public:
    using SendCallback = std::function<void(int flags, uint16_t clientId, const void *data, size_t len)>;

    void setSendCallback(SendCallback cb);
    void setCoreInterface(const retro_netpacket_callback *cb);
    void clearCoreInterface();

    bool hasInterface() const { return hasInterface_; }
    bool isSessionActive() const { return sessionActive_; }

    // [tellBoth]: libretro only tells the host about its guests, but our own link play wants to know on both sides
    void startSession(uint16_t localClientId, bool tellBoth);
    void stopSession();
    void poll();

    void onPeerConnected(uint16_t clientId);
    void onPeerDisconnected(uint16_t clientId);
    void enqueueIncomingPacket(uint16_t clientId, const uint8_t *data, size_t len);

    // Static trampolines passed to libretro core
    static void staticSend(int flags, const void *buf, size_t len, uint16_t clientId);
    static void staticPollReceive();

private:
    void drainIncoming();

    retro_netpacket_callback coreCb_{};
    bool hasInterface_ = false;
    std::atomic<bool> sessionActive_{false}; // the UI reads it
    bool tellsPeers_ = false;
    SendCallback sendCb_;

    std::mutex mutex_;
    std::queue<IncomingPacket> incoming_;
    std::queue<uint16_t> pendingConnects_;
    std::queue<uint16_t> pendingDisconnects_;
};

extern NetpacketBridge gNetpacketBridge;

#endif
