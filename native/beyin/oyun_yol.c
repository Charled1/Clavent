// Where the game's files are, said from inside: a variable set on the Java side does not reach this library where the
// phone's processor is imitated (an emulator, some Chromebooks), because the library has a libc of its own there.
#include <jni.h>
#include <stdlib.h>

JNIEXPORT void JNICALL Java_dev_clavent_game_MiniGameActivity_stem(JNIEnv *env, jobject self, jstring path) {
    const char *text = (*env)->GetStringUTFChars(env, path, NULL);
    if (!text) return;
    setenv("CLAVENT_GAME", text, 1);
    (*env)->ReleaseStringUTFChars(env, path, text);
}
