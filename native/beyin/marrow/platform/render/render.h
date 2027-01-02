// SPDX-License-Identifier: MPL-2.0
// Draws the core's meshes. Shared by every host: OpenGL ES 3.0 on Android, OpenGL 3.3 on desktop.
#pragma once
#include "engine.h"

// The scene's memory, `engine_state_size()` bytes. Only the core knows what is inside.
typedef void State;
typedef engine_draw_Vertex Vertex;
typedef engine_draw_Draw Draw;
typedef engine_draw_View View;

// Reads a whole model file into memory the renderer frees. Returns NULL when it is missing.
typedef unsigned char *(*ReadAsset)(void *host, const char *name, size_t *size);

// Both need a current OpenGL context. Return 0 after writing the reason to `error`.
int render_open(ReadAsset read, void *host, char *error, int size);
// Advances the scene by `dt` seconds and draws it. The host swaps buffers.
int render_frame(State *scene, float dt, int width, int height, char *error, int size);
// Reports a trap in the core since the last call into it.
int render_trapped(const char *where, char *error, int size);
