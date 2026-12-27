#define _GNU_SOURCE
#include "bridge.h"

#include <EGL/egl.h>
#include <EGL/eglext.h>
#include <dlfcn.h>
#include <pthread.h>
#include <sched.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>

#ifndef EGL_OPENGL_ES3_BIT_KHR
#define EGL_OPENGL_ES3_BIT_KHR 0x40
#endif

struct PojaContext {
    EGLContext context;
    EGLConfig config;
    EGLSurface surface;
    unsigned serial;
    int on_screen;
    int shown; /* `surface` is the window's */
    int major;
};

static struct {
    void *library, *gl;
    EGLDisplay display;
    int desktop, version, ready;
    PojaContext *screen; /* the context that has the window */
    int interval;
    char error[256];
    EGLDisplay (*GetDisplay)(EGLNativeDisplayType);
    EGLBoolean (*Initialize)(EGLDisplay, EGLint *, EGLint *);
    EGLBoolean (*ChooseConfig)(EGLDisplay, const EGLint *, EGLConfig *, EGLint, EGLint *);
    EGLBoolean (*GetConfigAttrib)(EGLDisplay, EGLConfig, EGLint, EGLint *);
    EGLBoolean (*BindAPI)(EGLenum);
    EGLContext (*CreateContext)(EGLDisplay, EGLConfig, EGLContext, const EGLint *);
    EGLBoolean (*DestroyContext)(EGLDisplay, EGLContext);
    EGLSurface (*CreateWindowSurface)(EGLDisplay, EGLConfig, EGLNativeWindowType, const EGLint *);
    EGLSurface (*CreatePbufferSurface)(EGLDisplay, EGLConfig, const EGLint *);
    EGLBoolean (*DestroySurface)(EGLDisplay, EGLSurface);
    EGLBoolean (*MakeCurrent)(EGLDisplay, EGLSurface, EGLSurface, EGLContext);
    EGLBoolean (*SwapBuffers)(EGLDisplay, EGLSurface);
    EGLBoolean (*SwapInterval)(EGLDisplay, EGLint);
    EGLint (*GetError)(void);
    const char *(*QueryString)(EGLDisplay, EGLint);
    void *(*GetProcAddress)(const char *);
    void *(*glXGetProcAddress)(const char *);
} egl;

static pthread_mutex_t lock = PTHREAD_MUTEX_INITIALIZER;

static int fail(const char *what) {
    snprintf(egl.error, sizeof egl.error, "%s (EGL error 0x%x)", what, egl.GetError ? egl.GetError() : 0);
    LOGW("%s", egl.error);
    return 0;
}

const char *poja_gl_error(void) {
    return egl.error;
}

/* What the player asked for goes over what the game asks for. */
static int wanted_interval(int interval) {
    const char *asked = getenv("POJARUSH_VSYNC");
    return asked && *asked ? atoi(asked) : interval;
}

static int start(void) {
    if (egl.ready) return 1;
    const char *egl_name = getenv("POJARUSH_EGL");
    const char *gl_name = getenv("POJARUSH_GL");
    const char *version = getenv("POJARUSH_GLES");
    if (!egl_name || !*egl_name) egl_name = "libEGL.so";
    if (gl_name && *gl_name) {
        egl.gl = dlopen(gl_name, RTLD_NOW | RTLD_GLOBAL);
        if (!egl.gl) {
            snprintf(egl.error, sizeof egl.error, "the renderer did not open: %s", dlerror());
            LOGW("%s", egl.error);
            return 0;
        }
    }
    egl.library = dlopen(egl_name, RTLD_NOW | RTLD_GLOBAL);
    if (!egl.library) {
        snprintf(egl.error, sizeof egl.error, "EGL did not open: %s", dlerror());
        LOGW("%s", egl.error);
        return 0;
    }
#define LOAD(name) *(void **)&egl.name = dlsym(egl.library, "egl" #name)
    LOAD(GetDisplay);
    LOAD(Initialize);
    LOAD(ChooseConfig);
    LOAD(GetConfigAttrib);
    LOAD(BindAPI);
    LOAD(CreateContext);
    LOAD(DestroyContext);
    LOAD(CreateWindowSurface);
    LOAD(CreatePbufferSurface);
    LOAD(DestroySurface);
    LOAD(MakeCurrent);
    LOAD(SwapBuffers);
    LOAD(SwapInterval);
    LOAD(GetError);
    LOAD(QueryString);
    LOAD(GetProcAddress);
#undef LOAD
    if (!egl.GetDisplay || !egl.Initialize || !egl.ChooseConfig || !egl.CreateContext || !egl.MakeCurrent || !egl.SwapBuffers) {
        snprintf(egl.error, sizeof egl.error, "%s has no EGL functions", egl_name);
        LOGW("%s", egl.error);
        return 0;
    }
    if (egl.gl) {
        *(void **)&egl.glXGetProcAddress = dlsym(egl.gl, "glXGetProcAddress");
        if (!egl.glXGetProcAddress) *(void **)&egl.glXGetProcAddress = dlsym(egl.gl, "glXGetProcAddressARB");
    }
    egl.desktop = version && strcmp(version, "desktop") == 0;
    egl.version = version && !egl.desktop ? atoi(version) : 3;
    if (egl.version < 2) egl.version = 3;
    egl.interval = wanted_interval(1);
    egl.display = egl.GetDisplay(EGL_DEFAULT_DISPLAY);
    if (egl.display == EGL_NO_DISPLAY || !egl.Initialize(egl.display, NULL, NULL)) return fail("the display did not start");
    LOGI("EGL %s, %s, OpenGL%s", egl_name, egl.QueryString ? egl.QueryString(egl.display, EGL_VERSION) : "?",
         egl.desktop ? "" : egl.version == 2 ? " ES 2" : " ES 3");
    egl.ready = 1;
    return 1;
}

static int choose(EGLConfig *config, int depth, int stencil) {
    int bit = egl.desktop ? EGL_OPENGL_BIT : egl.version == 2 ? EGL_OPENGL_ES2_BIT : EGL_OPENGL_ES3_BIT_KHR;
    const EGLint wanted[] = {
        EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, EGL_ALPHA_SIZE, 8, EGL_DEPTH_SIZE, depth, EGL_STENCIL_SIZE, stencil,
        EGL_SURFACE_TYPE, EGL_WINDOW_BIT | EGL_PBUFFER_BIT, EGL_RENDERABLE_TYPE, bit, EGL_NONE,
    };
    EGLint found = 0;
    return egl.ChooseConfig(egl.display, wanted, config, 1, &found) && found > 0;
}

static EGLSurface nowhere(PojaContext *context) {
    const EGLint size[] = {EGL_WIDTH, 16, EGL_HEIGHT, 16, EGL_NONE};
    return egl.CreatePbufferSurface(egl.display, context->config, size);
}

static __thread PojaContext *current;

/* The window, or a surface nobody sees while Android has it. */
static int attach(PojaContext *context, int wait_ms) {
    unsigned serial = 0;
    ANativeWindow *window = context->on_screen ? poja_window(wait_ms, &serial) : NULL;
    EGLSurface surface = EGL_NO_SURFACE, hidden = EGL_NO_SURFACE;
    if (context->surface != EGL_NO_SURFACE) {
        /* A window takes one surface at a time, and it is the same window when only its size changed. */
        hidden = nowhere(context);
        if (current == context) {
            if (hidden != EGL_NO_SURFACE) egl.MakeCurrent(egl.display, hidden, hidden, context->context);
            else egl.MakeCurrent(egl.display, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
        }
        egl.DestroySurface(egl.display, context->surface);
        context->surface = EGL_NO_SURFACE;
    }
    if (window) {
        EGLint format = 0;
        if (egl.GetConfigAttrib(egl.display, context->config, EGL_NATIVE_VISUAL_ID, &format) && format)
            ANativeWindow_setBuffersGeometry(window, 0, 0, format);
        surface = egl.CreateWindowSurface(egl.display, context->config, window, NULL);
        ANativeWindow_release(window);
        if (surface == EGL_NO_SURFACE) fail("the window has no OpenGL surface");
    }
    context->shown = surface != EGL_NO_SURFACE;
    context->serial = serial;
    if (!context->shown) surface = hidden != EGL_NO_SURFACE ? hidden : nowhere(context);
    if (surface == EGL_NO_SURFACE) return fail("no surface to draw on");
    context->surface = surface;
    if (current == context) egl.MakeCurrent(egl.display, surface, surface, context->context);
    if (hidden != EGL_NO_SURFACE && hidden != surface) egl.DestroySurface(egl.display, hidden);
    return 1;
}

PojaContext *poja_gl_create(PojaContext *share, int on_screen, int major, int minor, int core) {
    pthread_mutex_lock(&lock);
    PojaContext *context = NULL;
    if (!start()) goto done;
    egl.error[0] = 0;
    EGLConfig config;
    if (!choose(&config, 24, 8) && !choose(&config, 24, 0) && !choose(&config, 16, 0)) {
        fail("no OpenGL configuration fits");
        goto done;
    }
    if (egl.BindAPI && !egl.BindAPI(egl.desktop ? EGL_OPENGL_API : EGL_OPENGL_ES_API)) {
        fail("the renderer has no such OpenGL");
        goto done;
    }
    EGLContext shared = share ? share->context : EGL_NO_CONTEXT;
    EGLContext made = EGL_NO_CONTEXT;
    if (egl.desktop) {
        const EGLint wanted[] = {
            EGL_CONTEXT_MAJOR_VERSION_KHR, major > 0 ? major : 1, EGL_CONTEXT_MINOR_VERSION_KHR, minor > 0 ? minor : 0,
            EGL_CONTEXT_OPENGL_PROFILE_MASK_KHR,
            core ? EGL_CONTEXT_OPENGL_CORE_PROFILE_BIT_KHR : EGL_CONTEXT_OPENGL_COMPATIBILITY_PROFILE_BIT_KHR, EGL_NONE,
        };
        const EGLint any[] = {EGL_NONE};
        if (major > 0) made = egl.CreateContext(egl.display, config, shared, wanted);
        if (made == EGL_NO_CONTEXT) made = egl.CreateContext(egl.display, config, shared, any);
    } else {
        const EGLint wanted[] = {EGL_CONTEXT_CLIENT_VERSION, egl.version, EGL_NONE};
        made = egl.CreateContext(egl.display, config, shared, wanted);
    }
    if (made == EGL_NO_CONTEXT) {
        fail("the OpenGL context was not made");
        goto done;
    }
    context = calloc(1, sizeof *context);
    context->context = made;
    context->config = config;
    context->surface = EGL_NO_SURFACE;
    context->on_screen = on_screen && !egl.screen;
    if (!attach(context, 5000)) {
        egl.DestroyContext(egl.display, made);
        free(context);
        context = NULL;
        goto done;
    }
    if (context->on_screen) egl.screen = context;
done:
    pthread_mutex_unlock(&lock);
    return context;
}

/* With POJARUSH_FAST_CORES the thread that draws stays off the slowest cores. */
static void fast_cores(void) {
    static int done;
    const char *asked = getenv("POJARUSH_FAST_CORES");
    if (done++ || !asked || !*asked) return;
    long speed[64] = {0}, slowest = 0, fastest = 0;
    int count = (int)sysconf(_SC_NPROCESSORS_CONF);
    if (count > 64) count = 64;
    for (int i = 0; i < count; i++) {
        char path[96];
        snprintf(path, sizeof path, "/sys/devices/system/cpu/cpu%d/cpufreq/cpuinfo_max_freq", i);
        FILE *file = fopen(path, "re");
        if (!file) continue;
        if (fscanf(file, "%ld", &speed[i]) != 1) speed[i] = 0;
        fclose(file);
        if (speed[i] <= 0) continue;
        if (!slowest || speed[i] < slowest) slowest = speed[i];
        if (speed[i] > fastest) fastest = speed[i];
    }
    if (!slowest || slowest == fastest) return;
    cpu_set_t cores;
    CPU_ZERO(&cores);
    for (int i = 0; i < count; i++) if (speed[i] > slowest) CPU_SET(i, &cores);
    if (sched_setaffinity(0, sizeof cores, &cores) != 0) LOGW("the fast cores can't be asked for");
    else LOGI("drawing on %d fast cores", CPU_COUNT(&cores));
}

int poja_gl_make_current(PojaContext *context) {
    if (!egl.ready) return 0;
    if (!context) {
        current = NULL;
        return egl.MakeCurrent(egl.display, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
    }
    if (egl.BindAPI) egl.BindAPI(egl.desktop ? EGL_OPENGL_API : EGL_OPENGL_ES_API);
    if (!egl.MakeCurrent(egl.display, context->surface, context->surface, context->context)) return fail("the OpenGL context was not taken");
    int first = current != context;
    current = context;
    if (context->on_screen) fast_cores();
    if (first && context->shown && egl.SwapInterval) egl.SwapInterval(egl.display, egl.interval);
    return 1;
}

void poja_gl_swap(PojaContext *context) {
    if (!context) return;
    if (context->on_screen && context->serial != poja_window_serial()) {
        /* What was drawn went with the old surface: the next frame is the first to show. */
        if (attach(context, 0) && context->shown && egl.SwapInterval) egl.SwapInterval(egl.display, egl.interval);
        return;
    }
    if (!context->shown) {
        /* Behind another app the game goes on, without holding a core. */
        if (context->on_screen) usleep(50 * 1000);
        return;
    }
    if (!egl.SwapBuffers(egl.display, context->surface)) {
        EGLint error = egl.GetError();
        if (error == EGL_BAD_SURFACE || error == EGL_BAD_NATIVE_WINDOW) {
            usleep(5 * 1000);
            if (!attach(context, 0)) return;
        } else if (error != EGL_SUCCESS) {
            static int told;
            if (told++ < 5) LOGW("a frame was not shown (EGL error 0x%x)", error);
        }
        return;
    }
    poja_frame_shown();
}

void poja_gl_interval(int interval) {
    interval = wanted_interval(interval);
    egl.interval = interval;
    if (current && current->shown && egl.SwapInterval) egl.SwapInterval(egl.display, interval);
}

void *poja_gl_address(const char *name) {
    void *found = NULL;
    if (!egl.ready && !start()) return NULL;
    if (egl.glXGetProcAddress) found = egl.glXGetProcAddress(name);
    if (!found && egl.gl) found = dlsym(egl.gl, name);
    if (!found && egl.GetProcAddress) found = egl.GetProcAddress(name);
    return found;
}

/* LWJGL asks an OpenGL library for functions by these names: this library stands for the renderers
 * that only have EGL's way of it. */
POJA_API void *glXGetProcAddress(const char *name) {
    return poja_gl_address(name);
}

POJA_API void *glXGetProcAddressARB(const char *name) {
    return poja_gl_address(name);
}

void poja_gl_destroy(PojaContext *context) {
    if (!context) return;
    pthread_mutex_lock(&lock);
    if (current == context) {
        egl.MakeCurrent(egl.display, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
        current = NULL;
    }
    if (context->surface != EGL_NO_SURFACE) egl.DestroySurface(egl.display, context->surface);
    egl.DestroyContext(egl.display, context->context);
    if (egl.screen == context) egl.screen = NULL;
    free(context);
    pthread_mutex_unlock(&lock);
}
