#include <dlfcn.h>
#include <jni.h>
#include <malloc.h>
#include <pthread.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>

typedef int (*jli_launch_t)(int, char **, int, const char **, int, const char **,
                            const char *, const char *, const char *, const char *,
                            unsigned char, unsigned char, unsigned char, int);

static void *open_lib(const char *home, const char *relative, int required) {
    char path[4096];
    snprintf(path, sizeof path, "%s/%s", home, relative);
    if (access(path, R_OK) != 0) {
        if (required) fprintf(stderr, "pojajava: %s is missing\n", path);
        return NULL;
    }
    void *handle = dlopen(path, RTLD_NOW | RTLD_GLOBAL);
    if (!handle && required) fprintf(stderr, "pojajava: %s: %s\n", path, dlerror());
    return handle;
}

static void open_beside_self(const char *name) {
    char self[4096];
    ssize_t n = readlink("/proc/self/exe", self, sizeof self - 1);
    if (n <= 0) return;
    self[n] = '\0';
    char *slash = strrchr(self, '/');
    if (!slash) return;
    *slash = '\0';
    char path[4096];
    snprintf(path, sizeof path, "%s/%s", self, name);
    if (!dlopen(path, RTLD_NOW | RTLD_GLOBAL)) fprintf(stderr, "pojajava: %s: %s\n", path, dlerror());
}

/* Java 8 keeps its libraries in a folder of the processor's, and its JLI starts the program again to
 * set a library path Android doesn't read. So its virtual machine starts from here. */
static const char *const PLACES[] = {"lib/aarch64", "lib/aarch32", "lib/arm", "lib/amd64", "lib/i386", NULL};

typedef struct {
    void *jvm;
    int argc;
    char **argv;
    int code;
} Program;

static void *open_java8(const char *home) {
    static const char *const names[] = {"libtinyiconv.so", "libverify.so", "libjava.so", "libnet.so", "libnio.so", "libzip.so", NULL};
    for (int i = 0; PLACES[i]; i++) {
        char name[128];
        snprintf(name, sizeof name, "%s/server/libjvm.so", PLACES[i]);
        void *jvm = open_lib(home, name, 0);
        if (!jvm) {
            snprintf(name, sizeof name, "%s/client/libjvm.so", PLACES[i]);
            jvm = open_lib(home, name, 0);
        }
        if (!jvm) continue;
        for (int n = 0; names[n]; n++) {
            snprintf(name, sizeof name, "%s/%s", PLACES[i], names[n]);
            open_lib(home, name, 0);
        }
        return jvm;
    }
    fprintf(stderr, "pojajava: %s has no libjvm.so\n", home);
    return NULL;
}

static void *run_java8(void *argument) {
    Program *program = argument;
    program->code = 1;
    jint (*create)(JavaVM **, void **, void *) = (jint(*)(JavaVM **, void **, void *))dlsym(program->jvm, "JNI_CreateJavaVM");
    JavaVMOption *options = calloc((size_t)program->argc + 1, sizeof *options);
    if (!create || !options) return NULL;
    int count = 0, at = 1;
    for (; at < program->argc && program->argv[at][0] == '-'; at++) {
        const char *option = program->argv[at];
        if ((!strcmp(option, "-cp") || !strcmp(option, "-classpath")) && at + 1 < program->argc) {
            const char *path = program->argv[++at];
            size_t length = strlen(path) + sizeof "-Djava.class.path=";
            char *text = malloc(length);
            if (!text) return NULL;
            snprintf(text, length, "-Djava.class.path=%s", path);
            options[count++].optionString = text;
        } else options[count++].optionString = program->argv[at];
    }
    if (at >= program->argc) {
        fprintf(stderr, "pojajava: no main class\n");
        return NULL;
    }
    JavaVMInitArgs arguments = {.version = JNI_VERSION_1_6, .nOptions = count, .options = options, .ignoreUnrecognized = JNI_TRUE};
    JavaVM *vm = NULL;
    JNIEnv *env = NULL;
    jint made = create(&vm, (void **)&env, &arguments);
    if (made != JNI_OK) {
        fprintf(stderr, "pojajava: Java did not start: %d\n", made);
        return NULL;
    }
    char *name = strdup(program->argv[at++]);
    for (char *c = name; *c; c++)
        if (*c == '.') *c = '/';
    jclass type = (*env)->FindClass(env, name);
    jmethodID method = type ? (*env)->GetStaticMethodID(env, type, "main", "([Ljava/lang/String;)V") : NULL;
    if (method) {
        jobjectArray list = (*env)->NewObjectArray(env, program->argc - at, (*env)->FindClass(env, "java/lang/String"), NULL);
        for (int i = at; i < program->argc; i++) (*env)->SetObjectArrayElement(env, list, i - at, (*env)->NewStringUTF(env, program->argv[i]));
        (*env)->CallStaticVoidMethod(env, type, method, list);
    }
    program->code = (*env)->ExceptionCheck(env) ? 1 : 0;
    if (program->code) (*env)->ExceptionDescribe(env);
    /* As java itself does: the main thread is over for the threads that wait for it to be. */
    (*vm)->DetachCurrentThread(vm);
    (*vm)->DestroyJavaVM(vm);
    return NULL;
}

static int launch_java8(const char *home, int argc, char **argv) {
    Program program = {.jvm = open_java8(home), .argc = argc, .argv = argv, .code = 1};
    if (!program.jvm) return 1;
    pthread_attr_t attributes;
    pthread_attr_init(&attributes);
    pthread_attr_setstacksize(&attributes, 8u << 20);
    pthread_t thread;
    if (pthread_create(&thread, &attributes, run_java8, &program) != 0) return 1;
    pthread_join(thread, NULL);
    fflush(NULL);
    _exit(program.code);
}

/* Android 11 and newer mark the top byte of every address `malloc` gives, and Java keeps addresses
 * without it: the first one it frees ends the process. An app turns that off in its manifest, a
 * program it starts does it by itself. */
#ifndef M_BIONIC_SET_HEAP_TAGGING_LEVEL
#define M_BIONIC_SET_HEAP_TAGGING_LEVEL (-204)
#endif

int main(int argc, char **argv) {
    mallopt(M_BIONIC_SET_HEAP_TAGGING_LEVEL, 0);
    open_beside_self("libc++_shared.so");
    const char *home = getenv("POJARUSH_JAVA_HOME");
    if (!home || !*home) {
        fprintf(stderr, "pojajava: POJARUSH_JAVA_HOME is not set\n");
        return 1;
    }
    for (int i = 0; PLACES[i]; i++) {
        char folder[4096];
        snprintf(folder, sizeof folder, "%s/%s/libjava.so", home, PLACES[i]);
        if (access(folder, R_OK) == 0) return launch_java8(home, argc, argv);
    }
    void *jli = open_lib(home, "lib/jli/libjli.so", 0);
    if (!jli) jli = open_lib(home, "lib/libjli.so", 1);
    if (!jli) return 1;
    open_lib(home, "lib/server/libjvm.so", 0);
    open_lib(home, "lib/libverify.so", 0);
    open_lib(home, "lib/libjava.so", 0);
    open_lib(home, "lib/libnet.so", 0);
    open_lib(home, "lib/libnio.so", 0);
    open_lib(home, "lib/libzip.so", 0);
    jli_launch_t launch = (jli_launch_t)dlsym(jli, "JLI_Launch");
    if (!launch) {
        fprintf(stderr, "pojajava: JLI_Launch: %s\n", dlerror());
        return 1;
    }
    char exe[4096];
    snprintf(exe, sizeof exe, "%s/bin/java", home);
    argv[0] = exe;
    return launch(argc, argv, 0, NULL, 0, NULL, "25", "25", "java", "openjdk", 0, 1, 0, 0);
}
