// Link cable play between two phones, shared by the cores that support it.
//
// Both phones run both consoles, with the cable simulated between them, and only send each other
// their buttons. The cable itself never crosses the network, so games can't notice any delay:
// a slow connection costs a little input lag instead of a broken link.
//
// Included by one source file of a core. The core fills in linkplay_ops, registers
// linkplay_interface with RETRO_ENVIRONMENT_SET_NETPACKET_INTERFACE, and calls linkplay_frame()
// from retro_run() while linkplay_active().
#ifndef EMBERDECK_LINKPLAY_H
#define EMBERDECK_LINKPLAY_H

#include <stdbool.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#include <unistd.h>

#ifndef RETRO_ENVIRONMENT_SET_NETPACKET_INTERFACE // some cores carry an older libretro.h
#define RETRO_ENVIRONMENT_SET_NETPACKET_INTERFACE 78
#define RETRO_NETPACKET_RELIABLE (1 << 0)
#define RETRO_NETPACKET_FLUSH_HINT (1 << 2)
typedef void (RETRO_CALLCONV *retro_netpacket_send_t)(int flags, const void *buf, size_t len, uint16_t client_id);
typedef void (RETRO_CALLCONV *retro_netpacket_poll_receive_t)(void);
struct retro_netpacket_callback {
	void (RETRO_CALLCONV *start)(uint16_t client_id, retro_netpacket_send_t send_fn, retro_netpacket_poll_receive_t poll_receive_fn);
	void (RETRO_CALLCONV *receive)(const void *buf, size_t len, uint16_t client_id);
	void (RETRO_CALLCONV *stop)(void);
	void (RETRO_CALLCONV *poll)(void);
	bool (RETRO_CALLCONV *connected)(uint16_t client_id);
	void (RETRO_CALLCONV *disconnected)(uint16_t client_id);
	const char *protocol_version;
};
#endif

#define LINKPLAY_EXPORT __attribute__((visibility("default"))) __attribute__((used))
#define LINKPLAY_PROTOCOL "emberdeck-link-1"
#define LINKPLAY_RING 256
#define LINKPLAY_MIN_DELAY 2
#define LINKPLAY_MAX_DELAY 14
#define LINKPLAY_PINGS 12
#define LINKPLAY_HASH_EVERY 60
#define LINKPLAY_MAX_RESYNCS 5

typedef struct {
	uint32_t core;                                              // must match on both phones
	uint32_t (*game)(void);                                     // checksum of the running game
	bool (*open)(int local, const void* rom, size_t size);      // makes the second console; rom is NULL if both play the same game
	uint8_t* (*save)(size_t* size);                             // this phone's console, to be freed by the caller
	bool (*begin)(const uint8_t* const state[2], const size_t size[2]); // loads both consoles and plugs in the cable
	void (*tick)(const uint16_t keys[2]);                       // runs both consoles for one frame
	uint32_t (*hash)(void);                                     // of both consoles' memory
	void (*close)(void);                                        // unplugs the cable; this phone's console plays on
} linkplay_ops;

enum { // what emberdeck_link_status() reports; the app shows a text for each
	LINKPLAY_OFF = 0,
	LINKPLAY_CONNECTING = 1,
	LINKPLAY_PLAYING = 2,
	LINKPLAY_WAITING = 3,
	LINKPLAY_NEEDS_GAME = 4,
	LINKPLAY_DIFFERENT_CORE = 5,
	LINKPLAY_FAILED = 6,
};
enum { LINKPLAY_IDLE, LINKPLAY_ADVANCED, LINKPLAY_STALLED }; // results of linkplay_frame()
enum { LP_HELLO = 1, LP_PING, LP_PONG, LP_STATE, LP_INPUT, LP_HASH };
enum { LP_OFF, LP_GREETING, LP_PINGING, LP_SYNCING, LP_PLAYING, LP_BROKEN };

static struct {
	linkplay_ops ops;
	retro_netpacket_send_t send;
	retro_netpacket_poll_receive_t poll;
	int phase, local, status;
	uint16_t peer;
	bool opened, greeted;
	uint32_t peerCore, peerGame;
	const void* partnerRom;
	size_t partnerRomSize;

	int pings;
	uint32_t rtt[LINKPLAY_PINGS];
	uint32_t pingSent;

	uint8_t gen, peerGen;              // which exchange of states we are playing from
	uint8_t* own; size_t ownSize;
	uint8_t* theirs; size_t theirsSize;

	uint32_t tick, sentTo;             // next frame to run, and the first one our buttons weren't sent for
	int delay;
	uint16_t ownKeys[LINKPLAY_RING], theirKeys[LINKPLAY_RING];
	uint32_t theirsTo;                 // first frame we don't have their buttons for
	int lead, peerLead, sinceSkip;     // which phone is ahead, in frames
	int stalls; uint32_t stalledTick, stallWindow;
	uint32_t stallSince;
	uint32_t ownHash, ownHashTick, peerHash, peerHashTick;
	int resyncs; uint32_t resyncAt;
} lp;

static uint32_t lp_now(void) { // milliseconds
	struct timespec t;
	clock_gettime(CLOCK_MONOTONIC, &t);
	return (uint32_t) (t.tv_sec * 1000 + t.tv_nsec / 1000000);
}
static void lp_put32(uint8_t* p, uint32_t v) { p[0] = v; p[1] = v >> 8; p[2] = v >> 16; p[3] = v >> 24; }
static uint32_t lp_get32(const uint8_t* p) { return p[0] | p[1] << 8 | p[2] << 16 | (uint32_t) p[3] << 24; }
static uint32_t linkplay_hash(uint32_t h, const void* data, size_t size) {
	const uint8_t* p = (const uint8_t*) data;
	uint64_t x = h ^ 0x9E3779B97F4A7C15ull;
	for (; size >= 8; size -= 8, p += 8) { uint64_t w; memcpy(&w, p, 8); x = (x ^ w) * 0x100000001B3ull; x ^= x >> 29; }
	for (; size; --size) x = (x ^ *p++) * 0x100000001B3ull;
	return (uint32_t) (x ^ x >> 32);
}

static void lp_post(const void* data, size_t size) {
	if (lp.send) lp.send(RETRO_NETPACKET_RELIABLE | RETRO_NETPACKET_FLUSH_HINT, data, size, lp.peer);
}
static void lp_ping(void) {
	uint8_t m[5] = { LP_PING };
	lp.pingSent = lp_now();
	lp_put32(m + 1, lp.pings);
	lp_post(m, sizeof(m));
}

// Sends this phone's console. Both phones then load the same two consoles and start counting from 0.
static void lp_sync(uint8_t gen) {
	lp.phase = LP_SYNCING;
	lp.status = LINKPLAY_CONNECTING;
	lp.gen = gen;
	free(lp.own);
	lp.own = lp.ops.save(&lp.ownSize);
	if (!lp.own) { lp.phase = LP_BROKEN; lp.status = LINKPLAY_FAILED; return; }
	uint8_t* m = (uint8_t*) malloc(lp.ownSize + 3);
	m[0] = LP_STATE; m[1] = gen; m[2] = (uint8_t) lp.delay;
	memcpy(m + 3, lp.own, lp.ownSize);
	lp_post(m, lp.ownSize + 3);
	free(m);
}
static void lp_resync(void) {
	if (lp_now() - lp.resyncAt > 60000) lp.resyncs = 0;
	lp.resyncAt = lp_now();
	if (++lp.resyncs > LINKPLAY_MAX_RESYNCS) { lp.phase = LP_BROKEN; lp.status = LINKPLAY_FAILED; return; }
	lp_sync(lp.gen + 1);
}
static void lp_compare(void) {
	if (lp.phase == LP_PLAYING && lp.ownHashTick && lp.ownHashTick == lp.peerHashTick && lp.ownHash != lp.peerHash) lp_resync();
}

static void lp_start(uint16_t id, retro_netpacket_send_t send, retro_netpacket_poll_receive_t poll) {
	linkplay_ops ops = lp.ops;
	const void* rom = lp.partnerRom;
	size_t romSize = lp.partnerRomSize;
	memset(&lp, 0, sizeof(lp));
	lp.ops = ops; lp.partnerRom = rom; lp.partnerRomSize = romSize;
	lp.send = send; lp.poll = poll;
	lp.local = id ? 1 : 0;
	lp.peer = id ? 0 : 1;
	lp.phase = LP_GREETING;
	lp.status = LINKPLAY_CONNECTING;
}
static void lp_stop(void) {
	if (lp.opened) lp.ops.close();
	free(lp.own); free(lp.theirs);
	lp.own = lp.theirs = NULL;
	lp.opened = false;
	lp.send = NULL; lp.poll = NULL;
	lp.phase = LP_OFF;
	if (lp.status < LINKPLAY_NEEDS_GAME) lp.status = LINKPLAY_OFF;
}
static bool lp_connected(uint16_t id) {
	(void) id;
	uint8_t m[9] = { LP_HELLO };
	lp_put32(m + 1, lp.ops.core);
	lp_put32(m + 5, lp.ops.game());
	lp_post(m, sizeof(m));
	return true;
}
static void lp_disconnected(uint16_t id) { (void) id; lp_stop(); }

static void lp_receive(const void* data, size_t size, uint16_t id) {
	const uint8_t* m = (const uint8_t*) data;
	(void) id;
	if (lp.phase == LP_OFF || size < 5) return;
	switch (m[0]) {
	case LP_HELLO:
		if (size < 9) return;
		lp.peerCore = lp_get32(m + 1);
		lp.peerGame = lp_get32(m + 5);
		lp.greeted = true;
		break;
	case LP_PING: {
		uint8_t r[5];
		memcpy(r, m, 5);
		r[0] = LP_PONG;
		lp_post(r, sizeof(r));
		break;
	}
	case LP_PONG:
		if (lp.phase != LP_PINGING || lp_get32(m + 1) != (uint32_t) lp.pings) return;
		lp.rtt[lp.pings++] = lp_now() - lp.pingSent;
		if (lp.pings < LINKPLAY_PINGS) lp_ping();
		break;
	case LP_STATE: {
		int delay = m[2];
		if (delay > LINKPLAY_MAX_DELAY) return;
		free(lp.theirs);
		lp.theirsSize = size - 3;
		lp.theirs = (uint8_t*) malloc(lp.theirsSize);
		memcpy(lp.theirs, m + 3, lp.theirsSize);
		lp.peerGen = m[1];
		lp.theirsTo = delay; // nobody presses anything until the first buttons can arrive
		memset(lp.theirKeys, 0, sizeof(lp.theirKeys));
		lp.peerHashTick = 0;
		break;
	}
	case LP_INPUT: { // gen, frame, buttons, the sender's frame, and how far ahead it thinks it is
		if (size < 13 || m[1] != lp.peerGen) return;
		uint32_t at = lp_get32(m + 2);
		if (at != lp.theirsTo || at >= lp.tick + LINKPLAY_RING) return;
		lp.theirKeys[at % LINKPLAY_RING] = m[6] | m[7] << 8;
		++lp.theirsTo;
		lp.lead = (int) (lp.tick - lp_get32(m + 8));
		lp.peerLead = (int8_t) m[12];
		break;
	}
	case LP_HASH:
		if (size < 10 || m[1] != lp.gen) return;
		lp.peerHashTick = lp_get32(m + 2);
		lp.peerHash = lp_get32(m + 6);
		lp_compare();
		break;
	}
}

static void lp_begin(void) {
	const uint8_t* state[2];
	size_t size[2];
	state[lp.local] = lp.own; size[lp.local] = lp.ownSize;
	state[!lp.local] = lp.theirs; size[!lp.local] = lp.theirsSize;
	bool ok = lp.ops.begin(state, size);
	free(lp.own); free(lp.theirs);
	lp.own = lp.theirs = NULL;
	if (!ok) { lp.phase = LP_BROKEN; lp.status = LINKPLAY_FAILED; return; }
	lp.tick = 0;
	lp.sentTo = lp.delay;
	memset(lp.ownKeys, 0, sizeof(lp.ownKeys));
	lp.lead = lp.peerLead = lp.sinceSkip = 0;
	lp.stalls = 0; lp.stallWindow = 0; lp.stalledTick = UINT32_MAX;
	lp.ownHashTick = 0;
	lp.stallSince = lp_now();
	lp.phase = LP_PLAYING;
	lp.status = LINKPLAY_PLAYING;
}

// Moves the set-up along; every answer is awaited for a moment, so that it doesn't take a frame each
static void lp_setup(void) {
	const uint32_t start = lp_now();
	do {
		lp.poll();
		if (lp.phase == LP_GREETING && lp.greeted) {
			const bool same = lp.peerGame == lp.ops.game();
			if (lp.peerCore != lp.ops.core) { lp.phase = LP_BROKEN; lp.status = LINKPLAY_DIFFERENT_CORE; return; }
			if (!same && !lp.partnerRom) { lp.phase = LP_BROKEN; lp.status = LINKPLAY_NEEDS_GAME; return; }
			if (!lp.ops.open(lp.local, same ? NULL : lp.partnerRom, same ? 0 : lp.partnerRomSize)) {
				lp.phase = LP_BROKEN; lp.status = LINKPLAY_FAILED; return;
			}
			lp.opened = true;
			lp.phase = LP_PINGING;
			lp_ping();
		}
		if (lp.phase == LP_PINGING && lp.pings == LINKPLAY_PINGS) {
			int i, j; // the third slowest answer, so that one hiccup doesn't count
			for (i = 1; i < LINKPLAY_PINGS; ++i) for (j = i; j && lp.rtt[j] < lp.rtt[j - 1]; --j) {
				uint32_t t = lp.rtt[j]; lp.rtt[j] = lp.rtt[j - 1]; lp.rtt[j - 1] = t;
			}
			lp.delay = 2 + (int) (lp.rtt[LINKPLAY_PINGS - 3] / 2 / 16);
			if (lp.delay < LINKPLAY_MIN_DELAY) lp.delay = LINKPLAY_MIN_DELAY;
			if (lp.delay > LINKPLAY_MAX_DELAY - 4) lp.delay = LINKPLAY_MAX_DELAY - 4;
			lp_sync(1);
		}
		if (lp.phase == LP_SYNCING && lp.theirs && lp.peerGen == lp.gen) { lp_begin(); return; }
		if (lp.phase == LP_SYNCING && lp.theirs && (int8_t) (lp.peerGen - lp.gen) > 0) { lp_sync(lp.peerGen); }
		if (lp.phase == LP_BROKEN || lp.phase == LP_OFF) return;
		usleep(500);
	} while (lp_now() - start < 10);
}

static bool linkplay_active(void) { return lp.phase != LP_OFF; }

static int linkplay_frame(uint16_t keys) {
	if (lp.phase == LP_BROKEN) return LINKPLAY_IDLE;
	if (lp.phase != LP_PLAYING) {
		lp_setup();
		return lp.phase == LP_BROKEN || lp.phase == LP_OFF ? LINKPLAY_IDLE : LINKPLAY_STALLED;
	}
	lp.poll();
	if (lp.phase != LP_PLAYING) return lp.phase == LP_OFF ? LINKPLAY_IDLE : LINKPLAY_STALLED;
	if (lp.theirs) { // the other phone wants to start again from fresh states
		lp_sync(lp.peerGen);
		return LINKPLAY_STALLED;
	}

	while (lp.sentTo < lp.tick + lp.delay) {
		uint8_t m[13] = { LP_INPUT, lp.gen };
		lp_put32(m + 2, lp.sentTo);
		m[6] = keys; m[7] = keys >> 8;
		lp_put32(m + 8, lp.tick);
		m[12] = (uint8_t) (int8_t) (lp.lead > 100 ? 100 : lp.lead < -100 ? -100 : lp.lead);
		lp_post(m, sizeof(m));
		lp.ownKeys[lp.sentTo++ % LINKPLAY_RING] = keys;
	}

	// The phone that is ahead lets the other catch up, or it would forever run into missing buttons
	if (++lp.sinceSkip > 20 && lp.lead - lp.peerLead >= 3) {
		lp.sinceSkip = 0;
		return LINKPLAY_STALLED;
	}

	const uint32_t start = lp_now();
	while (lp.theirsTo <= lp.tick) {
		if (lp_now() - start >= 6) {
			if (lp.stalledTick != lp.tick) { lp.stalledTick = lp.tick; ++lp.stalls; }
			if (lp_now() - lp.stallSince > 700) lp.status = LINKPLAY_WAITING;
			return LINKPLAY_STALLED;
		}
		usleep(300);
		lp.poll();
		if (lp.phase != LP_PLAYING) return lp.phase == LP_OFF ? LINKPLAY_IDLE : LINKPLAY_STALLED;
		if (lp.theirs) return LINKPLAY_STALLED; // new states came in; the next call deals with them
	}
	lp.status = LINKPLAY_PLAYING;
	lp.stallSince = lp_now();

	uint16_t both[2];
	both[lp.local] = lp.ownKeys[lp.tick % LINKPLAY_RING];
	both[!lp.local] = lp.theirKeys[lp.tick % LINKPLAY_RING];
	lp.ops.tick(both);
	++lp.tick;

	if (lp.tick - lp.stallWindow >= 180) { // stutters often: trade a frame of delay for smoothness
		if (lp.stalls > 5 && lp.delay < LINKPLAY_MAX_DELAY) ++lp.delay;
		lp.stalls = 0;
		lp.stallWindow = lp.tick;
	}
	if (lp.tick % LINKPLAY_HASH_EVERY == 0) {
		uint8_t m[10] = { LP_HASH, lp.gen };
		lp.ownHash = lp.ops.hash();
		lp.ownHashTick = lp.tick;
		lp_put32(m + 2, lp.tick);
		lp_put32(m + 6, lp.ownHash);
		lp_post(m, sizeof(m));
		lp_compare();
	}
	return LINKPLAY_ADVANCED;
}

static const struct retro_netpacket_callback linkplay_interface = {
	lp_start, lp_receive, lp_stop, NULL, lp_connected, lp_disconnected, LINKPLAY_PROTOCOL,
};

// The app looks these up by name
LINKPLAY_EXPORT int emberdeck_link_status(void) { return lp.status; }
LINKPLAY_EXPORT int emberdeck_link_delay(void) { return lp.phase == LP_PLAYING ? lp.delay : 0; }
LINKPLAY_EXPORT int emberdeck_link_resyncs(void) { return lp.resyncs; }
// The other phone's game, if it is a different one. Must stay in memory until the link ends.
LINKPLAY_EXPORT void emberdeck_link_partner_game(const void* rom, size_t size) { lp.partnerRom = rom; lp.partnerRomSize = size; }

#endif
