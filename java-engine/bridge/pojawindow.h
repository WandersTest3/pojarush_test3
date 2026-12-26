/* The phone's screen, input and OpenGL as Minecraft Java's window libraries see them.
 * libpojarush_java.so exports it; Pojarush's GLFW, SDL3 and LWJGL 2 backends use it. */
#pragma once

#include <android/native_window.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

#define POJA_API __attribute__((visibility("default")))

enum {
    POJA_KEY = 1,  /* a: GLFW key, b: 1 down, 0 up, 2 repeat, c: GLFW modifiers */
    POJA_CHAR,     /* a: code point */
    POJA_BUTTON,   /* a: GLFW button, b: 1 down, 0 up, c: GLFW modifiers */
    POJA_SCROLL,   /* x, y: lines */
    POJA_CURSOR,   /* x, y: pixels of the window */
    POJA_MOTION,   /* x, y: how far a grabbed pointer moved */
    POJA_SIZE,     /* a, b: pixels */
    POJA_FOCUS,    /* a: whether the game is on screen */
    POJA_CLOSE,
};

typedef struct {
    int32_t kind, a, b, c;
    double x, y;
} PojaEvent;

/* The next event, 0 when there is none. */
POJA_API int poja_next_event(PojaEvent *event);
/* Waits for an event or `poja_wake`, for `seconds` at most (negative: for as long as it takes). */
POJA_API void poja_wait_events(double seconds);
POJA_API void poja_wake(void);

POJA_API void poja_window_size(int *width, int *height);
POJA_API double poja_refresh_rate(void);
/* The surface on screen with a reference for the caller, or NULL. Waits up to `ms` for one. */
POJA_API ANativeWindow *poja_window(int ms, unsigned *serial);
/* Changes every time Android gives a surface or takes it away. */
POJA_API unsigned poja_window_serial(void);

/* Whether the game took the pointer: the touch controls look around instead of pointing. */
POJA_API void poja_set_grabbed(int grabbed);
/* Whether the game reads text now, and where its field is. */
POJA_API void poja_set_typing(int typing);
POJA_API const char *poja_clipboard(void);
POJA_API void poja_set_clipboard(const char *text);
/* Opens a link in the phone's browser. */
POJA_API void poja_open_url(const char *url);

typedef struct PojaContext PojaContext;

/* An OpenGL context of the chosen renderer. `on_screen` contexts draw in the window, one at a
 * time; the others draw nowhere. `major`, `minor` and `core` count for a desktop OpenGL only. */
POJA_API PojaContext *poja_gl_create(PojaContext *share, int on_screen, int major, int minor, int core);
POJA_API int poja_gl_make_current(PojaContext *context);
POJA_API void poja_gl_swap(PojaContext *context);
POJA_API void poja_gl_interval(int interval);
POJA_API void *poja_gl_address(const char *name);
POJA_API void poja_gl_destroy(PojaContext *context);
/* What went wrong in the last call that failed. */
POJA_API const char *poja_gl_error(void);

/* Frames shown since the game started. */
POJA_API unsigned poja_frames(void);
/* A frame shown by something else than `poja_gl_swap` (Vulkan). */
POJA_API void poja_frame_shown(void);

#ifdef __cplusplus
}
#endif
