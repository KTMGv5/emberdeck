#include "netpacket_bridge.h"
#include <android/log.h>

#define LOG_TAG "Emberdeck-Net"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)

NetpacketBridge gNetpacketBridge;

void NetpacketBridge::setSendCallback(SendCallback cb) {
    sendCb_ = std::move(cb);
}

void NetpacketBridge::setCoreInterface(const retro_netpacket_callback *cb) {
    if (!cb) return;
    coreCb_ = *cb;
    hasInterface_ = true;
    LOGI("Core registered netpacket interface (protocol=%s)",
         coreCb_.protocol_version ? coreCb_.protocol_version : "default");
}

void NetpacketBridge::clearCoreInterface() {
    if (sessionActive_) stopSession();
    coreCb_ = {};
    hasInterface_ = false;
}

void NetpacketBridge::startSession(uint16_t localClientId, bool tellBoth) {
    if (!hasInterface_ || !coreCb_.start) {
        LOGI("Netpacket start skipped (core does not expose netpacket interface)");
        return;
    }
    if (sessionActive_) stopSession();
    tellsPeers_ = tellBoth || localClientId == 0;
    sessionActive_ = true;
    coreCb_.start(localClientId, &NetpacketBridge::staticSend, &NetpacketBridge::staticPollReceive);
    LOGI("Netpacket session started (localClientId=%u)", localClientId);
}

void NetpacketBridge::stopSession() {
    if (sessionActive_ && coreCb_.stop) {
        coreCb_.stop();
    }
    sessionActive_ = false;
    std::lock_guard<std::mutex> lock(mutex_);
    while (!incoming_.empty()) incoming_.pop();
    while (!pendingConnects_.empty()) pendingConnects_.pop();
    while (!pendingDisconnects_.empty()) pendingDisconnects_.pop();
    LOGI("Netpacket session stopped");
}

void NetpacketBridge::poll() {
    if (!sessionActive_) return;
    drainIncoming();
    if (coreCb_.poll) {
        coreCb_.poll();
    }
}

void NetpacketBridge::onPeerConnected(uint16_t clientId) {
    std::lock_guard<std::mutex> lock(mutex_);
    pendingConnects_.push(clientId);
}

void NetpacketBridge::onPeerDisconnected(uint16_t clientId) {
    std::lock_guard<std::mutex> lock(mutex_);
    pendingDisconnects_.push(clientId);
}

void NetpacketBridge::enqueueIncomingPacket(uint16_t clientId, const uint8_t *data, size_t len) {
    if (!data || len == 0) return;
    IncomingPacket pkt;
    pkt.clientId = clientId;
    pkt.payload.assign(data, data + len);
    std::lock_guard<std::mutex> lock(mutex_);
    incoming_.push(std::move(pkt));
}

void NetpacketBridge::drainIncoming() {
    std::queue<uint16_t> connects;
    std::queue<uint16_t> disconnects;
    std::queue<IncomingPacket> pkts;
    {
        std::lock_guard<std::mutex> lock(mutex_);
        std::swap(connects, pendingConnects_);
        std::swap(disconnects, pendingDisconnects_);
        std::swap(pkts, incoming_);
    }

    while (!connects.empty()) {
        uint16_t cid = connects.front();
        connects.pop();
        if (tellsPeers_ && coreCb_.connected) coreCb_.connected(cid);
    }

    while (!pkts.empty()) {
        auto &p = pkts.front();
        if (coreCb_.receive) {
            coreCb_.receive(p.payload.data(), p.payload.size(), p.clientId);
        }
        pkts.pop();
    }

    while (!disconnects.empty()) {
        uint16_t cid = disconnects.front();
        disconnects.pop();
        if (coreCb_.disconnected) coreCb_.disconnected(cid);
    }
}

void NetpacketBridge::staticSend(int flags, const void *buf, size_t len, uint16_t clientId) {
    if (gNetpacketBridge.sendCb_ && buf && len > 0) {
        gNetpacketBridge.sendCb_(flags, clientId, buf, len);
    }
}

void NetpacketBridge::staticPollReceive() {
    gNetpacketBridge.drainIncoming();
}
