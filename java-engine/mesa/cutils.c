/* The four functions Mesa's build for Android takes from libcutils.so, a library of the system that
 * apps may not open. This one has its name, and is open before Mesa asks for it. */
#include <stdint.h>
#include <string.h>
#include <sys/system_properties.h>

#define SHOWN __attribute__((visibility("default")))

SHOWN int property_get(const char *key, char *value, const char *otherwise) {
    int length = __system_property_get(key, value);
    if (length > 0 || !otherwise) return length;
    length = (int)strlen(otherwise);
    if (length >= PROP_VALUE_MAX) length = PROP_VALUE_MAX - 1;
    memcpy(value, otherwise, (size_t)length);
    value[length] = '\0';
    return length;
}

/* The system's tracing, which stays off. */
SHOWN uint64_t atrace_get_enabled_tags(void) {
    return 0;
}

SHOWN void atrace_begin_body(const char *name) {
    (void)name;
}

SHOWN void atrace_end_body(void) {
}
