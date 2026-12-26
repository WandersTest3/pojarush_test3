#include "bridge.h"

#include <errno.h>
#include <math.h>
#include <pthread.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>

#define QUEUE 2048

static pthread_mutex_t lock = PTHREAD_MUTEX_INITIALIZER;
static pthread_cond_t changed;
static pthread_once_t once = PTHREAD_ONCE_INIT;

static ANativeWindow *window;
static unsigned serial;
static int width = 1280, height = 720;
static double refresh = 60;
static PojaEvent queue[QUEUE];
static unsigned head, tail;
static int woken;
static int grabbed, typing;
static unsigned frames;

static void prepare(void) {
    pthread_condattr_t attributes;
    pthread_condattr_init(&attributes);
    pthread_condattr_setclock(&attributes, CLOCK_MONOTONIC);
    pthread_cond_init(&changed, &attributes);
    pthread_condattr_destroy(&attributes);
}

static void take(void) {
    pthread_once(&once, prepare);
    pthread_mutex_lock(&lock);
}

static struct timespec deadline(double seconds) {
    struct timespec at;
    clock_gettime(CLOCK_MONOTONIC, &at);
    double whole = floor(seconds);
    at.tv_sec += (time_t)whole;
    at.tv_nsec += (long)((seconds - whole) * 1e9);
    if (at.tv_nsec >= 1000000000L) {
        at.tv_nsec -= 1000000000L;
        at.tv_sec++;
    }
    return at;
}

void poja_push(PojaEvent event) {
    take();
    PojaEvent *last = head != tail ? &queue[(tail + QUEUE - 1) % QUEUE] : NULL;
    if (last && last->kind == event.kind && event.kind == POJA_CURSOR) {
        *last = event;
    } else if (last && last->kind == event.kind && event.kind == POJA_MOTION) {
        last->x += event.x;
        last->y += event.y;
    } else {
        unsigned next = (tail + 1) % QUEUE;
        if (next == head) head = (head + 1) % QUEUE;
        queue[tail] = event;
        tail = next;
    }
    pthread_cond_broadcast(&changed);
    pthread_mutex_unlock(&lock);
}

int poja_next_event(PojaEvent *event) {
    take();
    int found = head != tail;
    if (found) {
        *event = queue[head];
        head = (head + 1) % QUEUE;
    }
    pthread_mutex_unlock(&lock);
    return found;
}

void poja_wait_events(double seconds) {
    take();
    if (seconds < 0) {
        while (head == tail && !woken) pthread_cond_wait(&changed, &lock);
    } else {
        struct timespec at = deadline(seconds);
        while (head == tail && !woken)
            if (pthread_cond_timedwait(&changed, &lock, &at) == ETIMEDOUT) break;
    }
    woken = 0;
    pthread_mutex_unlock(&lock);
}

void poja_wake(void) {
    take();
    woken = 1;
    pthread_cond_broadcast(&changed);
    pthread_mutex_unlock(&lock);
}

void poja_give_window(ANativeWindow *next) {
    take();
    ANativeWindow *old = window;
    window = next;
    serial++;
    pthread_cond_broadcast(&changed);
    pthread_mutex_unlock(&lock);
    if (old) ANativeWindow_release(old);
}

void poja_give_size(int w, int h, double hz) {
    take();
    int differs = w != width || h != height;
    width = w;
    height = h;
    if (hz > 1) refresh = hz;
    pthread_mutex_unlock(&lock);
    if (differs) poja_push((PojaEvent){.kind = POJA_SIZE, .a = w, .b = h});
}

ANativeWindow *poja_window(int ms, unsigned *at_serial) {
    take();
    struct timespec at = deadline(ms / 1000.0);
    while (!window && ms > 0)
        if (pthread_cond_timedwait(&changed, &lock, &at) == ETIMEDOUT) break;
    ANativeWindow *found = window;
    if (found) ANativeWindow_acquire(found);
    if (at_serial) *at_serial = serial;
    pthread_mutex_unlock(&lock);
    return found;
}

unsigned poja_window_serial(void) {
    take();
    unsigned now = serial;
    pthread_mutex_unlock(&lock);
    return now;
}

void poja_window_size(int *w, int *h) {
    take();
    if (w) *w = width;
    if (h) *h = height;
    pthread_mutex_unlock(&lock);
}

double poja_refresh_rate(void) {
    return refresh;
}

void poja_set_grabbed(int now) {
    __atomic_store_n(&grabbed, now != 0, __ATOMIC_RELEASE);
}

int poja_is_grabbed(void) {
    return __atomic_load_n(&grabbed, __ATOMIC_ACQUIRE);
}

void poja_set_typing(int now) {
    __atomic_store_n(&typing, now != 0, __ATOMIC_RELEASE);
}

int poja_is_typing(void) {
    return __atomic_load_n(&typing, __ATOMIC_ACQUIRE);
}

void poja_frame_shown(void) {
    __atomic_add_fetch(&frames, 1, __ATOMIC_RELAXED);
}

unsigned poja_frames(void) {
    return __atomic_load_n(&frames, __ATOMIC_RELAXED);
}
