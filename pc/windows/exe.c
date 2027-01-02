// SPDX-License-Identifier: MPL-2.0
// Where Windows starts a Blood program that is not a DLL. The linker only takes this file when it needs it.
int main(int, char **, char **);
int _configure_narrow_argv(int);
int _initialize_narrow_environment(void);
char **_get_initial_narrow_environment(void);
int *__p___argc(void);
char ***__p___argv(void);
__declspec(noreturn) void exit(int);

void mainCRTStartup(void) {
    _configure_narrow_argv(1);
    _initialize_narrow_environment();
    exit(main(*__p___argc(), *__p___argv(), _get_initial_narrow_environment()));
}
