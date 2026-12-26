/* What LWJGL 2's common code asks of its platform, answered by Pojarush's window
 * (libpojarush_java.so). It replaces native/linux, which is X11 and GLX. */
#include <dlfcn.h>
#include <jni.h>
#include <stdlib.h>
#include <string.h>

#include "common_tools.h"
#include "extal.h"
#include "extgl.h"
#include "pojawindow.h"

/* LWJGL has a type of its own by this name. */
#undef bool

#define NATIVE(result, name) JNIEXPORT result JNICALL Java_org_lwjgl_##name

/* OpenGL: the bridge has the renderer's library open. */

bool extgl_Open(JNIEnv *env) {
    (void) env;
    return true;
}

void extgl_Close(void) {
}

void *extgl_GetProcAddress(const char *name) {
    return poja_gl_address(name);
}

/* OpenAL: LWJGL finds the library beside itself. */

static void *openal;

void *extal_NativeGetFunctionPointer(const char *function) {
    return openal ? dlsym(openal, function) : NULL;
}

void extal_LoadLibrary(JNIEnv *env, jstring path) {
    char *text = GetStringNativeChars(env, path);
    openal = text ? dlopen(text, RTLD_LAZY) : NULL;
    if (!openal) throwException(env, "Could not load OpenAL library");
    free(text);
}

void extal_UnloadLibrary(void) {
    if (openal) dlclose(openal);
    openal = NULL;
}

/* org.lwjgl.DefaultSysImplementation and LinuxSysImplementation */

NATIVE(jint, DefaultSysImplementation_getJNIVersion)(JNIEnv *env, jobject self) {
    (void) env, (void) self;
    return 19;
}

NATIVE(void, LinuxSysImplementation_nOpenURL)(JNIEnv *env, jclass self, jstring url) {
    (void) self;
    const char *text = url ? (*env)->GetStringUTFChars(env, url, NULL) : NULL;
    if (!text) return;
    poja_open_url(text);
    (*env)->ReleaseStringUTFChars(env, url, text);
}

/* A Java string from UTF-8: NewStringUTF takes Java's own form, which writes emoji otherwise. */
static jstring java_string(JNIEnv *env, const char *text) {
    if (!text) return NULL;
    size_t length = strlen(text), n = 0;
    jchar *units = malloc((length + 1) * sizeof(jchar));
    if (!units) return NULL;
    for (size_t i = 0; i < length;) {
        unsigned char c = (unsigned char) text[i++];
        int more = c >= 0xF0 ? 3 : c >= 0xE0 ? 2 : c >= 0xC0 ? 1 : 0;
        unsigned code = more == 3 ? c & 0x07u : more == 2 ? c & 0x0Fu : more == 1 ? c & 0x1Fu : c;
        while (more-- && i < length && ((unsigned char) text[i] & 0xC0) == 0x80) code = code << 6 | ((unsigned char) text[i++] & 0x3Fu);
        if (code >= 0x10000) {
            units[n++] = (jchar) (0xD800 + ((code - 0x10000) >> 10));
            units[n++] = (jchar) (0xDC00 + ((code - 0x10000) & 0x3FF));
        } else units[n++] = (jchar) code;
    }
    jstring result = (*env)->NewString(env, units, (jsize) n);
    free(units);
    return result;
}

NATIVE(jstring, LinuxSysImplementation_nGetClipboard)(JNIEnv *env, jclass self) {
    (void) self;
    return java_string(env, poja_clipboard());
}

/* org.lwjgl.opengl.LinuxDisplay */

NATIVE(jboolean, opengl_LinuxDisplay_nNextEvent)(JNIEnv *env, jclass self, jobject buffer) {
    (void) self;
    PojaEvent *event = (*env)->GetDirectBufferAddress(env, buffer);
    return event && poja_next_event(event) ? JNI_TRUE : JNI_FALSE;
}

NATIVE(jint, opengl_LinuxDisplay_nWidth)(JNIEnv *env, jclass self) {
    (void) env, (void) self;
    int width, height;
    poja_window_size(&width, &height);
    return width;
}

NATIVE(jint, opengl_LinuxDisplay_nHeight)(JNIEnv *env, jclass self) {
    (void) env, (void) self;
    int width, height;
    poja_window_size(&width, &height);
    return height;
}

NATIVE(jfloat, opengl_LinuxDisplay_nRefreshRate)(JNIEnv *env, jclass self) {
    (void) env, (void) self;
    return (jfloat) poja_refresh_rate();
}

NATIVE(void, opengl_LinuxDisplay_nSetGrabbed)(JNIEnv *env, jclass self, jboolean grabbed) {
    (void) env, (void) self;
    poja_set_grabbed(grabbed == JNI_TRUE);
}

/* org.lwjgl.opengl.InputTyping */

NATIVE(void, opengl_InputTyping_nSet)(JNIEnv *env, jclass self, jboolean typing) {
    (void) env, (void) self;
    poja_set_typing(typing == JNI_TRUE);
}

/* org.lwjgl.opengl.LinuxContextImplementation */

static __thread PojaContext *current;

static PojaContext *context_of(jlong pointer) {
    return (PojaContext *) (intptr_t) pointer;
}

NATIVE(jlong, opengl_LinuxContextImplementation_nCreate)(JNIEnv *env, jclass self, jlong shared, jboolean on_screen, jint major,
                                                          jint minor, jint core) {
    (void) env, (void) self;
    return (jlong) (intptr_t) poja_gl_create(context_of(shared), on_screen == JNI_TRUE, major, minor, core);
}

NATIVE(void, opengl_LinuxContextImplementation_nSwap)(JNIEnv *env, jclass self, jlong context) {
    (void) env, (void) self;
    poja_gl_swap(context_of(context));
}

NATIVE(jboolean, opengl_LinuxContextImplementation_nMakeCurrent)(JNIEnv *env, jclass self, jlong context) {
    (void) env, (void) self;
    if (!poja_gl_make_current(context_of(context))) return JNI_FALSE;
    current = context_of(context);
    return JNI_TRUE;
}

NATIVE(jboolean, opengl_LinuxContextImplementation_nIsCurrent)(JNIEnv *env, jclass self, jlong context) {
    (void) env, (void) self;
    return context && current == context_of(context) ? JNI_TRUE : JNI_FALSE;
}

NATIVE(void, opengl_LinuxContextImplementation_nSwapInterval)(JNIEnv *env, jclass self, jint interval) {
    (void) env, (void) self;
    poja_gl_interval(interval);
}

NATIVE(void, opengl_LinuxContextImplementation_nDestroy)(JNIEnv *env, jclass self, jlong context) {
    (void) env, (void) self;
    if (current == context_of(context)) current = NULL;
    poja_gl_destroy(context_of(context));
}

NATIVE(jstring, opengl_LinuxContextImplementation_nError)(JNIEnv *env, jclass self) {
    (void) self;
    return java_string(env, poja_gl_error());
}
