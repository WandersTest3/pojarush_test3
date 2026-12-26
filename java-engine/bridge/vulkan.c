/* Whether this phone's Vulkan has what Minecraft 26.2 and newer ask of one. */
#include "bridge.h"
#include "vulkan.h"

#include <dlfcn.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <vulkan/vulkan.h>

#define LOAD(name) PFN_##name name = (PFN_##name)get(instance, #name)

static int has(const VkExtensionProperties *list, uint32_t count, const char *name) {
    for (uint32_t i = 0; i < count; i++)
        if (strcmp(list[i].extensionName, name) == 0) return 1;
    return 0;
}

static void miss(char *out, size_t size, const char *name) {
    size_t used = strlen(out);
    snprintf(out + used, size - used, "%s%s", used ? ", " : "", name);
}

int poja_vulkan_report(const char *library, char *out, size_t size) {
    char missing[1024] = "";
    out[0] = 0;
    void *handle = dlopen(library && *library ? library : "libvulkan.so", RTLD_NOW);
    if (!handle) return 0;
    PFN_vkGetInstanceProcAddr get = (PFN_vkGetInstanceProcAddr)dlsym(handle, "vkGetInstanceProcAddr");
    if (!get) return 0;
    VkInstance instance = VK_NULL_HANDLE;
    LOAD(vkCreateInstance);
    if (!vkCreateInstance) return 0;
    const VkApplicationInfo app = {.sType = VK_STRUCTURE_TYPE_APPLICATION_INFO, .pApplicationName = "Pojarush", .apiVersion = VK_API_VERSION_1_1};
    const VkInstanceCreateInfo info = {.sType = VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO, .pApplicationInfo = &app};
    if (vkCreateInstance(&info, NULL, &instance) != VK_SUCCESS) return 0;
    LOAD(vkDestroyInstance);
    LOAD(vkEnumeratePhysicalDevices);
    LOAD(vkGetPhysicalDeviceProperties);
    LOAD(vkEnumerateDeviceExtensionProperties);
    LOAD(vkGetPhysicalDeviceFeatures2);
    VkPhysicalDevice device = VK_NULL_HANDLE;
    uint32_t count = 1;
    VkResult found = vkEnumeratePhysicalDevices(instance, &count, &device);
    if ((found != VK_SUCCESS && found != VK_INCOMPLETE) || count == 0) {
        vkDestroyInstance(instance, NULL);
        return 0;
    }
    VkPhysicalDeviceProperties properties;
    vkGetPhysicalDeviceProperties(device, &properties);
    uint32_t extensions = 0;
    vkEnumerateDeviceExtensionProperties(device, NULL, &extensions, NULL);
    VkExtensionProperties *list = calloc(extensions + 1, sizeof *list);
    vkEnumerateDeviceExtensionProperties(device, NULL, &extensions, list);
    const uint32_t api = properties.apiVersion;
    if (api < VK_API_VERSION_1_2) miss(missing, sizeof missing, "Vulkan 1.2");
    if (api < VK_API_VERSION_1_3 && !has(list, extensions, "VK_KHR_synchronization2")) miss(missing, sizeof missing, "VK_KHR_synchronization2");
    const int divisor = has(list, extensions, "VK_EXT_vertex_attribute_divisor");
    if (!divisor) miss(missing, sizeof missing, "VK_EXT_vertex_attribute_divisor");
    if (api >= VK_API_VERSION_1_2 && vkGetPhysicalDeviceFeatures2) {
        VkPhysicalDeviceVertexAttributeDivisorFeaturesEXT rate = {.sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_VERTEX_ATTRIBUTE_DIVISOR_FEATURES_EXT};
        VkPhysicalDeviceVulkan12Features v12 = {.sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_VULKAN_1_2_FEATURES, .pNext = divisor ? &rate : NULL};
        VkPhysicalDeviceVulkan11Features v11 = {.sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_VULKAN_1_1_FEATURES, .pNext = &v12};
        VkPhysicalDeviceFeatures2 all = {.sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_FEATURES_2, .pNext = &v11};
        vkGetPhysicalDeviceFeatures2(device, &all);
        if (!all.features.multiDrawIndirect) miss(missing, sizeof missing, "multiDrawIndirect");
        if (!all.features.drawIndirectFirstInstance) miss(missing, sizeof missing, "drawIndirectFirstInstance");
        if (!all.features.samplerAnisotropy) miss(missing, sizeof missing, "samplerAnisotropy");
        if (!v11.shaderDrawParameters) miss(missing, sizeof missing, "shaderDrawParameters");
        if (!v12.timelineSemaphore) miss(missing, sizeof missing, "timelineSemaphore");
        if (!v12.hostQueryReset) miss(missing, sizeof missing, "hostQueryReset");
        if (divisor && !rate.vertexAttributeInstanceRateDivisor) miss(missing, sizeof missing, "vertexAttributeInstanceRateDivisor");
    }
    snprintf(out, size, "%u.%u.%u\n%s\n%s", VK_VERSION_MAJOR(api), VK_VERSION_MINOR(api), VK_VERSION_PATCH(api), properties.deviceName, missing);
    free(list);
    vkDestroyInstance(instance, NULL);
    return 1;
}
