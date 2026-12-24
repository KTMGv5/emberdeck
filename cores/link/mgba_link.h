// Link cable play for mGBA: runs the other phone's GBA next to ours, joined by mGBA's own cable
// emulation. Included by src/platform/libretro/libretro.c, whose variables it uses.
#include "linkplay.h"

#include <mgba/internal/gba/sio/lockstep.h>
#include <mgba/internal/gba/video.h>

struct LinkUser { struct mLockstepUser d; int id; };

static struct mCore* linkMirror;                  // the other phone's console
static struct mCore* linkCores[2];                // both, in the order of the cable
static struct GBASIOLockstepCoordinator linkCable;
static struct GBASIOLockstepDriver linkPlugs[2];
static struct LinkUser linkUsers[2];
static bool linkPlugged, linkAsleep[2];
static uint32_t linkClock[2];
static int32_t linkBehind[2];                     // cycles each console still has to run
static mColor* linkMirrorVideo;
static mColor* linkFrame;                         // our last finished picture; frames end at any point of a tick
static void* linkMirrorSave;
static struct mCoreCallbacks linkCallbacks;
static bool linkCallbacksAdded;

static void _linkSleep(struct mLockstepUser* u) { linkAsleep[((struct LinkUser*) u)->id] = true; }
static void _linkWake(struct mLockstepUser* u) { linkAsleep[((struct LinkUser*) u)->id] = false; }
static int _linkId(struct mLockstepUser* u) { return ((struct LinkUser*) u)->id; }
static struct GBA* _linkGba(struct mCore* c) { return c->board; }

static void _linkFrameEnded(void* context) {
	UNUSED(context);
	if (linkFrame) memcpy(linkFrame, outputBuffer, VIDEO_BUFF_SIZE);
}

static uint32_t _linkGame(void) { return _linkGba(core)->romCrc32; }

static void _linkUnplug(void) {
	if (!linkPlugged) return;
	linkPlugged = false;
	linkCores[1]->setPeripheral(linkCores[1], mPERIPH_GBA_LINK_PORT, NULL);
	linkCores[0]->setPeripheral(linkCores[0], mPERIPH_GBA_LINK_PORT, NULL);
	GBASIOLockstepCoordinatorDeinit(&linkCable);
}

// Cheats would change only one of the two copies of a console
static void _linkCheats(bool enabled) {
	struct mCheatDevice* device = core->cheatDevice(core);
	size_t i;
	for (i = 0; i < mCheatSetsSize(&device->cheats); ++i) {
		struct mCheatSet* set = *mCheatSetsGetPointer(&device->cheats, i);
		set->enabled = enabled;
		if (set->refresh) set->refresh(set, device);
	}
}

static void _linkClose(void) {
	_linkUnplug();
	if (linkMirror) {
		mCoreConfigDeinit(&linkMirror->config);
		linkMirror->deinit(linkMirror);
		linkMirror = NULL;
	}
	if (linkMirrorSave) mappedMemoryFree(linkMirrorSave, GBA_SIZE_FLASH1M);
	free(linkMirrorVideo);
	free(linkFrame);
	linkMirrorSave = NULL;
	linkMirrorVideo = linkFrame = NULL;
	core->rtc.override = RTC_NO_OVERRIDE;
	core->setPeripheral(core, mPERIPH_ROTATION, &rotation);
	core->setPeripheral(core, mPERIPH_GBA_LUMINANCE, &lux);
	core->reloadConfigOption(core, "allowOpposingDirections", NULL);
	_linkGba(core)->idleOptimization = IDLE_LOOP_REMOVE;
	_linkCheats(true);
}

static bool _linkOpen(int local, const void* rom, size_t size) {
	struct GBA* own = _linkGba(core);
	if (deferredSetup) _doDeferredSetup();
	if (!rom) { rom = own->memory.rom; size = own->memory.romSize; }
	struct VFile* vf = VFileFromConstMemory(rom, size);
	if (!vf) return false;
	linkMirror = mCoreFindVF(vf);
	if (!linkMirror || linkMirror->platform(linkMirror) != mPLATFORM_GBA) {
		linkMirror = NULL;
		vf->close(vf);
		return false;
	}
	mCoreInitConfig(linkMirror, NULL);
	linkMirror->init(linkMirror);
	linkMirrorVideo = calloc(1, VIDEO_BUFF_SIZE);
	linkFrame = malloc(VIDEO_BUFF_SIZE);
	memcpy(linkFrame, outputBuffer, VIDEO_BUFF_SIZE);
	linkMirror->setVideoBuffer(linkMirror, linkMirrorVideo, VIDEO_WIDTH_MAX);
	struct mCore* self = core;
	core = linkMirror;
	_reloadSettings();
	core = self;
	linkMirror->loadROM(linkMirror, vf);
	if (own->biosVf) {
		struct VFile* bios = VFileFromConstMemory(own->memory.bios, GBA_SIZE_BIOS);
		linkMirror->loadBIOS(linkMirror, bios, 0);
	}
	linkMirrorSave = anonymousMemoryMap(GBA_SIZE_FLASH1M);
	memset(linkMirrorSave, 0xFF, GBA_SIZE_FLASH1M);
	linkMirror->reset(linkMirror);
	linkMirror->loadSave(linkMirror, VFileFromMemory(linkMirrorSave, GBA_SIZE_FLASH1M));
	linkCores[local] = core;
	linkCores[!local] = linkMirror;
	if (!linkCallbacksAdded) {
		linkCallbacks.videoFrameEnded = _linkFrameEnded;
		core->addCoreCallbacks(core, &linkCallbacks);
		linkCallbacksAdded = true;
	}
	return true;
}

// The clock is sent as the time the player reads on the wall, so that time zones don't matter
static int64_t _linkTimeZone(void) {
	time_t now = time(NULL);
	struct tm date;
	localtime_r(&now, &date);
	return date.tm_gmtoff;
}

#define LINK_BLOB_HEADER 12
static uint8_t* _linkSave(size_t* size) {
	struct VFile* vf = VFileMemChunk(NULL, 0);
	uint8_t* out = NULL;
	if (mCoreSaveStateNamed(core, vf, 0)) {
		const size_t state = vf->size(vf);
		const int64_t wall = time(NULL) + _linkTimeZone();
		*size = LINK_BLOB_HEADER + GBA_SIZE_FLASH1M + state;
		out = malloc(*size);
		lp_put32(out, _linkGba(core)->biosChecksum);
		lp_put32(out + 4, (uint32_t) wall);
		lp_put32(out + 8, (uint32_t) (wall >> 32));
		memcpy(out + LINK_BLOB_HEADER, savedata, GBA_SIZE_FLASH1M);
		vf->seek(vf, 0, SEEK_SET);
		vf->read(vf, out + LINK_BLOB_HEADER + GBA_SIZE_FLASH1M, state);
	}
	vf->close(vf);
	return out;
}

static bool _linkBegin(const uint8_t* const state[2], const size_t size[2]) {
	int i;
	_linkUnplug();
	_linkCheats(false);
	for (i = 0; i < 2; ++i) {
		struct mCore* c = linkCores[i];
		struct GBA* gba = _linkGba(c);
		if (size[i] <= LINK_BLOB_HEADER + GBA_SIZE_FLASH1M || lp_get32(state[i]) != gba->biosChecksum) return false;
		// Anything that could differ between the phones is switched off
		c->setPeripheral(c, mPERIPH_ROTATION, NULL);
		c->setPeripheral(c, mPERIPH_GBA_LUMINANCE, NULL);
		gba->idleOptimization = IDLE_LOOP_IGNORE;
		gba->allowOpposingDirections = true;
		gba->video.frameskip = 0;
		memcpy(c == core ? savedata : linkMirrorSave, state[i] + LINK_BLOB_HEADER, GBA_SIZE_FLASH1M);
		c->reset(c); // so that nothing is left over that a state doesn't cover
		const size_t skip = LINK_BLOB_HEADER + GBA_SIZE_FLASH1M;
		struct VFile* vf = VFileFromConstMemory(state[i] + skip, size[i] - skip);
		const bool ok = mCoreLoadStateNamed(c, vf, 0);
		vf->close(vf);
		if (!ok) return false;
		gba->idleOptimization = IDLE_LOOP_IGNORE;
		const int64_t wall = lp_get32(state[i] + 4) | (int64_t) lp_get32(state[i] + 8) << 32;
		c->rtc.override = RTC_FAKE_EPOCH;
		c->rtc.value = (wall - _linkTimeZone()) * 1000LL - c->frameCounter(c) * (c->frameCycles(c) * 1000LL) / c->frequency(c);
	}
	_setupMaps(core);
	GBASIOLockstepCoordinatorInit(&linkCable);
	for (i = 0; i < 2; ++i) {
		linkUsers[i].d = (struct mLockstepUser) { .sleep = _linkSleep, .wake = _linkWake, .requestedId = _linkId };
		linkUsers[i].id = i;
		linkAsleep[i] = false;
		GBASIOLockstepDriverCreate(&linkPlugs[i], &linkUsers[i].d);
		GBASIOLockstepCoordinatorAttach(&linkCable, &linkPlugs[i]);
	}
	linkPlugged = true;
	for (i = 0; i < 2; ++i) {
		linkCores[i]->setPeripheral(linkCores[i], mPERIPH_GBA_LINK_PORT, &linkPlugs[i].d);
		linkClock[i] = mTimingCurrentTime(&_linkGba(linkCores[i])->timing);
		linkBehind[i] = 0;
	}
	return true;
}

static void _linkTick(const uint16_t keys[2]) {
	int i;
	long guard;
	for (i = 0; i < 2; ++i) {
		linkCores[i]->setKeys(linkCores[i], keys[i]);
		linkBehind[i] += VIDEO_TOTAL_LENGTH;
	}
	_linkGba(linkMirror)->video.frameskipCounter = 1 << 20; // nobody sees its picture
	for (guard = 0; guard < 4000000; ++guard) {
		if (linkBehind[0] <= 0 && linkBehind[1] <= 0) break;
		// The one further behind goes first, unless it waits for the other
		i = linkBehind[1] > linkBehind[0];
		if (linkAsleep[i]) i = !i;
		if (linkAsleep[i]) { linkAsleep[0] = linkAsleep[1] = false; }
		linkCores[i]->runLoop(linkCores[i]);
		const uint32_t now = mTimingCurrentTime(&_linkGba(linkCores[i])->timing);
		linkBehind[i] -= (int32_t) (now - linkClock[i]);
		linkClock[i] = now;
	}
	mAudioBufferClear(linkMirror->getAudioBuffer(linkMirror));
}

static uint32_t _linkHash(void) {
	uint32_t h = 0;
	int i;
	for (i = 0; i < 2; ++i) {
		struct GBA* gba = _linkGba(linkCores[i]);
		h = linkplay_hash(h, gba->memory.wram, GBA_SIZE_EWRAM);
		h = linkplay_hash(h, gba->memory.iwram, GBA_SIZE_IWRAM);
	}
	return h;
}

static void _linkSetup(void) {
	lp.ops = (linkplay_ops) {
		.core = 0x4D474201, .game = _linkGame, .open = _linkOpen, .save = _linkSave,
		.begin = _linkBegin, .tick = _linkTick, .hash = _linkHash, .close = _linkClose,
	};
	linkCallbacksAdded = false;
	environCallback(RETRO_ENVIRONMENT_SET_NETPACKET_INTERFACE, (void*) &linkplay_interface);
}
