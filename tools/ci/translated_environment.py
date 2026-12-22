#!/usr/bin/env python3
"""Makes the launcher's settings for the game reach a phone's library in an emulator that
translates ARM code (.github/workflows/phone.yml).

There the library has a C library of its own, with its own environment variables, so what
HorizonActivity sets with `Os.setenv` never gets to it: a small library sets them again on that
side. On a phone there is one C library. Changes the working copy, for that test only.
"""
import os
import re
import subprocess
from pathlib import Path

JAVA = Path("Pojarush/src/main/java/com/wanderstest3/pojarush/horizon")
LIBS = Path("Pojarush/src/main/jniLibs/arm64-v8a")

activity = JAVA / "HorizonActivity.kt"
source = activity.read_text()
source, sets = re.subn(r"\bOs\.setenv\(", "TranslatedEnvironment.set(", source)
source, drops = re.subn(r"\bOs\.unsetenv\(", "TranslatedEnvironment.drop(", source)
assert sets and drops, "HorizonActivity.kt sets nothing"
activity.write_text(source)

(JAVA / "TranslatedEnvironment.kt").write_text('''package com.wanderstest3.pojarush.horizon

import android.system.Os

internal object TranslatedEnvironment {
    init {
        System.loadLibrary("translated_environment")
    }

    @JvmStatic
    private external fun put(name: String, value: String?)

    fun set(name: String, value: String, overwrite: Boolean) {
        Os.setenv(name, value, overwrite)
        put(name, value)
    }

    fun drop(name: String) {
        Os.unsetenv(name)
        put(name, null)
    }
}
''')

c = Path("translated_environment.c")
c.write_text('''#include <jni.h>
#include <stdlib.h>

JNIEXPORT void JNICALL Java_com_wanderstest3_pojarush_horizon_TranslatedEnvironment_put(
    JNIEnv *env, jclass type, jstring name, jstring value) {
    const char *n = (*env)->GetStringUTFChars(env, name, 0);
    if (value) {
        const char *v = (*env)->GetStringUTFChars(env, value, 0);
        setenv(n, v, 1);
        (*env)->ReleaseStringUTFChars(env, value, v);
    } else {
        unsetenv(n);
    }
    (*env)->ReleaseStringUTFChars(env, name, n);
}
''')
ndk = sorted((Path(os.environ["ANDROID_HOME"]) / "ndk").iterdir())[-1]
clang = next(ndk.glob("toolchains/llvm/prebuilt/*/bin/clang"))
subprocess.run([clang, "--target=aarch64-linux-android26", "-shared", "-fPIC", "-O1", c,
                "-o", LIBS / "libtranslated_environment.so"], check=True)
print(f"{sets + drops} settings of the game set on the translated side too")
