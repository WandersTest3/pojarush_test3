/* GLFW on a phone: one window, the surface Android gave, with the launcher's touch controls,
 * keyboard and mouse. What a phone's window has no use for stays GLFW's Null platform. */
#include "internal.h"

#include "pojawindow.h"

#include <stdlib.h>
#include <string.h>

static struct {
    double x, y;
    char* clipboard;
    GLFWbool vulkan;
} phone;

static PojaContext* context_of(_GLFWwindow* window)
{
    return (PojaContext*) window->context.egl.handle;
}

static void make_current(_GLFWwindow* window)
{
    if (!poja_gl_make_current(window ? context_of(window) : NULL))
    {
        _glfwInputError(GLFW_PLATFORM_ERROR, "Pojarush: %s", poja_gl_error());
        return;
    }
    _glfwPlatformSetTls(&_glfw.contextSlot, window);
}

static void swap_buffers(_GLFWwindow* window)
{
    poja_gl_swap(context_of(window));
}

static void swap_interval(int interval)
{
    poja_gl_interval(interval);
}

static GLFWglproc proc_address(const char* name)
{
    return (GLFWglproc) poja_gl_address(name);
}

static int extension_supported(const char* extension)
{
    return GLFW_FALSE;
}

static void destroy_context(_GLFWwindow* window)
{
    poja_gl_destroy(context_of(window));
    window->context.egl.handle = NULL;
}

static GLFWbool create_context(_GLFWwindow* window,
                               const _GLFWctxconfig* config,
                               GLFWbool visible)
{
    PojaContext* share = config->share ? context_of(config->share) : NULL;
    PojaContext* made = poja_gl_create(share, visible, config->major, config->minor,
                                       config->profile == GLFW_OPENGL_CORE_PROFILE);
    if (!made)
    {
        _glfwInputError(GLFW_API_UNAVAILABLE, "Pojarush: %s", poja_gl_error());
        return GLFW_FALSE;
    }
    window->context.egl.handle = made;
    window->context.makeCurrent = make_current;
    window->context.swapBuffers = swap_buffers;
    window->context.swapInterval = swap_interval;
    window->context.extensionSupported = extension_supported;
    window->context.getProcAddress = proc_address;
    window->context.destroy = destroy_context;
    window->context.client = config->client;
    window->context.source = GLFW_EGL_CONTEXT_API;
    window->context.major = config->major;
    window->context.minor = config->minor;
    window->context.profile = config->profile;
    window->context.forward = config->forward;
    window->context.debug = config->debug;
    window->context.GetIntegerv = (PFNGLGETINTEGERVPROC) poja_gl_address("glGetIntegerv");
    window->context.GetString = (PFNGLGETSTRINGPROC) poja_gl_address("glGetString");
    window->context.GetStringi = (PFNGLGETSTRINGIPROC) poja_gl_address("glGetStringi");
    return GLFW_TRUE;
}

static GLFWvidmode video_mode(void)
{
    GLFWvidmode mode = { .redBits = 8, .greenBits = 8, .blueBits = 8 };
    poja_window_size(&mode.width, &mode.height);
    mode.refreshRate = (int) (poja_refresh_rate() + 0.5);
    return mode;
}

static GLFWbool init(void)
{
    if (!_glfwInitNull())
        return GLFW_FALSE;
    if (_glfw.monitorCount > 0)
    {
        _GLFWmonitor* monitor = _glfw.monitors[0];
        strcpy(monitor->name, "Pojarush");
    }
    return GLFW_TRUE;
}

static void terminate(void)
{
    free(phone.clipboard);
    phone.clipboard = NULL;
    _glfwTerminateNull();
}

static GLFWbool get_video_mode(_GLFWmonitor* monitor, GLFWvidmode* mode)
{
    *mode = video_mode();
    return GLFW_TRUE;
}

static GLFWvidmode* get_video_modes(_GLFWmonitor* monitor, int* count)
{
    GLFWvidmode* mode = _glfw_calloc(1, sizeof(GLFWvidmode));
    *mode = video_mode();
    *count = 1;
    return mode;
}

static void get_workarea(_GLFWmonitor* monitor, int* x, int* y, int* width, int* height)
{
    const GLFWvidmode mode = video_mode();
    if (x)
        *x = 0;
    if (y)
        *y = 0;
    if (width)
        *width = mode.width;
    if (height)
        *height = mode.height;
}

static GLFWbool create_window(_GLFWwindow* window,
                              const _GLFWwndconfig* wndconfig,
                              const _GLFWctxconfig* ctxconfig,
                              const _GLFWfbconfig* fbconfig)
{
    // A game's first window is on screen even when it is made hidden to be shown later.
    const GLFWbool first = _glfw.null.focusedWindow == NULL;

    window->null.visible = wndconfig->visible;
    window->null.decorated = wndconfig->decorated;
    window->null.opacity = 1.f;
    if (ctxconfig->client != GLFW_NO_API && !create_context(window, ctxconfig, first))
        return GLFW_FALSE;
    if (first)
        _glfw.null.focusedWindow = window;
    return GLFW_TRUE;
}

static void destroy_window(_GLFWwindow* window)
{
    if (_glfw.null.focusedWindow == window)
        _glfw.null.focusedWindow = NULL;
    if (window->context.destroy)
        window->context.destroy(window);
}

static void get_window_size(_GLFWwindow* window, int* width, int* height)
{
    poja_window_size(width, height);
}

static void set_window_size(_GLFWwindow* window, int width, int height)
{
}

static void get_window_pos(_GLFWwindow* window, int* x, int* y)
{
    if (x)
        *x = 0;
    if (y)
        *y = 0;
}

static void set_window_pos(_GLFWwindow* window, int x, int y)
{
}

static void set_window_monitor(_GLFWwindow* window, _GLFWmonitor* monitor,
                               int x, int y, int width, int height, int refreshRate)
{
    _glfwInputWindowMonitor(window, monitor);
}

static GLFWbool window_focused(_GLFWwindow* window)
{
    return _glfw.null.focusedWindow == window;
}

static void nothing(_GLFWwindow* window)
{
}

static void show_window(_GLFWwindow* window)
{
    window->null.visible = GLFW_TRUE;
}

static void focus_window(_GLFWwindow* window)
{
    if (_glfw.null.focusedWindow != window && window->null.visible)
        _glfw.null.focusedWindow = window;
}

static GLFWbool maximized(_GLFWwindow* window)
{
    return GLFW_FALSE;
}

static void get_cursor_pos(_GLFWwindow* window, double* x, double* y)
{
    if (x)
        *x = phone.x;
    if (y)
        *y = phone.y;
}

static void set_cursor_pos(_GLFWwindow* window, double x, double y)
{
    phone.x = x;
    phone.y = y;
}

static void set_cursor_mode(_GLFWwindow* window, int mode)
{
    if (_glfw.null.focusedWindow == window)
        poja_set_grabbed(mode == GLFW_CURSOR_DISABLED);
}

static GLFWbool raw_motion(void)
{
    return GLFW_TRUE;
}

static void set_clipboard(const char* text)
{
    poja_set_clipboard(text);
}

static const char* get_clipboard(void)
{
    char* text = strdup(poja_clipboard());
    free(phone.clipboard);
    phone.clipboard = text;
    return text;
}

static void input(_GLFWwindow* window, const PojaEvent* event)
{
    switch (event->kind)
    {
        case POJA_KEY:
        {
            const int known = event->a >= 0 && event->a <= GLFW_KEY_LAST;
            const int scancode = known ? _glfw.null.scancodes[event->a] : 0;
            _glfwInputKey(window, event->a, scancode, event->b ? GLFW_PRESS : GLFW_RELEASE, event->c);
            break;
        }
        case POJA_CHAR:
            _glfwInputChar(window, (uint32_t) event->a, 0, GLFW_TRUE);
            break;
        case POJA_BUTTON:
            _glfwInputMouseClick(window, event->a, event->b ? GLFW_PRESS : GLFW_RELEASE, event->c);
            break;
        case POJA_SCROLL:
            _glfwInputScroll(window, event->x, event->y);
            break;
        case POJA_CURSOR:
            if (window->cursorMode == GLFW_CURSOR_DISABLED)
                break;
            phone.x = event->x;
            phone.y = event->y;
            _glfwInputCursorPos(window, event->x, event->y);
            break;
        case POJA_MOTION:
            if (window->cursorMode == GLFW_CURSOR_DISABLED)
            {
                _glfwInputCursorPos(window,
                                    window->virtualCursorPosX + event->x,
                                    window->virtualCursorPosY + event->y);
            }
            break;
        case POJA_SIZE:
            _glfwInputFramebufferSize(window, event->a, event->b);
            _glfwInputWindowSize(window, event->a, event->b);
            _glfwInputWindowDamage(window);
            break;
        case POJA_FOCUS:
            _glfwInputWindowIconify(window, !event->a);
            _glfwInputWindowFocus(window, event->a != 0);
            break;
        case POJA_CLOSE:
            _glfwInputWindowCloseRequest(window);
            break;
    }
}

static void poll_events(void)
{
    PojaEvent event;
    while (_glfw.null.focusedWindow && poja_next_event(&event))
        input(_glfw.null.focusedWindow, &event);
    // Vulkan's frames don't pass through here, but the game looks for events once for each.
    if (phone.vulkan)
        poja_frame_shown();
}

static void wait_events(void)
{
    poja_wait_events(-1.0);
    poll_events();
}

static void wait_events_timeout(double timeout)
{
    poja_wait_events(timeout);
    poll_events();
}

static void post_empty_event(void)
{
    poja_wake();
}

static void instance_extensions(char** extensions)
{
    extensions[0] = "VK_KHR_surface";
    extensions[1] = "VK_KHR_android_surface";
}

static GLFWbool presents(VkInstance instance, VkPhysicalDevice device, uint32_t family)
{
    return GLFW_TRUE;
}

typedef struct
{
    int sType;
    const void* pNext;
    uint32_t flags;
    ANativeWindow* window;
} AndroidSurface;

static VkResult create_surface(VkInstance instance, _GLFWwindow* window,
                               const VkAllocationCallbacks* allocator, VkSurfaceKHR* surface)
{
    typedef VkResult (APIENTRY* Create)(VkInstance, const AndroidSurface*, const VkAllocationCallbacks*, VkSurfaceKHR*);
    Create create = (Create) vkGetInstanceProcAddr(instance, "vkCreateAndroidSurfaceKHR");
    if (!create)
    {
        _glfwInputError(GLFW_API_UNAVAILABLE, "Pojarush: Vulkan has no Android surfaces");
        return VK_ERROR_EXTENSION_NOT_PRESENT;
    }
    ANativeWindow* native = poja_window(5000, NULL);
    if (!native)
    {
        _glfwInputError(GLFW_PLATFORM_ERROR, "Pojarush: there is no window to draw in");
        return VK_ERROR_INITIALIZATION_FAILED;
    }
    const AndroidSurface info = { .sType = 1000008000, .window = native };
    const VkResult result = create(instance, &info, allocator, surface);
    ANativeWindow_release(native);
    if (result)
        _glfwInputError(GLFW_PLATFORM_ERROR, "Pojarush: the Vulkan surface was not made: %s", _glfwGetVulkanResultString(result));
    else
        phone.vulkan = GLFW_TRUE;
    return result;
}

GLFWbool _glfwConnectPojarush(int platformID, _GLFWplatform* platform)
{
    if (!_glfwConnectNull(GLFW_PLATFORM_NULL, platform))
        return GLFW_FALSE;
    // What a program that asks expects of Linux.
    platform->platformID = GLFW_PLATFORM_X11;
    platform->init = init;
    platform->terminate = terminate;
    platform->getVideoMode = get_video_mode;
    platform->getVideoModes = get_video_modes;
    platform->getMonitorWorkarea = get_workarea;
    platform->createWindow = create_window;
    platform->destroyWindow = destroy_window;
    platform->getWindowSize = get_window_size;
    platform->getFramebufferSize = get_window_size;
    platform->setWindowSize = set_window_size;
    platform->getWindowPos = get_window_pos;
    platform->setWindowPos = set_window_pos;
    platform->setWindowMonitor = set_window_monitor;
    platform->windowFocused = window_focused;
    platform->windowMaximized = maximized;
    platform->iconifyWindow = nothing;
    platform->restoreWindow = nothing;
    platform->maximizeWindow = nothing;
    platform->hideWindow = nothing;
    platform->showWindow = show_window;
    platform->focusWindow = focus_window;
    platform->getCursorPos = get_cursor_pos;
    platform->setCursorPos = set_cursor_pos;
    platform->setCursorMode = set_cursor_mode;
    platform->rawMouseMotionSupported = raw_motion;
    platform->setClipboardString = set_clipboard;
    platform->getClipboardString = get_clipboard;
    platform->pollEvents = poll_events;
    platform->waitEvents = wait_events;
    platform->waitEventsTimeout = wait_events_timeout;
    platform->postEmptyEvent = post_empty_event;
    platform->getRequiredInstanceExtensions = instance_extensions;
    platform->getPhysicalDevicePresentationSupport = presents;
    platform->createWindowSurface = create_surface;
    return GLFW_TRUE;
}
