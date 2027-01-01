/* Vulkan for Minecraft 26.2 and newer, which asks this library for its functions (org.lwjgl.vulkan.libname in
 * JavaLaunch.kt).
 *
 * A phone held sideways tells Vulkan that its screen is turned, and the game answers that its pictures are turned already,
 * which they aren't: Minecraft lay on its side. Here a screen is never turned, so Android turns the pictures itself. It then
 * says with each one that there is a better way, which the game would take for a window that changed. */
#include "bridge.h"
#include "pojawindow.h"

#include <dlfcn.h>
#include <string.h>
#include <vulkan/vulkan.h>

#define HOOKED(X) \
    X(vkGetInstanceProcAddr) X(vkGetDeviceProcAddr) X(vkGetPhysicalDeviceSurfaceCapabilitiesKHR) X(vkGetPhysicalDeviceSurfaceCapabilities2KHR) \
    X(vkCreateSwapchainKHR) X(vkAcquireNextImageKHR) X(vkAcquireNextImage2KHR) X(vkQueuePresentKHR)

#define REAL(name) static PFN_##name real_##name;
HOOKED(REAL)

static VkResult settled(VkResult result) {
    return result == VK_SUBOPTIMAL_KHR ? VK_SUCCESS : result;
}

static VKAPI_ATTR VkResult VKAPI_CALL poja_vkGetPhysicalDeviceSurfaceCapabilitiesKHR(VkPhysicalDevice device, VkSurfaceKHR surface, VkSurfaceCapabilitiesKHR *out) {
    const VkResult result = real_vkGetPhysicalDeviceSurfaceCapabilitiesKHR(device, surface, out);
    if (result == VK_SUCCESS) out->currentTransform = VK_SURFACE_TRANSFORM_IDENTITY_BIT_KHR;
    return result;
}

static VKAPI_ATTR VkResult VKAPI_CALL poja_vkGetPhysicalDeviceSurfaceCapabilities2KHR(VkPhysicalDevice device, const VkPhysicalDeviceSurfaceInfo2KHR *info, VkSurfaceCapabilities2KHR *out) {
    const VkResult result = real_vkGetPhysicalDeviceSurfaceCapabilities2KHR(device, info, out);
    if (result == VK_SUCCESS) out->surfaceCapabilities.currentTransform = VK_SURFACE_TRANSFORM_IDENTITY_BIT_KHR;
    return result;
}

static VKAPI_ATTR VkResult VKAPI_CALL poja_vkCreateSwapchainKHR(VkDevice device, const VkSwapchainCreateInfoKHR *info, const VkAllocationCallbacks *allocator, VkSwapchainKHR *out) {
    VkSwapchainCreateInfoKHR straight = *info;
    straight.preTransform = VK_SURFACE_TRANSFORM_IDENTITY_BIT_KHR;
    return real_vkCreateSwapchainKHR(device, &straight, allocator, out);
}

static VKAPI_ATTR VkResult VKAPI_CALL poja_vkAcquireNextImageKHR(VkDevice device, VkSwapchainKHR swapchain, uint64_t timeout, VkSemaphore semaphore, VkFence fence, uint32_t *index) {
    return settled(real_vkAcquireNextImageKHR(device, swapchain, timeout, semaphore, fence, index));
}

static VKAPI_ATTR VkResult VKAPI_CALL poja_vkAcquireNextImage2KHR(VkDevice device, const VkAcquireNextImageInfoKHR *info, uint32_t *index) {
    return settled(real_vkAcquireNextImage2KHR(device, info, index));
}

static VKAPI_ATTR VkResult VKAPI_CALL poja_vkQueuePresentKHR(VkQueue queue, const VkPresentInfoKHR *info) {
    const VkResult result = real_vkQueuePresentKHR(queue, info);
    if (info->pResults) for (uint32_t i = 0; i < info->swapchainCount; i++) info->pResults[i] = settled(info->pResults[i]);
    return settled(result);
}

static VKAPI_ATTR PFN_vkVoidFunction VKAPI_CALL poja_vkGetInstanceProcAddr(VkInstance instance, const char *name);
static VKAPI_ATTR PFN_vkVoidFunction VKAPI_CALL poja_vkGetDeviceProcAddr(VkDevice device, const char *name);

/* The game has one instance and one device, so the last function found is the one to call. */
static PFN_vkVoidFunction hooked(const char *name, PFN_vkVoidFunction found) {
    if (!found) return NULL;
#define MATCH(hook) if (strcmp(name, #hook) == 0) { real_##hook = (PFN_##hook)found; return (PFN_vkVoidFunction)poja_##hook; }
    HOOKED(MATCH)
    return found;
}

static VKAPI_ATTR PFN_vkVoidFunction VKAPI_CALL poja_vkGetDeviceProcAddr(VkDevice device, const char *name) {
    return hooked(name, real_vkGetDeviceProcAddr(device, name));
}

static VKAPI_ATTR PFN_vkVoidFunction VKAPI_CALL poja_vkGetInstanceProcAddr(VkInstance instance, const char *name) {
    static PFN_vkGetInstanceProcAddr system;
    if (!system) {
        void *library = dlopen("libvulkan.so", RTLD_NOW);
        if (library) system = (PFN_vkGetInstanceProcAddr)dlsym(library, "vkGetInstanceProcAddr");
        if (!system) return NULL;
    }
    return hooked(name, system(instance, name));
}

POJA_API VKAPI_ATTR PFN_vkVoidFunction VKAPI_CALL vkGetInstanceProcAddr(VkInstance instance, const char *name) {
    return poja_vkGetInstanceProcAddr(instance, name);
}
