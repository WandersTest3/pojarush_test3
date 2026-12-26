#pragma once

#include <jni.h>

typedef struct {
    char *home, *main_class, *exit_file;
    char **options, **arguments;
    int options_count, arguments_count;
} PojaJava;

/* Everything printed from now on goes to `path`. */
void poja_log_to(const char *path);
/* Starts Java on a thread of its own, which ends the process when the game ends. */
int poja_java_start(PojaJava *java);
