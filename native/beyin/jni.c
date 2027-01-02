// The thin bridge between Kotlin and the Blood brain: five calls out, one in. Every byte array is copied, nothing is kept.
#include <jni.h>
#include <stddef.h>
#include <stdint.h>

extern void beyin_calis(uint64_t table, uint64_t max_line);
extern int32_t blood_last_trap_code(void);
extern void mini_calis(uint64_t letter, uint64_t max);

// Each brain lives on the thread that entered it. One that is still closing and the next one may run side by side, and a
// JNIEnv used on another thread breaks both.
static _Thread_local JNIEnv *env;
static _Thread_local jobject host;
static jmethodID m_read, m_append, m_cut, m_send, m_stored;

// An exception on the Kotlin side ends the brain; the caller sees it after beyin_calis returns.
static int failed(void) { return (*env)->ExceptionCheck(env); }

static int64_t take(jbyteArray a, uint8_t *out, size_t max) {
    if (failed() || !a) return -1;
    jsize n = (*env)->GetArrayLength(env, a);
    if ((size_t)n > max) n = (jsize)max;
    (*env)->GetByteArrayRegion(env, a, 0, n, (jbyte *)out);
    (*env)->DeleteLocalRef(env, a);
    return n;
}
static jbyteArray give(const uint8_t *b, size_t n) {
    jbyteArray a = (*env)->NewByteArray(env, (jsize)n);
    if (a) (*env)->SetByteArrayRegion(env, a, 0, (jsize)n, (const jbyte *)b);
    return a;
}

static int64_t shell_read(uint8_t *b, size_t max, uint32_t ms) {
    if (failed()) return -1;
    return take((*env)->CallObjectMethod(env, host, m_read, (jint)ms), b, max);
}
static int64_t shell_stored(uint32_t i, uint32_t part, uint8_t *b, size_t max) {
    if (failed()) return -1;
    return take((*env)->CallObjectMethod(env, host, m_stored, (jint)i, (jint)part), b, max);
}
static void shell_append(const uint8_t *s, size_t sn, const uint8_t *l, size_t ln) {
    if (failed()) return;
    jbyteArray a = give(s, sn), c = give(l, ln);
    if (a && c) (*env)->CallVoidMethod(env, host, m_append, a, c);
    if (a) (*env)->DeleteLocalRef(env, a);
    if (c) (*env)->DeleteLocalRef(env, c);
}
static void shell_cut(const uint8_t *s, size_t sn, uint64_t bytes) {
    if (failed()) return;
    jbyteArray a = give(s, sn);
    if (a) { (*env)->CallVoidMethod(env, host, m_cut, a, (jlong)bytes); (*env)->DeleteLocalRef(env, a); }
}
static void shell_send(const uint8_t *l, size_t n) {
    if (failed()) return;
    jbyteArray a = give(l, n);
    if (a) { (*env)->CallVoidMethod(env, host, m_send, a); (*env)->DeleteLocalRef(env, a); }
}

static const struct { void *read, *append, *cut, *send, *stored; } TABLE = {shell_read, shell_append, shell_cut, shell_send, shell_stored};

JNIEXPORT jint JNICALL Java_dev_clavent_brain_BrainNative_run(JNIEnv *e, jobject self, jlong max_line) {
    jclass c = (*e)->GetObjectClass(e, self);
    m_read = (*e)->GetMethodID(e, c, "read", "(I)[B");
    m_append = (*e)->GetMethodID(e, c, "append", "([B[B)V");
    m_cut = (*e)->GetMethodID(e, c, "cut", "([BJ)V");
    m_send = (*e)->GetMethodID(e, c, "send", "([B)V");
    m_stored = (*e)->GetMethodID(e, c, "stored", "(II)[B");
    if (!m_read || !m_append || !m_cut || !m_send || !m_stored) return -1;
    env = e;
    host = self;
    beyin_calis((uint64_t)(uintptr_t)&TABLE, (uint64_t)max_line);
    return blood_last_trap_code();
}

// Mini apps: bytes in, bytes out; null when the engine broke.
struct Told { JNIEnv *env; jbyteArray out; };
static void told(void *to, const uint8_t *b, size_t n) {
    struct Told *t = to;
    t->out = (*t->env)->NewByteArray(t->env, (jsize)n);
    if (t->out) (*t->env)->SetByteArrayRegion(t->env, t->out, 0, (jsize)n, (const jbyte *)b);
}
JNIEXPORT jbyteArray JNICALL Java_dev_clavent_brain_MiniEngine_ask(JNIEnv *e, jobject self, jbyteArray question) {
    jsize n = (*e)->GetArrayLength(e, question);
    jbyte *b = (*e)->GetByteArrayElements(e, question, NULL);
    if (!b) return NULL;
    struct Told t = {e, NULL};
    const struct { const uint8_t *ask; size_t len; void (*tell)(void *, const uint8_t *, size_t); void *to; } letter = {(const uint8_t *)b, (size_t)n, told, &t};
    mini_calis((uint64_t)(uintptr_t)&letter, (uint64_t)n);
    (*e)->ReleaseByteArrayElements(e, question, b, JNI_ABORT);
    return t.out;
}

// Charts: numbers in, numbers out, on the caller's thread. Blood answers zero for a call that broke, so each one
// asks for the trap code and the Kotlin side falls back.
extern double beyin_grafik(double value, double origin, double span, double first, double last, int32_t clip);
extern int32_t beyin_gosterge(int32_t kind, const double *in, size_t n, uint32_t a, uint32_t b, uint32_t c, double *out, size_t max);
extern int32_t beyin_gorunum(double first, double count, double total, double pan, double zoom, double focus, double width, double *out, size_t max);
extern int64_t beyin_sahne(const double *in, size_t n, double *out, size_t max);

JNIEXPORT jdouble JNICALL Java_dev_clavent_brain_ChartGeometry_project(
        JNIEnv *e, jobject self, jdouble value, jdouble origin, jdouble span,
        jdouble first, jdouble last, jboolean clip) {
    return beyin_grafik(value, origin, span, first, last, clip ? 1 : 0);
}

JNIEXPORT jboolean JNICALL Java_dev_clavent_brain_ChartGeometry_indicator(
        JNIEnv *e, jobject self, jint kind, jdoubleArray in, jint a, jint b, jint c, jdoubleArray out) {
    jdouble *x = (*e)->GetDoubleArrayElements(e, in, NULL);
    jdouble *y = (*e)->GetDoubleArrayElements(e, out, NULL);
    int32_t ok = x && y && beyin_gosterge(kind, x, (size_t)(*e)->GetArrayLength(e, in), (uint32_t)a, (uint32_t)b, (uint32_t)c,
                                          y, (size_t)(*e)->GetArrayLength(e, out));
    if (ok && blood_last_trap_code()) ok = 0;
    if (x) (*e)->ReleaseDoubleArrayElements(e, in, x, JNI_ABORT);
    if (y) (*e)->ReleaseDoubleArrayElements(e, out, y, ok ? 0 : JNI_ABORT);
    return ok ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL Java_dev_clavent_brain_ChartGeometry_window(
        JNIEnv *e, jobject self, jdouble first, jdouble count, jdouble total, jdouble pan, jdouble zoom, jdouble focus,
        jdouble width, jdoubleArray out) {
    double o[2] = {0, 0};
    if ((*e)->GetArrayLength(e, out) != 2) return JNI_FALSE;
    if (!beyin_gorunum(first, count, total, pan, zoom, focus, width, o, 2) || blood_last_trap_code()) return JNI_FALSE;
    (*e)->SetDoubleArrayRegion(e, out, 0, 2, o);
    return JNI_TRUE;
}

// How many numbers were written; 0 for input it cannot draw, -1 when `out` is too small.
JNIEXPORT jint JNICALL Java_dev_clavent_brain_ChartGeometry_scene(JNIEnv *e, jobject self, jdoubleArray in, jdoubleArray out) {
    jdouble *x = (*e)->GetDoubleArrayElements(e, in, NULL);
    jdouble *y = (*e)->GetDoubleArrayElements(e, out, NULL);
    int64_t n = x && y ? beyin_sahne(x, (size_t)(*e)->GetArrayLength(e, in), y, (size_t)(*e)->GetArrayLength(e, out)) : 0;
    if (n > 0 && blood_last_trap_code()) n = 0;
    if (x) (*e)->ReleaseDoubleArrayElements(e, in, x, JNI_ABORT);
    if (y) (*e)->ReleaseDoubleArrayElements(e, out, y, n > 0 ? 0 : JNI_ABORT);
    return (jint)n;
}

// Motion: one number for a curve, or a list of places for a whole picture.
extern double beyin_egri(int32_t kind, double x, double y);
extern int32_t beyin_hareket(int32_t kind, const double *in, size_t n, double *out, size_t max);

JNIEXPORT jdouble JNICALL Java_dev_clavent_brain_Motion_curve(JNIEnv *e, jobject self, jint kind, jdouble x, jdouble y) {
    return beyin_egri(kind, x, y);
}

JNIEXPORT jboolean JNICALL Java_dev_clavent_brain_Motion_places(JNIEnv *e, jobject self, jint kind, jdoubleArray in, jdoubleArray out) {
    jdouble *x = (*e)->GetDoubleArrayElements(e, in, NULL);
    jdouble *y = (*e)->GetDoubleArrayElements(e, out, NULL);
    int32_t ok = x && y && beyin_hareket(kind, x, (size_t)(*e)->GetArrayLength(e, in), y, (size_t)(*e)->GetArrayLength(e, out));
    if (ok && blood_last_trap_code()) ok = 0;
    if (x) (*e)->ReleaseDoubleArrayElements(e, in, x, JNI_ABORT);
    if (y) (*e)->ReleaseDoubleArrayElements(e, out, y, ok ? 0 : JNI_ABORT);
    return ok ? JNI_TRUE : JNI_FALSE;
}
