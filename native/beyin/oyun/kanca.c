// The game's source, and what it remembers, are files the app wrote before it opened this process. CLAVENT_GAME is the
// path without an ending: .mini is the source, .state what is remembered, .error why it could not run.
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <time.h>

static FILE *file(const char *end, const char *mode) {
    const char *game = getenv("CLAVENT_GAME");
    char path[1024];
    if (!game || snprintf(path, sizeof path, "%s%s", game, end) >= (int)sizeof path) return NULL;
    return fopen(path, mode);
}
int64_t oyun_oku(uint32_t what, uint8_t *b, size_t n) {
    FILE *f = file(what ? ".state" : ".mini", "rb");
    if (!f) return -1;
    size_t got = fread(b, 1, n, f);
    int more = fgetc(f) != EOF;
    fclose(f);
    return more ? -1 : (int64_t)got;
}
void oyun_yaz(uint32_t what, const uint8_t *b, size_t n) {
    char fresh[1024], path[1024];
    const char *game = getenv("CLAVENT_GAME"), *end = what ? ".error" : ".state";
    FILE *f = file(".new", "wb");
    if (!f) return;
    int ok = fwrite(b, 1, n, f) == n;
    ok &= fclose(f) == 0;
    snprintf(fresh, sizeof fresh, "%s.new", game);
    snprintf(path, sizeof path, "%s%s", game, end);
    if (ok) rename(fresh, path);
}
uint64_t oyun_saniye(void) { return (uint64_t)time(NULL); }
