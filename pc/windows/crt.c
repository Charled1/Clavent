// SPDX-License-Identifier: MPL-2.0
// The few C runtime pieces a Blood DLL needs, so it links without Visual Studio.
typedef void(__stdcall *TlsCallback)(void *, unsigned long, void *);
int _fltused = 0x9875;
unsigned long _tls_index;

// The loader reads this directory to give each thread its own copy of the .tls section.
// The linker sorts by the part after `$`. Clang puts variables in `.tls$`, so the start marker must be
// plain `.tls`; anything later would leave those variables outside the template.
#pragma section(".tls", read, write)
#pragma section(".tls$ZZZ", read, write)
#pragma section(".CRT$XLA", read)
#pragma section(".CRT$XLZ", read)
__declspec(allocate(".tls")) char _tls_start = 0;
__declspec(allocate(".tls$ZZZ")) char _tls_end = 0;
__declspec(allocate(".CRT$XLA")) const TlsCallback __xl_a = 0;
__declspec(allocate(".CRT$XLZ")) const TlsCallback __xl_z = 0;

typedef struct {
    void *start, *end;
    unsigned long *index;
    const TlsCallback *callbacks;
    unsigned long zero_fill, flags;
} TlsDirectory;
#pragma section(".rdata$T", read)
__declspec(allocate(".rdata$T")) const TlsDirectory _tls_used = {&_tls_start, &_tls_end, &_tls_index, &__xl_a + 1, 0, 0};
#pragma comment(linker, "/include:_tls_used")

int __stdcall _DllMainCRTStartup(void *module, unsigned long reason, void *reserved) { return 1; }

// Touches each new stack page in order. RAX holds the frame size and every register survives.
__asm__(".globl __chkstk\n__chkstk:\n"
        "pushq %rcx\npushq %rax\ncmpq $4096, %rax\nleaq 24(%rsp), %rcx\njb 2f\n"
        "1: subq $4096, %rcx\norq $0, (%rcx)\nsubq $4096, %rax\ncmpq $4096, %rax\nja 1b\n"
        "2: subq %rax, %rcx\norq $0, (%rcx)\npopq %rax\npopq %rcx\nretq\n");
