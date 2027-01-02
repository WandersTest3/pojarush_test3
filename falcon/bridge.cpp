// Falcon inside Pojarush: FalconBridge (Kotlin) gives the game a surface, a mouse and keys, and starts main() on a thread of its own.
// Part of Falcon as Pojarush changes it: GPL-3.0, like Falcon (falcon/LICENSE and falcon/NOTICE).
// It follows Falcon's own android/native/game_jni.cpp, by Literal and the Falcon contributors (https://github.com/itarqos5/Falcon).

#include "jni_util.hpp"

#include "falcon/platform/android.hpp"

#include <android/log.h>
#include <android/native_window_jni.h>
#include <unistd.h>

#include <cstdio>
#include <cstdlib>
#include <thread>
#include <vector>

int falconMain(int argc, char** argv);  // src/main.cpp

namespace {

using falcon::jni::fromBytes;

JavaVM* g_vm = nullptr;
jclass g_bridge = nullptr;

// Calls a static `void name(byte[])` of FalconBridge.
void tell(const char* name, const std::string& text) {
    const falcon::jni::Attached java(g_vm);
    JNIEnv* env = java.env();
    if (env == nullptr) return;
    if (jmethodID method = env->GetStaticMethodID(g_bridge, name, "([B)V")) {
        jbyteArray bytes = falcon::jni::toBytes(env, text);
        env->CallStaticVoidMethod(g_bridge, method, bytes);
        env->DeleteLocalRef(bytes);
    }
}

// What the program prints goes to the system's log; its own log file is kept as on a desktop.
void forwardOutput() {
    int ends[2];
    if (pipe(ends) != 0) return;
    dup2(ends[1], STDOUT_FILENO);
    dup2(ends[1], STDERR_FILENO);
    close(ends[1]);
    std::thread([reading = ends[0]] {
        FILE* in = fdopen(reading, "r");
        if (in == nullptr) return;
        char line[1024];
        while (std::fgets(line, sizeof line, in) != nullptr) __android_log_write(ANDROID_LOG_INFO, "falcon", line);
    }).detach();
}

}  // namespace

#define BRIDGE(type, name) extern "C" JNIEXPORT type JNICALL Java_com_wanderstest3_pojarush_falcon_FalconBridge_##name

BRIDGE(jint, nativeRun)(JNIEnv* env, jclass bridge, jobjectArray arguments, jbyteArray token) {
    env->GetJavaVM(&g_vm);
    g_bridge = static_cast<jclass>(env->NewGlobalRef(bridge));
    setenv("FALCON_GLES", "1", 1);
    setenv("FALCON_MC_TOKEN", fromBytes(env, token).c_str(), 1);  // (main() takes it out again)
    forwardOutput();

    falcon::android::Host host;
    host.openUrl = [](const std::string& url) { tell("openUrl", url); };
    host.setClipboard = [](const std::string& text) { tell("setClipboard", text); };
    host.showError = [](const std::string& message) { tell("showError", message); };
    host.getClipboard = []() -> std::string {
        const falcon::jni::Attached java(g_vm);
        JNIEnv* e = java.env();
        if (e == nullptr) return {};
        jmethodID method = e->GetStaticMethodID(g_bridge, "getClipboard", "()[B");
        return method != nullptr ? fromBytes(e, static_cast<jbyteArray>(e->CallStaticObjectMethod(g_bridge, method))) : std::string();
    };
    falcon::android::setHost(std::move(host));

    std::vector<std::string> words = {"Falcon"};
    const jsize count = env->GetArrayLength(arguments);
    for (jsize i = 0; i < count; ++i) {
        auto item = static_cast<jbyteArray>(env->GetObjectArrayElement(arguments, i));
        words.push_back(fromBytes(env, item));
        env->DeleteLocalRef(item);
    }
    std::vector<char*> argv;
    for (std::string& word : words) argv.push_back(word.data());
    argv.push_back(nullptr);
    return falconMain(static_cast<int>(words.size()), argv.data());
}

BRIDGE(void, nativeSurface)(JNIEnv* env, jclass, jobject surface) {
    falcon::android::setSurface(surface != nullptr ? ANativeWindow_fromSurface(env, surface) : nullptr);
}
BRIDGE(void, nativeKey)(JNIEnv*, jclass, jint key, jboolean down, jint mods) { falcon::android::pushKey(key, down == JNI_TRUE, mods); }
BRIDGE(void, nativeChar)(JNIEnv*, jclass, jint codePoint) { falcon::android::pushChar(static_cast<unsigned int>(codePoint)); }
BRIDGE(void, nativeButton)(JNIEnv*, jclass, jint button, jboolean down, jint mods) { falcon::android::pushButton(button, down == JNI_TRUE, mods); }
BRIDGE(void, nativeScroll)(JNIEnv*, jclass, jdouble x, jdouble y) { falcon::android::pushScroll(x, y); }
BRIDGE(void, nativeCursor)(JNIEnv*, jclass, jdouble x, jdouble y) { falcon::android::pushCursor(x, y); }
BRIDGE(void, nativeMotion)(JNIEnv*, jclass, jdouble x, jdouble y) { falcon::android::pushMotion(x, y); }
BRIDGE(jboolean, nativeIsGrabbed)(JNIEnv*, jclass) { return falcon::android::cursorCaptured() ? JNI_TRUE : JNI_FALSE; }
BRIDGE(jboolean, nativeIsTyping)(JNIEnv*, jclass) { return falcon::android::typing() ? JNI_TRUE : JNI_FALSE; }
BRIDGE(void, nativeField)(JNIEnv* env, jclass, jfloatArray out) {
    float at[2] = {0.0f, 1.0f};
    falcon::android::fieldAt(at[0], at[1]);
    env->SetFloatArrayRegion(out, 0, 2, at);
}
BRIDGE(jint, nativeFrames)(JNIEnv*, jclass) { return falcon::android::frames(); }
BRIDGE(void, nativeClose)(JNIEnv*, jclass) { falcon::android::requestClose(); }
