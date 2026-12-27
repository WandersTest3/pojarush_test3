/* A Vulkan driver for Android that is another one with its name changed: the emulator's own, for the test of the
 * launcher's drivers (emulator_java.py, "+driver"). What is drawn went through the file the launcher was given
 * when the game says this one's name. */
#include <dlfcn.h>
#include <stdint.h>
#include <stdio.h>
#include <string.h>
#include <vulkan/vulkan.h>

/* As in Android's hardware/hardware.h and hardware/hwvulkan.h, which the NDK doesn't have. */
struct module;
struct device;
struct methods {
    int (*open)(const struct module *, const char *, struct device **);
};
struct module {
    uint32_t tag;
    uint16_t version, hal;
    const char *id, *name, *author;
    struct methods *methods;
    void *library;
    uintptr_t reserved[32 - 7];
};
struct device {
    uint32_t tag, version;
    struct module *module;
    uintptr_t reserved[12];
    int (*close)(struct device *);
    PFN_vkEnumerateInstanceExtensionProperties extensions;
    PFN_vkCreateInstance create;
    PFN_vkGetInstanceProcAddr get;
};

static struct device mine;
static PFN_vkGetInstanceProcAddr real;
static PFN_vkGetPhysicalDeviceProperties properties;
static PFN_vkGetPhysicalDeviceProperties2 properties2;

static void rename_it(char *name) {
    char old[VK_MAX_PHYSICAL_DEVICE_NAME_SIZE];
    snprintf(old, sizeof old, "%s", name);
    snprintf(name, VK_MAX_PHYSICAL_DEVICE_NAME_SIZE, "Imported %.200s", old);
}

static VKAPI_ATTR void VKAPI_CALL my_properties(VkPhysicalDevice device, VkPhysicalDeviceProperties *out) {
    properties(device, out);
    rename_it(out->deviceName);
}

static VKAPI_ATTR void VKAPI_CALL my_properties2(VkPhysicalDevice device, VkPhysicalDeviceProperties2 *out) {
    properties2(device, out);
    rename_it(out->properties.deviceName);
}

static VKAPI_ATTR PFN_vkVoidFunction VKAPI_CALL my_get(VkInstance instance, const char *name) {
    PFN_vkVoidFunction found = real(instance, name);
    if (!found) return found;
    if (strcmp(name, "vkGetPhysicalDeviceProperties") == 0) {
        properties = (PFN_vkGetPhysicalDeviceProperties)found;
        return (PFN_vkVoidFunction)my_properties;
    }
    if (strcmp(name, "vkGetPhysicalDeviceProperties2") == 0 || strcmp(name, "vkGetPhysicalDeviceProperties2KHR") == 0) {
        properties2 = (PFN_vkGetPhysicalDeviceProperties2)found;
        return (PFN_vkVoidFunction)my_properties2;
    }
    return found;
}

static int my_open(const struct module *module, const char *id, struct device **out) {
    void *support = dlopen("libvndksupport.so", RTLD_NOW);
    void *(*load)(const char *, int) = support ? (void *(*)(const char *, int))dlsym(support, "android_load_sphal_library") : NULL;
    void *library = load ? load("/vendor/lib64/hw/vulkan.ranchu.so", RTLD_NOW | RTLD_LOCAL) : NULL;
    struct module *other = library ? (struct module *)dlsym(library, "HMI") : NULL;
    struct device *device = NULL;
    if (!other || other->methods->open(other, id, &device) != 0) return -1;
    mine = *device;
    mine.module = (struct module *)module;
    real = device->get;
    mine.get = my_get;
    *out = &mine;
    return 0;
}

static struct methods methods = {my_open};
__attribute__((visibility("default"))) struct module HMI = {
    .tag = 0x48574d54, .version = 1, .hal = 0x100, .id = "vulkan", .name = "Test", .author = "Pojarush", .methods = &methods,
};
