/* The phone's libvulkan.so with the driver the player chose under it (VulkanDrivers.kt).
 *
 * Android's libvulkan.so opens the driver by a name only the system can change. This library has the same
 * name (its soname is libvulkan.so), so what the game opens afterwards by that name is this one, and it hands
 * every call to a second copy of the system's in which the driver's name leads to the chosen file. */
#define _GNU_SOURCE
#include <android/dlext.h>
#include <android/log.h>
#include <dlfcn.h>
#include <elf.h>
#include <fcntl.h>
#include <jni.h>
#include <link.h>
#include <stdarg.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/mman.h>
#include <sys/stat.h>
#include <unistd.h>

#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, "PojarushVulkan", __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, "PojarushVulkan", __VA_ARGS__)

#ifdef __LP64__
#define SYSTEM_LIBRARY "/system/lib64/libvulkan.so"
#else
#define SYSTEM_LIBRARY "/system/lib/libvulkan.so"
#endif

/* The functions of Vulkan that a library may be linked to by name. */
#define FUNCTION(name) #name,
static const char *const names[] = {
#include "functions.h"
};
#undef FUNCTION
#define COUNT (sizeof names / sizeof *names)

__attribute__((visibility("hidden"))) void *pojarush_vk[COUNT];

enum {
#define FUNCTION(name) INDEX_##name,
#include "functions.h"
#undef FUNCTION
};

#define TEXT(x) #x
#define VALUE(x) TEXT(x)
#if defined(__aarch64__)
#define JUMP "adrp x16, pojarush_vk\n add x16, x16, :lo12:pojarush_vk\n ldr x16, [x16, %c0]\n br x16"
#elif defined(__arm__)
#define JUMP "ldr ip, 1f\n 2: add ip, pc, ip\n ldr ip, [ip, %0]\n bx ip\n .balign 4\n 1: .word pojarush_vk - (2b + 8)"
#elif defined(__x86_64__)
#define JUMP "movq pojarush_vk+%c0(%%rip), %%rax\n jmp *%%rax"
#endif
#ifdef __arm__
#define NAKED __attribute__((naked, target("arm"), visibility("default")))
#else
#define NAKED __attribute__((naked, visibility("default")))
#endif
#define FUNCTION(name) NAKED void name(void) { __asm__ volatile(JUMP ::"i"(INDEX_##name * sizeof(void *))); }
#include "functions.h"
#undef FUNCTION

typedef void *(*Open)(const char *name, int flags, const void *caller);
typedef void *(*OpenExt)(const char *name, int flags, const android_dlextinfo *info, const void *caller);

static Open linker_open;
static OpenExt linker_open_ext;
static void *driver;
static int driver_taken;
static void *(*real_sphal)(const char *, int);
static char error[1024];

/* Android's linker opens a library for whoever `caller` belongs to: this is the system's. */
static const void *system_caller(void) {
    return (const void *)&dlsym;
}

static int fail(const char *format, ...) {
    va_list list;
    va_start(list, format);
    vsnprintf(error, sizeof error, format, list);
    va_end(list);
    LOGW("%s", error);
    return 0;
}

static const char *why(void) {
    const char *text = dlerror();
    return text ? text : "?";
}

/* A function a loaded library exports, whichever namespace the library is in. */
static void *exported(const struct dl_phdr_info *info, const char *name) {
    const ElfW(Dyn) *entry = NULL;
    for (int i = 0; i < info->dlpi_phnum; i++)
        if (info->dlpi_phdr[i].p_type == PT_DYNAMIC) entry = (const ElfW(Dyn) *)(info->dlpi_addr + info->dlpi_phdr[i].p_vaddr);
    if (!entry) return NULL;
    const ElfW(Sym) *symbols = NULL;
    const char *strings = NULL;
    const uint32_t *hash = NULL, *gnu = NULL;
    for (; entry->d_tag != DT_NULL; entry++) {
        const void *at = (const void *)(info->dlpi_addr + entry->d_un.d_ptr);
        if (entry->d_tag == DT_SYMTAB) symbols = at;
        else if (entry->d_tag == DT_STRTAB) strings = at;
        else if (entry->d_tag == DT_HASH) hash = at;
        else if (entry->d_tag == DT_GNU_HASH) gnu = at;
    }
    if (!symbols || !strings) return NULL;
    size_t count = 0;
    if (hash) {
        count = hash[1];
    } else if (gnu) {
        const uint32_t *buckets = gnu + 4 + gnu[2] * (sizeof(ElfW(Addr)) / sizeof(uint32_t)), *chain = buckets + gnu[0];
        uint32_t last = 0;
        for (uint32_t i = 0; i < gnu[0]; i++) if (buckets[i] > last) last = buckets[i];
        if (last >= gnu[1]) {
            while (!(chain[last - gnu[1]] & 1)) last++;
            count = last + 1;
        }
    }
    for (size_t i = 1; i < count; i++)
        if (symbols[i].st_shndx != SHN_UNDEF && strcmp(strings + symbols[i].st_name, name) == 0) return (void *)(info->dlpi_addr + symbols[i].st_value);
    return NULL;
}

static int find_linker(struct dl_phdr_info *info, size_t size, void *data) {
    (void)size, (void)data;
    if (!info->dlpi_name || (!strstr(info->dlpi_name, "linker") && !strstr(info->dlpi_name, "ld-android"))) return 0;
    linker_open = (Open)exported(info, "__loader_dlopen");
    linker_open_ext = (OpenExt)exported(info, "__loader_android_dlopen_ext");
    return linker_open && linker_open_ext;
}

static int is_driver(const char *name) {
    return driver && name && strncmp(name, "vulkan.", 7) == 0;
}

static void *open_sphal(const char *name, int flags) {
    if (!is_driver(name)) return real_sphal(name, flags);
    driver_taken = 1;
    return driver;
}

static void *open_ext(const char *name, int flags, const android_dlextinfo *info) {
    if (!is_driver(name)) return linker_open_ext(name, flags, info, system_caller());
    driver_taken = 1;
    return driver;
}

/* Puts `to` wherever `library` keeps the address `from` to call it. */
static int redirect(void *library, const void *from, const void *to) {
    Dl_info place;
    void *inside = dlsym(library, "vkGetInstanceProcAddr");
    if (!from || !inside || !dladdr(inside, &place)) return 0;
    const char *base = place.dli_fbase;
    const ElfW(Ehdr) *header = (const ElfW(Ehdr) *)base;
    const ElfW(Phdr) *parts = (const ElfW(Phdr) *)(base + header->e_phoff);
    const size_t page = (size_t)sysconf(_SC_PAGESIZE);
    ElfW(Addr) bias = 0, sealed = 0, sealed_end = 0;
    for (int i = 0; i < header->e_phnum; i++)
        if (parts[i].p_type == PT_LOAD) {
            bias = (ElfW(Addr))base - (parts[i].p_vaddr & ~(ElfW(Addr))(page - 1));
            break;
        }
    for (int i = 0; i < header->e_phnum; i++)
        if (parts[i].p_type == PT_GNU_RELRO) {
            sealed = bias + parts[i].p_vaddr;
            sealed_end = sealed + parts[i].p_memsz;
        }
    int changed = 0;
    for (int i = 0; i < header->e_phnum; i++) {
        if (parts[i].p_type != PT_LOAD || !(parts[i].p_flags & PF_W)) continue;
        ElfW(Addr) at = (bias + parts[i].p_vaddr + sizeof(void *) - 1) & ~(ElfW(Addr))(sizeof(void *) - 1);
        const ElfW(Addr) end = bias + parts[i].p_vaddr + parts[i].p_filesz;
        for (; at + sizeof(void *) <= end; at += sizeof(void *)) {
            const void **slot = (const void **)at;
            if (*slot != from) continue;
            void *start = (void *)(at & ~(ElfW(Addr))(page - 1));
            const int shut = at >= sealed && at < sealed_end;
            if (shut && mprotect(start, page, PROT_READ | PROT_WRITE) != 0) continue;
            *slot = to;
            if (shut) mprotect(start, page, PROT_READ);
            changed++;
        }
    }
    return changed;
}

/* The libraries a file asks for, a name after each other's end; the caller frees it. */
static char *needed(const char *path) {
    char *names_found = NULL;
    int file = open(path, O_RDONLY | O_CLOEXEC);
    struct stat about;
    if (file < 0) return NULL;
    if (fstat(file, &about) != 0 || (size_t)about.st_size < sizeof(ElfW(Ehdr))) goto close_file;
    const size_t size = (size_t)about.st_size;
    const char *data = mmap(NULL, size, PROT_READ, MAP_PRIVATE, file, 0);
    if (data == MAP_FAILED) goto close_file;
    const ElfW(Ehdr) *header = (const ElfW(Ehdr) *)data;
    if (memcmp(data, ELFMAG, SELFMAG) != 0 || header->e_phoff + (size_t)header->e_phnum * sizeof(ElfW(Phdr)) > size) goto unmap;
    const ElfW(Phdr) *parts = (const ElfW(Phdr) *)(data + header->e_phoff);
    size_t from = 0, length = 0, strings = 0;
    for (int i = 0; i < header->e_phnum; i++)
        if (parts[i].p_type == PT_DYNAMIC) {
            from = parts[i].p_offset;
            length = parts[i].p_filesz;
        }
    if (!length || from + length > size) goto unmap;
    const ElfW(Dyn) *entries = (const ElfW(Dyn) *)(data + from);
    const size_t count = length / sizeof *entries;
    for (size_t i = 0; i < count && entries[i].d_tag != DT_NULL; i++)
        if (entries[i].d_tag == DT_STRTAB)
            for (int n = 0; n < header->e_phnum; n++)
                if (parts[n].p_type == PT_LOAD && entries[i].d_un.d_ptr >= parts[n].p_vaddr && entries[i].d_un.d_ptr < parts[n].p_vaddr + parts[n].p_filesz)
                    strings = entries[i].d_un.d_ptr - parts[n].p_vaddr + parts[n].p_offset;
    if (!strings) goto unmap;
    size_t used = 0;
    for (size_t i = 0; i < count && entries[i].d_tag != DT_NULL; i++) {
        if (entries[i].d_tag != DT_NEEDED || strings + entries[i].d_un.d_val >= size) continue;
        const char *name = data + strings + entries[i].d_un.d_val;
        const size_t long_ = strnlen(name, size - (size_t)(name - data));
        char *more = realloc(names_found, used + long_ + 2);
        if (!more) break;
        names_found = more;
        memcpy(names_found + used, name, long_);
        used += long_;
        names_found[used++] = 0;
        names_found[used] = 0;
    }
unmap:
    munmap((void *)data, size);
close_file:
    close(file);
    return names_found;
}

/* Opens a library as one of the system's, and before it the ones it needs that came with it or are the app's. */
static void *open_with_its_own(const char *path, const char *folder, const char *app, int depth) {
    char *all = depth < 6 ? needed(path) : NULL;
    for (const char *name = all; name && *name; name += strlen(name) + 1) {
        char beside[1024];
        snprintf(beside, sizeof beside, "%s/%s", folder, name);
        if (access(beside, R_OK) == 0 && strcmp(beside, path) != 0) {
            open_with_its_own(beside, folder, app, depth + 1);
            continue;
        }
        snprintf(beside, sizeof beside, "%s/%s", app, name);
        if (strncmp(name, "libc++_shared", 13) == 0 && access(beside, R_OK) == 0) linker_open(beside, RTLD_NOW | RTLD_GLOBAL, system_caller());
    }
    free(all);
    void *opened = linker_open(path, RTLD_NOW | (depth ? RTLD_GLOBAL : RTLD_LOCAL), system_caller());
    if (!opened) fail("%s", why());
    return opened;
}

static void take_from(void *library) {
    for (size_t i = 0; i < COUNT; i++) pojarush_vk[i] = dlsym(library, names[i]);
}

/* Until there is a driver, and when it doesn't open, the calls go to the system's. */
static int use_system(void) {
    if (!linker_open) dl_iterate_phdr(find_linker, NULL);
    void *library = linker_open ? linker_open("libvulkan.so", RTLD_NOW | RTLD_LOCAL, system_caller()) : NULL;
    if (!library) library = dlopen(SYSTEM_LIBRARY, RTLD_NOW | RTLD_LOCAL);
    if (!library) return fail("%s", why());
    take_from(library);
    return 1;
}

static int use(const char *path, const char *app) {
    if (!linker_open || !linker_open_ext) return fail("this Android's linker opens no other drivers");
    char folder[1024];
    snprintf(folder, sizeof folder, "%s", path);
    char *slash = strrchr(folder, '/');
    if (slash) *slash = 0;
    void *opened = open_with_its_own(path, folder, app, 0);
    if (!opened) return 0;
    if (!dlsym(opened, "HMI")) return fail("%s is no Vulkan driver for Android", slash ? slash + 1 : path);

    const android_dlextinfo again = {.flags = ANDROID_DLEXT_FORCE_LOAD};
    void *copy = linker_open_ext(SYSTEM_LIBRARY, RTLD_NOW | RTLD_LOCAL, &again, system_caller());
    if (!copy) return fail("%s", why());
    void *support = linker_open("libvndksupport.so", RTLD_NOW, system_caller());
    void *dl = linker_open("libdl.so", RTLD_NOW, system_caller());
    real_sphal = support ? (void *(*)(const char *, int))dlsym(support, "android_load_sphal_library") : NULL;
    const int changed = redirect(copy, (const void *)real_sphal, (const void *)open_sphal) +
                        redirect(copy, dl ? dlsym(dl, "android_dlopen_ext") : NULL, (const void *)open_ext);
    if (!changed) return fail("this Android's Vulkan opens no other drivers");
    driver = opened;

    /* The first question to the copy opens the driver. */
    unsigned count = 0;
    int (*extensions)(const char *, unsigned *, void *) = (int (*)(const char *, unsigned *, void *))dlsym(copy, "vkEnumerateInstanceExtensionProperties");
    const int result = extensions ? extensions(NULL, &count, NULL) : -1;
    if (!driver_taken || result != 0) return fail("the driver did not start (%d)", result);
    take_from(copy);
    LOGI("Vulkan goes to %s", path);
    return 1;
}

JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM *vm, void *reserved) {
    (void)vm, (void)reserved;
    use_system();
    return JNI_VERSION_1_6;
}

/* Gives what went wrong, or null. [app] is the folder of the app's own libraries. */
JNIEXPORT jstring JNICALL Java_com_wanderstest3_pojarush_VulkanDrivers_nativeUse(JNIEnv *env, jobject self, jstring path, jstring app) {
    (void)self;
    const char *file = (*env)->GetStringUTFChars(env, path, NULL);
    const char *own = (*env)->GetStringUTFChars(env, app, NULL);
    error[0] = 0;
    const int done = file && own && use(file, own);
    if (file) (*env)->ReleaseStringUTFChars(env, path, file);
    if (own) (*env)->ReleaseStringUTFChars(env, app, own);
    return done ? NULL : (*env)->NewStringUTF(env, error[0] ? error : "?");
}
