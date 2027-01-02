/* The few things GCC expects from its own runtime, which the program does not link. */

/* GCC asks this for the address of a thread-local variable. One slot per variable, memory per thread. */
#include <windows.h>
typedef struct { SIZE_T size, align; volatile LONG64 slot; const void *first; } var;
void *__emutls_get_address(void *of) {
    var *v = of;
    LONG64 slot = v->slot;
    if (!slot) {
        DWORD made = TlsAlloc();
        if (made == TLS_OUT_OF_INDEXES) ExitProcess(3);
        slot = InterlockedCompareExchange64(&v->slot, (LONG64)made + 1, 0);
        if (slot) TlsFree(made); else slot = (LONG64)made + 1;
    }
    void *p = TlsGetValue((DWORD)(slot - 1));
    if (p) return p;
    SIZE_T align = v->align < 16 ? 16 : v->align;
    char *raw = HeapAlloc(GetProcessHeap(), HEAP_ZERO_MEMORY, v->size + align);
    if (!raw) ExitProcess(3);
    p = (void *)(((ULONG_PTR)raw + align - 1) & ~(ULONG_PTR)(align - 1));
    if (v->first) for (SIZE_T i = 0; i < v->size; i++) ((volatile char *)p)[i] = ((const char *)v->first)[i];
    TlsSetValue((DWORD)(slot - 1), p);
    return p;
}

const wchar_t *wmemchr(const wchar_t *s, wchar_t c, size_t n) {
    for (; n; n--, s++) if (*s == c) return s;
    return 0;
}

/* What <math.h> asks when nothing is optimised: 0x100 not a number, 0x400 normal, 0x4000 zero, one added bit each for the rest. */
int __fpclassify(double v) {
    union { double v; unsigned long long b; } u = { v };
    unsigned long long power = (u.b >> 52) & 0x7ff, rest = u.b << 12;
    return power == 0x7ff ? (rest ? 0x100 : 0x500) : power ? 0x400 : rest ? 0x4400 : 0x4000;
}
int __fpclassifyf(float v) {
    union { float v; unsigned b; } u = { v };
    unsigned power = (u.b >> 23) & 0xff, rest = u.b << 9;
    return power == 0xff ? (rest ? 0x100 : 0x500) : power ? 0x400 : rest ? 0x4400 : 0x4000;
}
int __isnanf(float v) { return v != v; }
