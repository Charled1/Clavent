// SPDX-License-Identifier: MPL-2.0
#include "save.h"
#include <errno.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#ifdef _WIN32
#include <io.h>
#include <windows.h>
#define fsync _commit
#define fileno _fileno
static int replace(const char *from, const char *to) { return MoveFileExA(from, to, MOVEFILE_REPLACE_EXISTING) != 0; }
#else
#include <unistd.h>
static int replace(const char *from, const char *to) { return rename(from, to) == 0; }
#endif

#define MOST (1 << 16)

static char current[1024], older[1024], fresh[1024];
static int usable;       // there is a folder to write to
static int current_good; // `current` may take the place of `older`

void save_open(const char *folder) {
    usable = strlen(folder) < sizeof current - 16;
    current_good = 0;
    snprintf(current, sizeof current, "%ssave.bin", folder);
    snprintf(older, sizeof older, "%ssave.old", folder);
    snprintf(fresh, sizeof fresh, "%ssave.new", folder);
}

static int load(const char *path, State *scene, char *error, int size) {
    static unsigned char bytes[MOST + 1];
    FILE *f = usable ? fopen(path, "rb") : NULL;
    if (!f) return 0;
    size_t length = fread(bytes, 1, sizeof bytes, f);
    fclose(f);
    int ok = length <= MOST && engine_load(scene, bytes, length) == 1;
    if (!render_trapped("engine_load", error, size) && !ok) snprintf(error, size, "%s is damaged", path);
    return ok && !blood_last_trap_code();
}

int save_load(State *scene, char *error, int size) {
    current_good = load(current, scene, error, size);
    return current_good || load(older, scene, error, size);
}

static int write_file(State *scene, int wait, char *error, int size) {
    static unsigned char bytes[MOST];
    uint32_t length = engine_save(scene, bytes, MOST);
    if (render_trapped("engine_save", error, size)) return 0;
    if (!length || !usable) return 1; // a game without anything to keep
    if (length > MOST) { snprintf(error, size, "cannot save: the game wants to keep more than %d bytes", MOST); return 0; }
    errno = 0;
    FILE *f = fopen(fresh, "wb");
    int ok = f && fwrite(bytes, 1, length, f) == length && !fflush(f) && (!wait || !fsync(fileno(f)));
    int reason = errno;
    if (f && fclose(f)) ok = 0;
    // A damaged file must not push out the good one before it.
    if (ok && current_good) replace(current, older);
    if (ok) ok = current_good = replace(fresh, current);
    if (!ok) snprintf(error, size, "cannot save: %s", reason ? strerror(reason) : "the new file could not take its place");
    return ok;
}

int save_frame(State *scene, char *error, int size) {
    int due = engine_save_due(scene) == 1;
    if (render_trapped("engine_save_due", error, size)) return 0;
    return !due || write_file(scene, 0, error, size);
}

int save_now(State *scene, char *error, int size) { return write_file(scene, 1, error, size); }
