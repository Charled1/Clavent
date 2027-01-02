// SPDX-License-Identifier: MPL-2.0
// Android host: owns the window, touch and OpenGL ES 3. All scene logic lives in the Blood core.
#include <EGL/egl.h>
#include <aaudio/AAudio.h>
#include <GLES3/gl3.h>
#include <android/log.h>
#include <android_native_app_glue.h>
#include <stdatomic.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#include "save.h"
#include "sound.h"

#define LOG(...) __android_log_print(ANDROID_LOG_INFO, "Marrow", __VA_ARGS__)

typedef struct {
    struct android_app *app;
    EGLDisplay display;
    EGLSurface surface;
    EGLContext context;
    EGLConfig config;
    State *scene;
    int loaded, ready, opens, frames;
    char error[512];
    double last, report;
    AAudioStream *speaker;
    atomic_int speaker_lost;
} Host;

static double now(void) {
    struct timespec t;
    clock_gettime(CLOCK_MONOTONIC, &t);
    return t.tv_sec + t.tv_nsec * 1e-9;
}

static void check(Host *h, const char *where) {
    if (render_trapped(where, h->error, sizeof h->error)) LOG("failed: %s", h->error);
}

static unsigned char *read_asset(void *host, const char *name, size_t *size) {
    AAsset *asset = AAssetManager_open(((Host *)host)->app->activity->assetManager, name, AASSET_MODE_BUFFER);
    if (!asset) return NULL;
    *size = (size_t)AAsset_getLength64(asset);
    unsigned char *file = malloc(*size + 1);
    if (file && AAsset_read(asset, file, *size) != (int)*size) { free(file); file = NULL; }
    AAsset_close(asset);
    return file;
}

static aaudio_data_callback_result_t on_sound(AAudioStream *stream, void *host, void *out, int32_t frames) {
    (void)stream; (void)host;
    sound_fill(out, frames);
    return AAUDIO_CALLBACK_RESULT_CONTINUE;
}

// Runs on a thread of the system, for example when headphones are pulled out.
static void on_sound_error(AAudioStream *stream, void *host, aaudio_result_t error) {
    (void)stream; (void)error;
    atomic_store(&((Host *)host)->speaker_lost, 1);
}

static void close_speaker(Host *h) {
    if (!h->speaker) return;
    AAudioStream_requestStop(h->speaker);
    AAudioStream_close(h->speaker); // waits for the callback to finish
    h->speaker = NULL;
}

// The game goes on without sound when there is no speaker.
static void open_speaker(Host *h) {
    // Kept apart from `h->error`: a scene without sound is still worth saving.
    char reason[512] = "";
    AAudioStreamBuilder *b = NULL;
    atomic_store(&h->speaker_lost, 0);
    if (AAudio_createStreamBuilder(&b) != AAUDIO_OK) return;
    AAudioStreamBuilder_setFormat(b, AAUDIO_FORMAT_PCM_FLOAT);
    AAudioStreamBuilder_setChannelCount(b, 2);
    AAudioStreamBuilder_setPerformanceMode(b, AAUDIO_PERFORMANCE_MODE_LOW_LATENCY);
    AAudioStreamBuilder_setUsage(b, AAUDIO_USAGE_GAME);
    AAudioStreamBuilder_setDataCallback(b, on_sound, h);
    AAudioStreamBuilder_setErrorCallback(b, on_sound_error, h);
    aaudio_result_t result = AAudioStreamBuilder_openStream(b, &h->speaker);
    AAudioStreamBuilder_delete(b);
    if (result != AAUDIO_OK) { h->speaker = NULL; LOG("no sound: %s", AAudio_convertResultToText(result)); return; }
    int32_t rate = AAudioStream_getSampleRate(h->speaker), burst = AAudioStream_getFramesPerBurst(h->speaker);
    AAudioStream_setBufferSizeInFrames(h->speaker, burst * 2);
    if (!sound_open(read_asset, h, (float)rate, reason, sizeof reason)) { LOG("failed: %s", reason); close_speaker(h); return; }
    result = AAudioStream_requestStart(h->speaker);
    LOG("sound open, %d samples a second, %d at a time, %s", (int)rate, (int)burst, AAudio_convertResultToText(result));
}

static void close_window(Host *h) {
    h->ready = 0;
    close_speaker(h);
    if (h->surface == EGL_NO_SURFACE) return;
    LOG("window closed");
    eglMakeCurrent(h->display, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
    eglDestroySurface(h->display, h->surface);
    h->surface = EGL_NO_SURFACE;
    engine_release(h->scene);
    check(h, "engine_release");
}

static void close_gpu(Host *h) {
    close_window(h);
    if (h->context != EGL_NO_CONTEXT) eglDestroyContext(h->display, h->context);
    if (h->display != EGL_NO_DISPLAY) eglTerminate(h->display);
    h->context = EGL_NO_CONTEXT;
    h->display = EGL_NO_DISPLAY;
    h->loaded = 0;
}

static void open_window(Host *h) {
    if (h->display == EGL_NO_DISPLAY) {
        const EGLint want[] = {EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT, EGL_SURFACE_TYPE, EGL_WINDOW_BIT,
                               EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, EGL_DEPTH_SIZE, 24, EGL_SAMPLE_BUFFERS, 1, EGL_SAMPLES, 4, EGL_NONE};
        const EGLint plain[] = {EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT, EGL_SURFACE_TYPE, EGL_WINDOW_BIT,
                                EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, EGL_DEPTH_SIZE, 16, EGL_NONE};
        const EGLint version[] = {EGL_CONTEXT_CLIENT_VERSION, 3, EGL_NONE};
        EGLint count = 0;
        h->display = eglGetDisplay(EGL_DEFAULT_DISPLAY);
        eglInitialize(h->display, NULL, NULL);
        eglChooseConfig(h->display, want, &h->config, 1, &count);
        if (!count) eglChooseConfig(h->display, plain, &h->config, 1, &count); // no smooth edges
        h->context = eglCreateContext(h->display, h->config, EGL_NO_CONTEXT, version);
    }
    h->surface = eglCreateWindowSurface(h->display, h->config, h->app->window, NULL);
    if (h->surface == EGL_NO_SURFACE || !eglMakeCurrent(h->display, h->surface, h->surface, h->context)) {
        // The system may take the context away while the app sleeps. Start over once with a fresh one.
        int again = h->loaded;
        LOG("no window: 0x%x", eglGetError());
        close_gpu(h);
        if (again) open_window(h);
        return;
    }
    if (!h->loaded && !render_open(read_asset, h, h->error, sizeof h->error)) {
        LOG("failed: %s", h->error);
        close_gpu(h);
        return;
    }
    h->loaded = 1;
    h->ready = 1;
    open_speaker(h);
    h->last = h->report = now();
    h->frames = 0;
    LOG("window %d open, %s", ++h->opens, glGetString(GL_RENDERER));
}

static void draw(Host *h) {
    EGLint width = 0, height = 0;
    eglQuerySurface(h->display, h->surface, EGL_WIDTH, &width);
    eglQuerySurface(h->display, h->surface, EGL_HEIGHT, &height);
    if (width < 1 || height < 1) return;
    double time = now();
    float dt = (float)(time - h->last);
    h->last = time;
    if (atomic_load(&h->speaker_lost)) { close_speaker(h); open_speaker(h); }
    if (!render_frame(h->scene, dt, width, height, h->error, sizeof h->error) || !sound_frame(h->scene, h->error, sizeof h->error)) {
        LOG("failed: %s", h->error);
        h->ready = 0;
        return;
    }
    if (!eglSwapBuffers(h->display, h->surface)) {
        EGLint reason = eglGetError();
        LOG("swap failed: 0x%x", reason);
        // Everything on the GPU is gone, but the scene is not.
        if (reason == EGL_CONTEXT_LOST) { close_gpu(h); open_window(h); return; }
    }
    // A full disk must not stop the game.
    if (!save_frame(h->scene, h->error, sizeof h->error)) { LOG("failed: %s", h->error); h->error[0] = 0; }
    h->frames++;
    if (time - h->report >= 2) {
        LOG("%.1f fps, gl error 0x%x, sound gaps %d, sound trap %d", h->frames / (time - h->report), glGetError(),
            h->speaker ? (int)AAudioStream_getXRunCount(h->speaker) : -1, sound_trap());
        h->frames = 0;
        h->report = time;
    }
}

static void on_command(struct android_app *app, int32_t command) {
    Host *h = app->userData;
    if (command == APP_CMD_INIT_WINDOW && app->window) open_window(h);
    if (command == APP_CMD_TERM_WINDOW) close_window(h);
    // From here on the system may end the app without another word. A scene that failed is not worth keeping.
    if (command == APP_CMD_PAUSE && !h->error[0]) {
        if (save_now(h->scene, h->error, sizeof h->error)) LOG("saved");
        else { LOG("failed: %s", h->error); h->error[0] = 0; }
    }
}

static int32_t on_input(struct android_app *app, AInputEvent *event) {
    Host *h = app->userData;
    if (AInputEvent_getType(event) == AINPUT_EVENT_TYPE_KEY && AKeyEvent_getKeyCode(event) == AKEYCODE_BACK) {
        if (AKeyEvent_getAction(event) != AKEY_EVENT_ACTION_UP) return 1;
        uint32_t used = engine_back(h->scene);
        check(h, "engine_back");
        if (!used) ANativeActivity_finish(app->activity);
        return 1;
    }
    if (AInputEvent_getType(event) != AINPUT_EVENT_TYPE_MOTION) return 0;
    if (!h->app->window) return 0;
    float height = (float)ANativeWindow_getHeight(h->app->window);
    int action = AMotionEvent_getAction(event), kind = action & AMOTION_EVENT_ACTION_MASK;
    size_t changed = (action & AMOTION_EVENT_ACTION_POINTER_INDEX_MASK) >> AMOTION_EVENT_ACTION_POINTER_INDEX_SHIFT;
    if (kind == AMOTION_EVENT_ACTION_CANCEL) engine_release(h->scene);
    for (size_t i = 0; i < AMotionEvent_getPointerCount(event); i++) {
        int phase = kind == AMOTION_EVENT_ACTION_MOVE ? 1
            : i != changed ? -1
            : kind == AMOTION_EVENT_ACTION_DOWN || kind == AMOTION_EVENT_ACTION_POINTER_DOWN ? 0
            : kind == AMOTION_EVENT_ACTION_UP || kind == AMOTION_EVENT_ACTION_POINTER_UP ? 2 : -1;
        if (phase < 0) continue;
        engine_pointer(h->scene, (uint32_t)AMotionEvent_getPointerId(event, i), (uint32_t)phase,
                      AMotionEvent_getX(event, i) / height, AMotionEvent_getY(event, i) / height);
    }
    check(h, "touch");
    return 1;
}

void android_main(struct android_app *app) {
    Host h = {.app = app, .display = EGL_NO_DISPLAY, .surface = EGL_NO_SURFACE, .context = EGL_NO_CONTEXT};
    if (!(h.scene = malloc((size_t)engine_state_size()))) return;
    app->userData = &h;
    app->onAppCmd = on_command;
    app->onInputEvent = on_input;
    char two[3] = "en", folder[1024];
    AConfiguration_getLanguage(app->config, two);
    uint32_t language = (uint32_t)(unsigned char)two[0] << 8 | (unsigned char)two[1];
    engine_open(h.scene, 1, language);
    check(&h, "start");
    snprintf(folder, sizeof folder, "%s/", app->activity->internalDataPath);
    save_open(folder);
    int loaded = save_load(h.scene, h.error, sizeof h.error);
    if (h.error[0]) LOG("%s", h.error);
    if (!loaded) engine_open(h.scene, 1, language);
    h.error[0] = 0;
    LOG(loaded ? "loaded" : "new game");
    while (!app->destroyRequested) {
        struct android_poll_source *source = NULL;
        int r = ALooper_pollOnce(h.ready ? 0 : -1, NULL, NULL, (void **)&source);
        if (r >= 0 && source) { source->process(app, source); continue; }
        if (h.ready) draw(&h);
    }
    close_gpu(&h);
    free(h.scene);
}
