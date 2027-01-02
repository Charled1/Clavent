// SPDX-License-Identifier: MPL-2.0
// Loads the core's sounds and carries cues to the audio thread. Shared by every host.
#pragma once
#include "render.h"

// Reads every sound. `rate` is samples a second. Returns 0 after writing the reason to `error`.
// Call it while no audio thread runs.
int sound_open(ReadAsset read, void *host, float rate, char *error, int size);
// Scene thread, once a frame after `render_frame`: hands over what the scene wants to play.
int sound_frame(State *scene, char *error, int size);
// Audio thread: writes `frames` pairs of left and right.
void sound_fill(float *out, int frames);
// The trap that silenced the audio thread, or zero.
int sound_trap(void);
