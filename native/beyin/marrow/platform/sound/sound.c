// SPDX-License-Identifier: MPL-2.0
#include "sound.h"
#include <stdatomic.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#define MAX_SOUNDS 32
#define MAX_SAMPLES (1 << 20)
#define RING 64 // a power of two

typedef engine_sound_Cue Cue;
static engine_sound_Mixer mixer;
static engine_sound_Sound sounds[MAX_SOUNDS];
static float bank[MAX_SAMPLES];
static size_t sound_count, sample_count;
// One thread writes at `written`, the other reads at `taken`, so no lock can make the sound stutter.
static Cue ring[RING];
static atomic_uint written, taken;
static atomic_int trap;
static _Atomic float volume = 1;

int sound_open(ReadAsset read, void *host, float rate, char *error, int size) {
    sample_count = 0;
    atomic_store(&written, 0);
    atomic_store(&taken, 0);
    atomic_store(&trap, 0);
    // One round more than there is room for, which must find nothing.
    for (sound_count = 0; sound_count <= MAX_SOUNDS; sound_count++) {
        char name[64];
        uint32_t length = engine_sound_asset((uint32_t)sound_count, (uint8_t *)name, sizeof name - 1);
        if (render_trapped("engine_sound_asset", error, size)) return 0;
        if (!length) break;
        if (length >= sizeof name) { snprintf(error, size, "the name of sound %u is longer than %d letters", (unsigned)sound_count, (int)sizeof name - 1); return 0; }
        if (sound_count == MAX_SOUNDS) { snprintf(error, size, "the game has more than %d sounds", MAX_SOUNDS); return 0; }
        name[length] = 0;
        size_t bytes = 0;
        unsigned char *file = read(host, name, &bytes);
        if (!file) { snprintf(error, size, "missing sound %s", name); return 0; }
        engine_sound_Sound *s = &sounds[sound_count];
        int32_t count = engine_sound_read((uint32_t)sound_count, file, bytes, s, bank + sample_count, MAX_SAMPLES - sample_count);
        free(file);
        if (render_trapped(name, error, size)) return 0;
        if (count <= 0) { snprintf(error, size, "cannot use sound %s (%d)", name, (int)count); return 0; }
        s->start = (uint32_t)sample_count;
        sample_count += (size_t)count;
    }
    engine_mixer_open(&mixer, rate);
    return !render_trapped("engine_mixer_open", error, size);
}

int sound_frame(State *scene, char *error, int size) {
    Cue cues[16];
    uint32_t count = engine_cues(scene, cues, 16);
    if (render_trapped("engine_cues", error, size)) return 0;
    if (count > 16) count = 16;
    atomic_store_explicit(&volume, engine_volume(scene), memory_order_relaxed);
    if (render_trapped("engine_volume", error, size)) return 0;
    unsigned at = atomic_load_explicit(&written, memory_order_relaxed);
    for (uint32_t i = 0; i < count; i++) {
        if (at - atomic_load_explicit(&taken, memory_order_acquire) == RING) break; // nobody listens
        ring[at % RING] = cues[i];
        atomic_store_explicit(&written, ++at, memory_order_release);
    }
    return 1;
}

void sound_fill(float *out, int frames) {
    Cue cues[RING];
    unsigned at = atomic_load_explicit(&taken, memory_order_relaxed), end = atomic_load_explicit(&written, memory_order_acquire), n = 0;
    while (at != end) cues[n++] = ring[at++ % RING];
    atomic_store_explicit(&taken, at, memory_order_release);
    if (!atomic_load(&trap)) {
        engine_mix(&mixer, sounds, sound_count, bank, sample_count, cues, n, atomic_load_explicit(&volume, memory_order_relaxed), out, (size_t)frames * 2);
        int code = blood_last_trap_code();
        if (!code) return;
        atomic_store(&trap, code);
    }
    memset(out, 0, (size_t)frames * 2 * sizeof *out);
}

int sound_trap(void) { return atomic_load(&trap); }
