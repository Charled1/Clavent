// Draws a mini game with Marrow into a picture on this machine, without a window:
//   oyun_resim <font> <frames> <finger> <out.ppm>, with CLAVENT_GAME set as the app sets it.
#include <EGL/egl.h>
#include <GLES3/gl3.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#include "render.h"

static unsigned char *asset(void *host, const char *name, size_t *size) {
    (void)name;
    FILE *f = fopen(host, "rb");
    if (!f) return NULL;
    fseek(f, 0, SEEK_END);
    *size = (size_t)ftell(f);
    rewind(f);
    unsigned char *b = malloc(*size + 1);
    if (fread(b, 1, *size, f) != *size) { free(b); b = NULL; }
    fclose(f);
    return b;
}

int main(int argc, char **argv) {
    enum { W = 540, H = 1100 };
    if (argc < 5) return 2;
    char error[512] = "";
    const EGLint want[] = {EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT, EGL_SURFACE_TYPE, EGL_PBUFFER_BIT, EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, EGL_DEPTH_SIZE, 24, EGL_NONE};
    const EGLint size[] = {EGL_WIDTH, W, EGL_HEIGHT, H, EGL_NONE}, version[] = {EGL_CONTEXT_CLIENT_VERSION, 3, EGL_NONE};
    EGLDisplay d = eglGetDisplay(EGL_DEFAULT_DISPLAY);
    EGLConfig c;
    EGLint n = 0;
    if (!eglInitialize(d, NULL, NULL) || !eglChooseConfig(d, want, &c, 1, &n) || !n) { fprintf(stderr, "no EGL\n"); return 3; }
    EGLSurface s = eglCreatePbufferSurface(d, c, size);
    EGLContext x = eglCreateContext(d, c, EGL_NO_CONTEXT, version);
    if (!eglMakeCurrent(d, s, s, x)) { fprintf(stderr, "no context\n"); return 3; }
    State *scene = calloc(1, (size_t)engine_state_size());
    if (!render_open(asset, argv[1], error, sizeof error)) { fprintf(stderr, "%s\n", error); return 1; }
    engine_open(scene, 1, 't' << 8 | 'r');
    int frames = atoi(argv[2]);
    float finger = (float)atof(argv[3]);
    double worst = 0;
    engine_pointer(scene, 0, 0, finger * W / H, 0.8f);
    for (int i = 0; i < frames; i++) {
        struct timespec a, b;
        engine_pointer(scene, 0, 1, finger * W / H, 0.8f);
        clock_gettime(CLOCK_MONOTONIC, &a);
        if (!render_frame(scene, 1.0f / 60, W, H, error, sizeof error)) { fprintf(stderr, "%s\n", error); return 1; }
        clock_gettime(CLOCK_MONOTONIC, &b);
        double ms = (b.tv_sec - a.tv_sec) * 1e3 + (b.tv_nsec - a.tv_nsec) * 1e-6;
        if (i > 5 && ms > worst) worst = ms;
    }
    engine_save(scene, (uint8_t[16]){0}, 16);
    static unsigned char pixels[W * H * 4];
    glReadPixels(0, 0, W, H, GL_RGBA, GL_UNSIGNED_BYTE, pixels);
    FILE *out = fopen(argv[4], "wb");
    if (!out) return 1;
    fprintf(out, "P6\n%d %d\n255\n", W, H);
    for (int y = H - 1; y >= 0; y--) for (int i = 0; i < W; i++) fwrite(pixels + (y * W + i) * 4, 1, 3, out);
    fclose(out);
    printf("%d frames, longest %.2f ms, gl error 0x%x, trap %d\n", frames, worst, glGetError(), blood_last_trap_code());
    return 0;
}
