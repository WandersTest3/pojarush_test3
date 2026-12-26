#include "bridge.h"
#include "jvm.h"
#include "vulkan.h"

#include <android/native_window_jni.h>
#include <dlfcn.h>
#include <pthread.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>

#define NATIVE(result, name) JNIEXPORT result JNICALL Java_com_wanderstest3_pojarush_javaedition_JavaBridge_##name

static JavaVM *android;
static jclass bridge;
static jmethodID clipboard_text, set_clipboard, open_url;

JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM *vm, void *reserved) {
    (void)reserved;
    JNIEnv *env = NULL;
    android = vm;
    if ((*vm)->GetEnv(vm, (void **)&env, JNI_VERSION_1_6) != JNI_OK) return JNI_ERR;
    jclass found = (*env)->FindClass(env, "com/wanderstest3/pojarush/javaedition/JavaBridge");
    if (!found) return JNI_ERR;
    bridge = (*env)->NewGlobalRef(env, found);
    clipboard_text = (*env)->GetStaticMethodID(env, bridge, "clipboardText", "()Ljava/lang/String;");
    set_clipboard = (*env)->GetStaticMethodID(env, bridge, "setClipboardText", "(Ljava/lang/String;)V");
    open_url = (*env)->GetStaticMethodID(env, bridge, "openUrl", "(Ljava/lang/String;)V");
    return clipboard_text && set_clipboard && open_url ? JNI_VERSION_1_6 : JNI_ERR;
}

/* The game's thread, known to Android's runtime while it asks something. */
static JNIEnv *enter(int *attached) {
    JNIEnv *env = NULL;
    *attached = 0;
    if ((*android)->GetEnv(android, (void **)&env, JNI_VERSION_1_6) == JNI_OK) return env;
    if ((*android)->AttachCurrentThread(android, &env, NULL) != JNI_OK) return NULL;
    *attached = 1;
    return env;
}

static void leave(int attached) {
    if (attached) (*android)->DetachCurrentThread(android);
}

const char *poja_clipboard(void) {
    static __thread char *kept;
    int attached;
    JNIEnv *env = enter(&attached);
    if (!env) return "";
    free(kept);
    kept = NULL;
    jstring text = (*env)->CallStaticObjectMethod(env, bridge, clipboard_text);
    if ((*env)->ExceptionCheck(env)) {
        (*env)->ExceptionClear(env);
    } else if (text) {
        const char *chars = (*env)->GetStringUTFChars(env, text, NULL);
        if (chars) {
            kept = strdup(chars);
            (*env)->ReleaseStringUTFChars(env, text, chars);
        }
        (*env)->DeleteLocalRef(env, text);
    }
    leave(attached);
    return kept ? kept : "";
}

static void tell(jmethodID method, const char *text) {
    int attached;
    JNIEnv *env = enter(&attached);
    if (!env) return;
    jstring said = (*env)->NewStringUTF(env, text ? text : "");
    if (said) (*env)->CallStaticVoidMethod(env, bridge, method, said);
    if ((*env)->ExceptionCheck(env)) (*env)->ExceptionClear(env);
    if (said) (*env)->DeleteLocalRef(env, said);
    leave(attached);
}

void poja_set_clipboard(const char *text) {
    tell(set_clipboard, text);
}

void poja_open_url(const char *url) {
    tell(open_url, url);
}

NATIVE(void, nativeSurface)(JNIEnv *env, jclass type, jobject surface, jint width, jint height, jdouble refresh) {
    (void)type;
    if (surface) poja_give_size(width, height, refresh);
    poja_give_window(surface ? ANativeWindow_fromSurface(env, surface) : NULL);
}

NATIVE(void, nativeKey)(JNIEnv *env, jclass type, jint key, jint action, jint modifiers) {
    (void)env, (void)type;
    poja_push((PojaEvent){.kind = POJA_KEY, .a = key, .b = action, .c = modifiers});
}

NATIVE(void, nativeChar)(JNIEnv *env, jclass type, jint character) {
    (void)env, (void)type;
    poja_push((PojaEvent){.kind = POJA_CHAR, .a = character});
}

NATIVE(void, nativeButton)(JNIEnv *env, jclass type, jint button, jboolean down, jint modifiers) {
    (void)env, (void)type;
    poja_push((PojaEvent){.kind = POJA_BUTTON, .a = button, .b = down, .c = modifiers});
}

NATIVE(void, nativeScroll)(JNIEnv *env, jclass type, jdouble x, jdouble y) {
    (void)env, (void)type;
    poja_push((PojaEvent){.kind = POJA_SCROLL, .x = x, .y = y});
}

NATIVE(void, nativeCursor)(JNIEnv *env, jclass type, jdouble x, jdouble y) {
    (void)env, (void)type;
    poja_push((PojaEvent){.kind = POJA_CURSOR, .x = x, .y = y});
}

NATIVE(void, nativeMotion)(JNIEnv *env, jclass type, jdouble x, jdouble y) {
    (void)env, (void)type;
    poja_push((PojaEvent){.kind = POJA_MOTION, .x = x, .y = y});
}

NATIVE(void, nativeFocus)(JNIEnv *env, jclass type, jboolean focus) {
    (void)env, (void)type;
    poja_push((PojaEvent){.kind = POJA_FOCUS, .a = focus});
}

NATIVE(void, nativeClose)(JNIEnv *env, jclass type) {
    (void)env, (void)type;
    poja_push((PojaEvent){.kind = POJA_CLOSE});
}

NATIVE(jboolean, nativeIsGrabbed)(JNIEnv *env, jclass type) {
    (void)env, (void)type;
    return poja_is_grabbed() != 0;
}

NATIVE(jboolean, nativeIsTyping)(JNIEnv *env, jclass type) {
    (void)env, (void)type;
    return poja_is_typing() != 0;
}

NATIVE(jint, nativeFrames)(JNIEnv *env, jclass type) {
    (void)env, (void)type;
    return (jint)poja_frames();
}

static char *copy(JNIEnv *env, jstring text) {
    if (!text) return NULL;
    const char *chars = (*env)->GetStringUTFChars(env, text, NULL);
    char *copied = chars ? strdup(chars) : NULL;
    if (chars) (*env)->ReleaseStringUTFChars(env, text, chars);
    return copied;
}

static char **copy_all(JNIEnv *env, jobjectArray list, int *count) {
    *count = list ? (*env)->GetArrayLength(env, list) : 0;
    char **copied = calloc((size_t)*count + 1, sizeof *copied);
    for (int i = 0; i < *count; i++) {
        jstring text = (*env)->GetObjectArrayElement(env, list, i);
        copied[i] = copy(env, text);
        (*env)->DeleteLocalRef(env, text);
    }
    return copied;
}

NATIVE(jboolean, nativeStart)
(JNIEnv *env, jclass type, jstring home, jstring folder, jstring main_class, jobjectArray options, jobjectArray arguments, jstring log,
 jstring exit_file) {
    (void)type;
    char *work = copy(env, folder);
    if (work && chdir(work) != 0) LOGW("%s can't be the working folder", work);
    free(work);
    char *path = copy(env, log);
    if (path) poja_log_to(path);
    free(path);
    PojaJava *java = calloc(1, sizeof *java);
    java->home = copy(env, home);
    java->main_class = copy(env, main_class);
    java->exit_file = copy(env, exit_file);
    java->options = copy_all(env, options, &java->options_count);
    java->arguments = copy_all(env, arguments, &java->arguments_count);
    return poja_java_start(java) ? JNI_TRUE : JNI_FALSE;
}

NATIVE(jstring, nativeVulkan)(JNIEnv *env, jclass type, jstring library) {
    (void)type;
    char *path = copy(env, library);
    char report[1600];
    int found = poja_vulkan_report(path, report, sizeof report);
    free(path);
    return found ? (*env)->NewStringUTF(env, report) : NULL;
}

NATIVE(void, nativeOpen)(JNIEnv *env, jclass type, jstring library) {
    (void)type;
    char *path = copy(env, library);
    if (path && !dlopen(path, RTLD_NOW | RTLD_GLOBAL)) LOGW("%s did not open: %s", path, dlerror());
    free(path);
}
