// Link cable play for SameBoy: runs the other phone's Game Boy next to ours with a cable between them.
// Included by libretro/libretro.c, whose variables it uses. gameboy[0] stays this phone's console.
#include "linkplay.h"

static GB_gameboy_t *link_gb[2];                 // both consoles, in the order of the cable
static uint32_t link_game_crc;
static const uint8_t *link_rom;                  // the other console's game
static size_t link_rom_size;
static int link_mirror_model = -1;
static bool link_wire[2];                        // the bit each console is sending
static int32_t link_behind[2];                   // cycles each console still has to run
static uint32_t link_frame[MAX_VIDEO_PIXELS];    // our last finished picture; frames end at any point of a tick
static uint32_t link_mirror_frame[MAX_VIDEO_PIXELS];

static uint32_t link_crc32(const uint8_t *data, size_t size)
{
    uint32_t crc = ~0u;
    while (size--) {
        crc ^= *data++;
        for (int i = 0; i < 8; i++) crc = crc >> 1 ^ (crc & 1 ? 0xEDB88320u : 0);
    }
    return ~crc;
}

static uint32_t link_game(void) { return link_game_crc; }
static int link_index(GB_gameboy_t *gb) { return gb == link_gb[1]; }

static void link_serial_start(GB_gameboy_t *gb, bool bit) { link_wire[link_index(gb)] = bit; }
static bool link_serial_end(GB_gameboy_t *gb)
{
    GB_gameboy_t *other = link_gb[!link_index(gb)];
    bool ret = GB_serial_get_data_bit(other);
    GB_serial_set_data_bit(other, link_wire[link_index(gb)]);
    return ret;
}
static void link_infrared(GB_gameboy_t *gb, bool on) { GB_set_infrared_input(link_gb[!link_index(gb)], on); }

static void link_vblank(GB_gameboy_t *gb, GB_vblank_type_t type)
{
    vblank1(gb, type);
    memcpy(link_frame, frame_buf, sizeof(link_frame));
}
static void link_mirror_vblank(GB_gameboy_t *gb, GB_vblank_type_t type) {}

static void link_plug(bool on)
{
    for (int i = 0; i < 2; i++) {
        if (!GB_is_inited(link_gb[i])) continue;
        GB_set_serial_transfer_bit_start_callback(link_gb[i], on? link_serial_start : NULL);
        GB_set_serial_transfer_bit_end_callback(link_gb[i], on? link_serial_end : NULL);
        GB_set_infrared_callback(link_gb[i], on? link_infrared : NULL);
        if (!on) {
            GB_set_infrared_input(link_gb[i], false);
            GB_disconnect_serial(link_gb[i]);
        }
    }
}

static void link_close(void)
{
    link_plug(false);
    if (GB_is_inited(&gameboy[1])) GB_free(&gameboy[1]);
    link_mirror_model = -1;
    GB_random_set_enabled(true);
    GB_set_rtc_mode(&gameboy[0], GB_RTC_MODE_SYNC_TO_HOST);
    GB_set_cheats_enabled(&gameboy[0], true);
    GB_set_vblank_callback(&gameboy[0], (GB_vblank_callback_t)vblank1);
}

static bool link_open(int local, const void *rom, size_t size)
{
    size_t own_size;
    uint16_t bank;
    link_rom = rom? rom : GB_get_direct_access(&gameboy[0], GB_DIRECT_ACCESS_ROM, &own_size, &bank);
    link_rom_size = rom? size : own_size;
    link_gb[local] = &gameboy[0];
    link_gb[!local] = &gameboy[1];
    memcpy(link_frame, frame_buf, sizeof(link_frame));
    return check_rom_header(link_rom, link_rom_size) != ROM_TYPE_INVALID;
}

static uint8_t *link_save(size_t *size)
{
    *size = 4 + GB_get_save_state_size(&gameboy[0]);
    uint8_t *out = malloc(*size);
    lp_put32(out, GB_get_model(&gameboy[0]));
    GB_save_state_to_buffer(&gameboy[0], out + 4);
    return out;
}

static bool link_begin(const uint8_t *const state[2], const size_t size[2])
{
    link_plug(false);
    GB_random_set_enabled(false);
    for (int i = 0; i < 2; i++) {
        GB_gameboy_t *gb = link_gb[i];
        if (size[i] < 5) return false;
        int model = lp_get32(state[i]);
        if (gb == &gameboy[1] && model != link_mirror_model) {
            if (GB_is_inited(gb)) GB_free(gb);
            GB_init(gb, model);
            link_mirror_model = model;
            GB_set_boot_rom_load_callback(gb, boot_rom_load);
            GB_set_pixels_output(gb, link_mirror_frame);
            GB_set_rgb_encode_callback(gb, rgb_encode);
            GB_set_rendering_disabled(gb, true);
            GB_set_vblank_callback(gb, link_mirror_vblank);
            GB_load_rom_from_buffer(gb, link_rom, link_rom_size);
        }
        // Anything that could differ between the phones is switched off
        GB_set_cheats_enabled(gb, false);
        GB_set_emulate_joypad_bouncing(gb, false);
        GB_set_rtc_mode(gb, GB_RTC_MODE_ACCURATE);
        GB_reset(gb); // so that nothing is left over that a state doesn't cover
        if (GB_load_state_from_buffer(gb, state[i] + 4, size[i] - 4)) return false;
        GB_set_infrared_input(gb, false);
        link_behind[i] = 0;
        link_wire[i] = true;
    }
    GB_set_vblank_callback(&gameboy[0], link_vblank);
    retro_set_memory_maps();
    link_plug(true);
    return true;
}

static void link_keys(GB_gameboy_t *gb, uint16_t mask)
{
    static const uint8_t map[][2] = {
        {GB_KEY_RIGHT, RETRO_DEVICE_ID_JOYPAD_RIGHT}, {GB_KEY_LEFT, RETRO_DEVICE_ID_JOYPAD_LEFT},
        {GB_KEY_UP, RETRO_DEVICE_ID_JOYPAD_UP}, {GB_KEY_DOWN, RETRO_DEVICE_ID_JOYPAD_DOWN},
        {GB_KEY_A, RETRO_DEVICE_ID_JOYPAD_A}, {GB_KEY_B, RETRO_DEVICE_ID_JOYPAD_B},
        {GB_KEY_SELECT, RETRO_DEVICE_ID_JOYPAD_SELECT}, {GB_KEY_START, RETRO_DEVICE_ID_JOYPAD_START},
    };
    for (unsigned i = 0; i < 8; i++) GB_set_key_state(gb, map[i][0], mask >> map[i][1] & 1);
}

static void link_tick(const uint16_t keys[2])
{
    for (int i = 0; i < 2; i++) {
        link_keys(link_gb[i], keys[i]);
        link_behind[i] += 70224 * 2; // one frame, in the 8 MHz steps GB_run() counts in
    }
    while (link_behind[0] > 0 || link_behind[1] > 0) {
        int i = link_behind[1] > link_behind[0];
        link_behind[i] -= GB_run(link_gb[i]);
    }
}

static uint32_t link_hash(void)
{
    static const GB_direct_access_t parts[] = {GB_DIRECT_ACCESS_RAM, GB_DIRECT_ACCESS_HRAM, GB_DIRECT_ACCESS_CART_RAM};
    uint32_t h = 0;
    for (int i = 0; i < 2; i++) {
        for (unsigned p = 0; p < 3; p++) {
            size_t size = 0;
            uint16_t bank;
            void *data = GB_get_direct_access(link_gb[i], parts[p], &size, &bank);
            if (data) h = linkplay_hash(h, data, size);
        }
    }
    return h;
}

static uint16_t link_read_keys(void)
{
    uint16_t mask = 0;
    input_poll_cb();
    if (libretro_supports_bitmasks) return input_state_cb(0, RETRO_DEVICE_JOYPAD, 0, RETRO_DEVICE_ID_JOYPAD_MASK);
    for (unsigned i = 0; i <= RETRO_DEVICE_ID_JOYPAD_R3; i++) {
        if (input_state_cb(0, RETRO_DEVICE_JOYPAD, 0, i)) mask |= 1 << i;
    }
    return mask;
}

static void link_setup(const uint8_t *rom, size_t size)
{
    link_game_crc = link_crc32(rom, size);
    lp.ops = (linkplay_ops) {
        .core = 0x53424F01, .game = link_game, .open = link_open, .save = link_save,
        .begin = link_begin, .tick = link_tick, .hash = link_hash, .close = link_close,
    };
    environ_cb(RETRO_ENVIRONMENT_SET_NETPACKET_INTERFACE, (void *)&linkplay_interface);
}

static bool link_on(void) { return linkplay_active(); }

// Runs one frame of a linked game. False: there is no link, so the game plays on as usual.
static bool link_run(void)
{
    if (!linkplay_active()) return false;
    unsigned width = GB_get_screen_width(&gameboy[0]), height = GB_get_screen_height(&gameboy[0]);
    switch (linkplay_frame(link_read_keys())) {
        case LINKPLAY_ADVANCED:
            video_cb(link_frame, width, height, width * sizeof(uint32_t));
            break;
        case LINKPLAY_STALLED:
            video_cb(NULL, width, height, width * sizeof(uint32_t));
            break;
        default:
            return false;
    }
    upload_output_audio_buffer();
    initialized = true;
    return true;
}
