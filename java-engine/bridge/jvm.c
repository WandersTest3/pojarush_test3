#include "bridge.h"
#include "jvm.h"

#include <dirent.h>
#include <dlfcn.h>
#include <errno.h>
#include <fcntl.h>
#include <pthread.h>
#include <signal.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <unistd.h>

static int log_file = -1;
static char exit_file[1024];

static void write_all(int fd, const char *text, size_t length) {
    while (length > 0) {
        ssize_t n = write(fd, text, length);
        if (n < 0 && errno == EINTR) continue;
        if (n <= 0) return;
        text += n;
        length -= (size_t)n;
    }
}

static void say(const char *text) {
    LOGI("%s", text);
    if (log_file >= 0) {
        write_all(log_file, "[Pojarush] ", 11);
        write_all(log_file, text, strlen(text));
        write_all(log_file, "\n", 1);
    }
}

/* What Java and its libraries print, into the game's log and logcat. */
static void *copy_output(void *argument) {
    int from = (int)(intptr_t)argument;
    char buffer[4096];
    size_t kept = 0;
    for (;;) {
        ssize_t n = read(from, buffer + kept, sizeof buffer - 1 - kept);
        if (n < 0 && errno == EINTR) continue;
        if (n <= 0) break;
        if (log_file >= 0) write_all(log_file, buffer + kept, (size_t)n);
        kept += (size_t)n;
        buffer[kept] = 0;
        char *line = buffer, *end;
        while ((end = strchr(line, '\n'))) {
            *end = 0;
            __android_log_write(ANDROID_LOG_INFO, "Minecraft", line);
            line = end + 1;
        }
        kept = strlen(line);
        if (kept >= sizeof buffer - 1) {
            __android_log_write(ANDROID_LOG_INFO, "Minecraft", line);
            kept = 0;
        }
        memmove(buffer, line, kept);
    }
    return NULL;
}

void poja_log_to(const char *path) {
    log_file = open(path, O_WRONLY | O_CREAT | O_APPEND | O_CLOEXEC, 0664);
    int ends[2];
    if (pipe(ends) != 0) return;
    setvbuf(stdout, NULL, _IOLBF, 0);
    setvbuf(stderr, NULL, _IONBF, 0);
    dup2(ends[1], STDOUT_FILENO);
    dup2(ends[1], STDERR_FILENO);
    close(ends[1]);
    pthread_t thread;
    if (pthread_create(&thread, NULL, copy_output, (void *)(intptr_t)ends[0]) == 0) pthread_detach(thread);
}

static void end_process(int code) {
    if (exit_file[0]) {
        int fd = open(exit_file, O_WRONLY | O_CREAT | O_TRUNC | O_CLOEXEC, 0664);
        if (fd >= 0) {
            char text[16];
            int n = snprintf(text, sizeof text, "%d", code);
            write_all(fd, text, (size_t)n);
            close(fd);
        }
    }
    fflush(stdout);
    fflush(stderr);
    /* The last lines go through `copy_output`. */
    usleep(150 * 1000);
    if (log_file >= 0) fsync(log_file);
    _exit(code);
}

static void on_exit_hook(int code) {
    char text[64];
    snprintf(text, sizeof text, "Java ended with code %d", code);
    say(text);
    end_process(code);
}

static void on_abort_hook(void) {
    say("Java stopped: abort");
    /* abort() would run what the phone's own libraries left for the end, in the middle of everything. */
    end_process(134);
}

static void *open_library(const char *path, int needed) {
    if (access(path, R_OK) != 0) {
        if (needed) {
            char text[1200];
            snprintf(text, sizeof text, "%s is missing", path);
            say(text);
        }
        return NULL;
    }
    void *handle = dlopen(path, RTLD_NOW | RTLD_GLOBAL);
    if (!handle) {
        char text[2048];
        snprintf(text, sizeof text, "%s did not open: %s", path, dlerror());
        say(text);
    }
    return handle;
}

/* Java's own libraries find each other by name only when they are open already. */
static void *open_java(const char *home) {
    static const char *const places[] = {"lib", "lib/aarch64", "lib/aarch32", "lib/arm", "lib/amd64", "lib/i386", NULL};
    static const char *const names[] = {
        "libtinyiconv.so", "libverify.so", "libjava.so", "libnet.so", "libnio.so", "libzip.so", "libjimage.so", "libmanagement.so", "libfreetype.so",
        "libawt.so", "libawt_headless.so", "libfontmanager.so", "libjawt.so", NULL,
    };
    char path[2048];
    for (int i = 0; places[i]; i++) {
        snprintf(path, sizeof path, "%s/%s/server/libjvm.so", home, places[i]);
        if (access(path, R_OK) != 0) {
            snprintf(path, sizeof path, "%s/%s/client/libjvm.so", home, places[i]);
            if (access(path, R_OK) != 0) continue;
        }
        char library[2048];
        snprintf(library, sizeof library, "%s/%s/jli/libjli.so", home, places[i]);
        if (access(library, R_OK) != 0) snprintf(library, sizeof library, "%s/%s/libjli.so", home, places[i]);
        if (access(library, R_OK) == 0) open_library(library, 0);
        void *jvm = open_library(path, 1);
        if (!jvm) return NULL;
        for (int n = 0; names[n]; n++) {
            snprintf(library, sizeof library, "%s/%s/%s", home, places[i], names[n]);
            if (access(library, R_OK) == 0) open_library(library, 0);
        }
        return jvm;
    }
    say("There is no libjvm.so in the Java folder");
    return NULL;
}

/* Signals Android's runtime blocked or took for itself, as a program of its own starts with. */
static void default_signals(void) {
    static const int signals[] = {SIGPIPE, SIGCHLD, SIGUSR2, SIGTERM, SIGHUP, SIGINT};
    struct sigaction action;
    memset(&action, 0, sizeof action);
    action.sa_handler = SIG_DFL;
    for (size_t i = 0; i < sizeof signals / sizeof *signals; i++) sigaction(signals[i], &action, NULL);
    sigset_t none;
    sigemptyset(&none);
    sigaddset(&none, SIGQUIT);
    sigaddset(&none, SIGUSR1);
    pthread_sigmask(SIG_UNBLOCK, &none, NULL);
}

static void *run(void *argument) {
    PojaJava *java = argument;
    default_signals();
    void *library = open_java(java->home);
    if (!library) end_process(121);
    jint (*create)(JavaVM **, void **, void *) = (jint(*)(JavaVM **, void **, void *))dlsym(library, "JNI_CreateJavaVM");
    if (!create) {
        say("libjvm.so has no JNI_CreateJavaVM");
        end_process(121);
    }
    JavaVMOption *options = calloc((size_t)java->options_count + 2, sizeof *options);
    int count = 0;
    options[count++] = (JavaVMOption){.optionString = "exit", .extraInfo = (void *)on_exit_hook};
    options[count++] = (JavaVMOption){.optionString = "abort", .extraInfo = (void *)on_abort_hook};
    for (int i = 0; i < java->options_count; i++) options[count++].optionString = java->options[i];
    JavaVMInitArgs arguments = {.version = JNI_VERSION_1_6, .nOptions = count, .options = options, .ignoreUnrecognized = JNI_TRUE};
    JavaVM *vm = NULL;
    JNIEnv *env = NULL;
    jint made = create(&vm, (void **)&env, &arguments);
    free(options);
    if (made != JNI_OK) {
        char text[96];
        snprintf(text, sizeof text, "Java did not start (%d): is there enough memory for it?", made);
        say(text);
        end_process(122);
    }
    char *path = strdup(java->main_class);
    for (char *c = path; *c; c++) if (*c == '.') *c = '/';
    jclass main_class = (*env)->FindClass(env, path);
    free(path);
    jmethodID main_method = main_class ? (*env)->GetStaticMethodID(env, main_class, "main", "([Ljava/lang/String;)V") : NULL;
    if (!main_method) {
        (*env)->ExceptionDescribe(env);
        say("The game's main class was not found");
        end_process(123);
    }
    jclass string = (*env)->FindClass(env, "java/lang/String");
    jobjectArray list = (*env)->NewObjectArray(env, java->arguments_count, string, NULL);
    for (int i = 0; i < java->arguments_count; i++) {
        jstring text = (*env)->NewStringUTF(env, java->arguments[i]);
        (*env)->SetObjectArrayElement(env, list, i, text);
        (*env)->DeleteLocalRef(env, text);
    }
    (*env)->CallStaticVoidMethod(env, main_class, main_method, list);
    int code = 0;
    if ((*env)->ExceptionCheck(env)) {
        (*env)->ExceptionDescribe(env);
        code = 1;
    }
    /* As java itself does: the main thread is over for the threads that wait for it to be. */
    (*vm)->DetachCurrentThread(vm);
    (*vm)->DestroyJavaVM(vm);
    on_exit_hook(code);
    return NULL;
}

int poja_java_start(PojaJava *java) {
    if (java->exit_file) snprintf(exit_file, sizeof exit_file, "%s", java->exit_file);
    pthread_attr_t attributes;
    pthread_attr_init(&attributes);
    pthread_attr_setstacksize(&attributes, sizeof(void *) == 8 ? 16u << 20 : 8u << 20);
    pthread_attr_setdetachstate(&attributes, PTHREAD_CREATE_DETACHED);
    pthread_t thread;
    int failed = pthread_create(&thread, &attributes, run, java);
    pthread_attr_destroy(&attributes);
    return failed == 0;
}
