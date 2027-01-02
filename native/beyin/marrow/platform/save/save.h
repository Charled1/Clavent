// SPDX-License-Identifier: MPL-2.0
// Keeps the scene in a file. Shared by every host. The last good file always survives: a new one is
// written beside it first, and the one before it is kept.
#pragma once
#include "render.h"

// `folder` must exist and end with a slash, or be empty for the current folder.
void save_open(const char *folder);
// Restores the scene from the newest whole file. Returns 0 when there is none; `error` then says why, if a file was refused.
int save_load(State *scene, char *error, int size);
// Once a frame: writes when the scene asks for it. Quick, because it does not wait for the disk.
int save_frame(State *scene, char *error, int size);
// Before the game may be closed: writes and waits until it is on the disk.
int save_now(State *scene, char *error, int size);
