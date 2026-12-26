#pragma once

#include <stddef.h>

/* Three lines: the version, the GPU and what it lacks. 0 when there is no Vulkan. */
int poja_vulkan_report(const char *library, char *out, size_t size);
