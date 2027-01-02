// The five calls of the shell, read from the table the caller gave. One brain per process, so one table.
#include <stddef.h>
#include <stdint.h>

typedef struct {
    int64_t (*read)(uint8_t *, size_t, uint32_t);
    void (*append)(const uint8_t *, size_t, const uint8_t *, size_t);
    void (*cut)(const uint8_t *, size_t, uint64_t);
    void (*send)(const uint8_t *, size_t);
    int64_t (*stored)(uint32_t, uint32_t, uint8_t *, size_t);
} Shell;
static const Shell *shell;

void kabuk_bagla(uint64_t t) { shell = (const Shell *)(uintptr_t)t; }
int64_t kabuk_oku(uint8_t *b, size_t n, uint32_t ms) { return shell->read(b, n, ms); }
void kabuk_yaz(const uint8_t *s, size_t sn, const uint8_t *l, size_t ln) { shell->append(s, sn, l, ln); }
void kabuk_kes(const uint8_t *s, size_t sn, uint64_t bytes) { shell->cut(s, sn, bytes); }
void kabuk_yolla(const uint8_t *l, size_t n) { shell->send(l, n); }
int64_t kabuk_kayit(uint32_t i, uint32_t p, uint8_t *b, size_t n) { return shell->stored(i, p, b, n); }

// The mini app engine: one question, one answer, on the caller's thread.
typedef struct {
    const uint8_t *ask;
    size_t len;
    void (*tell)(void *, const uint8_t *, size_t);
    void *to;
} Letter;
static _Thread_local const Letter *letter;

void mini_bagla(uint64_t t) { letter = (const Letter *)(uintptr_t)t; }
int64_t mini_istek(uint8_t *b, size_t n) {
    if (letter->len > n) return -1;
    for (size_t i = 0; i < letter->len; i++) b[i] = letter->ask[i];
    return (int64_t)letter->len;
}
void mini_cevap(const uint8_t *b, size_t n) { letter->tell(letter->to, b, n); }
