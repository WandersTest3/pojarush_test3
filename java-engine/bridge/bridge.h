#pragma once

#include "pojawindow.h"

#include <android/log.h>

#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, "PojarushJava", __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, "PojarushJava", __VA_ARGS__)

void poja_push(PojaEvent event);
void poja_give_window(ANativeWindow *next);
void poja_give_size(int width, int height, double refresh);
int poja_is_grabbed(void);
int poja_is_typing(void);
