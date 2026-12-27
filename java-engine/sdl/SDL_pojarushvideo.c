/* SDL3 on a phone: one window, the surface Android gave, with the launcher's touch controls,
 * keyboard and mouse. */
#include "SDL_internal.h"

#include "../../events/SDL_events_c.h"
#include "../../events/SDL_keyboard_c.h"
#include "../../events/SDL_mouse_c.h"
#include "../../events/SDL_windowevents_c.h"
#include "../SDL_pixels_c.h"
#include "../SDL_sysvideo.h"
#include "../SDL_vulkan_internal.h"

#include "pojawindow.h"

#include <vulkan/vulkan_android.h>

/* The window the player sees: the game also makes hidden ones, some before it. */
static SDL_Window *screen;
static bool vulkan_shown;
static SDL_Cursor *last_cursor;

/* GLFW's keys, which the launcher speaks, as SDL's. */
static SDL_Scancode scancode_of(int key)
{
    if (key >= 'A' && key <= 'Z') {
        return (SDL_Scancode)(SDL_SCANCODE_A + (key - 'A'));
    }
    if (key >= '1' && key <= '9') {
        return (SDL_Scancode)(SDL_SCANCODE_1 + (key - '1'));
    }
    if (key >= 290 && key <= 301) {
        return (SDL_Scancode)(SDL_SCANCODE_F1 + (key - 290));
    }
    if (key >= 302 && key <= 313) {
        return (SDL_Scancode)(SDL_SCANCODE_F13 + (key - 302));
    }
    if (key >= 321 && key <= 329) {
        return (SDL_Scancode)(SDL_SCANCODE_KP_1 + (key - 321));
    }
    switch (key) {
    case ' ': return SDL_SCANCODE_SPACE;
    case '\'': return SDL_SCANCODE_APOSTROPHE;
    case ',': return SDL_SCANCODE_COMMA;
    case '-': return SDL_SCANCODE_MINUS;
    case '.': return SDL_SCANCODE_PERIOD;
    case '/': return SDL_SCANCODE_SLASH;
    case '0': return SDL_SCANCODE_0;
    case ';': return SDL_SCANCODE_SEMICOLON;
    case '=': return SDL_SCANCODE_EQUALS;
    case '[': return SDL_SCANCODE_LEFTBRACKET;
    case '\\': return SDL_SCANCODE_BACKSLASH;
    case ']': return SDL_SCANCODE_RIGHTBRACKET;
    case '`': return SDL_SCANCODE_GRAVE;
    case 161:
    case 162: return SDL_SCANCODE_NONUSBACKSLASH;
    case 256: return SDL_SCANCODE_ESCAPE;
    case 257: return SDL_SCANCODE_RETURN;
    case 258: return SDL_SCANCODE_TAB;
    case 259: return SDL_SCANCODE_BACKSPACE;
    case 260: return SDL_SCANCODE_INSERT;
    case 261: return SDL_SCANCODE_DELETE;
    case 262: return SDL_SCANCODE_RIGHT;
    case 263: return SDL_SCANCODE_LEFT;
    case 264: return SDL_SCANCODE_DOWN;
    case 265: return SDL_SCANCODE_UP;
    case 266: return SDL_SCANCODE_PAGEUP;
    case 267: return SDL_SCANCODE_PAGEDOWN;
    case 268: return SDL_SCANCODE_HOME;
    case 269: return SDL_SCANCODE_END;
    case 280: return SDL_SCANCODE_CAPSLOCK;
    case 281: return SDL_SCANCODE_SCROLLLOCK;
    case 282: return SDL_SCANCODE_NUMLOCKCLEAR;
    case 283: return SDL_SCANCODE_PRINTSCREEN;
    case 284: return SDL_SCANCODE_PAUSE;
    case 320: return SDL_SCANCODE_KP_0;
    case 330: return SDL_SCANCODE_KP_PERIOD;
    case 331: return SDL_SCANCODE_KP_DIVIDE;
    case 332: return SDL_SCANCODE_KP_MULTIPLY;
    case 333: return SDL_SCANCODE_KP_MINUS;
    case 334: return SDL_SCANCODE_KP_PLUS;
    case 335: return SDL_SCANCODE_KP_ENTER;
    case 336: return SDL_SCANCODE_KP_EQUALS;
    case 340: return SDL_SCANCODE_LSHIFT;
    case 341: return SDL_SCANCODE_LCTRL;
    case 342: return SDL_SCANCODE_LALT;
    case 343: return SDL_SCANCODE_LGUI;
    case 344: return SDL_SCANCODE_RSHIFT;
    case 345: return SDL_SCANCODE_RCTRL;
    case 346: return SDL_SCANCODE_RALT;
    case 347: return SDL_SCANCODE_RGUI;
    case 348: return SDL_SCANCODE_APPLICATION;
    default: return SDL_SCANCODE_UNKNOWN;
    }
}

static Uint8 button_of(int button)
{
    switch (button) {
    case 0: return SDL_BUTTON_LEFT;
    case 1: return SDL_BUTTON_RIGHT;
    case 2: return SDL_BUTTON_MIDDLE;
    default: return (Uint8)(button + 1);
    }
}

static void fit(SDL_Window *window)
{
    int w, h;
    poja_window_size(&w, &h);
    SDL_SendWindowEvent(window, SDL_EVENT_WINDOW_MOVED, 0, 0);
    SDL_SendWindowEvent(window, SDL_EVENT_WINDOW_RESIZED, w, h);
}

static void text_of(char out[5], Uint32 c)
{
    char *end = SDL_UCS4ToUTF8(c, out);
    *end = 0;
}

static void handle(SDL_Window *window, const PojaEvent *event)
{
    switch (event->kind) {
    case POJA_KEY:
        SDL_SendKeyboardKey(0, SDL_DEFAULT_KEYBOARD_ID, event->a, scancode_of(event->a), event->b != 0);
        break;
    case POJA_CHAR:
        if (event->a >= 32 && event->a != 127) {
            char text[5];
            text_of(text, (Uint32)event->a);
            SDL_SendKeyboardText(text);
        }
        break;
    case POJA_BUTTON:
        SDL_SendMouseButton(0, window, SDL_DEFAULT_MOUSE_ID, button_of(event->a), event->b != 0);
        break;
    case POJA_SCROLL:
        SDL_SendMouseWheel(0, window, SDL_DEFAULT_MOUSE_ID, (float)event->x, (float)event->y, SDL_MOUSEWHEEL_NORMAL);
        break;
    case POJA_CURSOR:
        if (!SDL_GetMouse()->relative_mode) {
            SDL_SendMouseMotion(0, window, SDL_DEFAULT_MOUSE_ID, false, (float)event->x, (float)event->y);
        }
        break;
    case POJA_MOTION:
        if (SDL_GetMouse()->relative_mode) {
            SDL_SendMouseMotion(0, window, SDL_DEFAULT_MOUSE_ID, true, (float)event->x, (float)event->y);
        }
        break;
    case POJA_SIZE:
        fit(window);
        break;
    case POJA_FOCUS:
        if (event->a) {
            SDL_SendWindowEvent(window, SDL_EVENT_WINDOW_RESTORED, 0, 0);
            SDL_SetMouseFocus(window);
            SDL_SetKeyboardFocus(window);
        } else {
            SDL_SetKeyboardFocus(NULL);
            SDL_SendWindowEvent(window, SDL_EVENT_WINDOW_MINIMIZED, 0, 0);
        }
        break;
    case POJA_CLOSE:
        SDL_SendWindowEvent(window, SDL_EVENT_WINDOW_CLOSE_REQUESTED, 0, 0);
        break;
    }
}

static void PumpEvents(SDL_VideoDevice *_this)
{
    PojaEvent event;
    while (screen && !(screen->flags & SDL_WINDOW_HIDDEN) && poja_next_event(&event)) {
        handle(screen, &event);
    }
    /* Vulkan's frames don't pass through here, but the game looks for events once for each. */
    if (vulkan_shown) {
        poja_frame_shown();
    }
}

static int WaitEventTimeout(SDL_VideoDevice *_this, Sint64 timeoutNS)
{
    poja_wait_events(timeoutNS < 0 ? -1.0 : (double)timeoutNS / SDL_NS_PER_SECOND);
    PumpEvents(_this);
    return 1;
}

static void SendWakeupEvent(SDL_VideoDevice *_this, SDL_Window *window)
{
    poja_wake();
}

static bool SetRelativeMouseMode(bool enabled)
{
    poja_set_grabbed(enabled);
    return true;
}

static bool WarpMouse(SDL_Window *window, float x, float y)
{
    SDL_SendMouseMotion(0, window, SDL_GLOBAL_MOUSE_ID, false, x, y);
    return true;
}

static SDL_Cursor *CreateSystemCursor(SDL_SystemCursor id)
{
    return (SDL_Cursor *)SDL_calloc(1, sizeof(SDL_Cursor));
}

static SDL_Cursor *CreateCursor(SDL_Surface *surface, int hot_x, int hot_y)
{
    return (SDL_Cursor *)SDL_calloc(1, sizeof(SDL_Cursor));
}

static bool ShowCursor(SDL_Cursor *cursor)
{
    last_cursor = cursor;
    return true;
}

static void FreeCursor(SDL_Cursor *cursor)
{
    SDL_free(cursor);
}

static bool VideoInit(SDL_VideoDevice *_this)
{
    SDL_DisplayMode mode;
    SDL_zero(mode);
    mode.format = SDL_PIXELFORMAT_XRGB8888;
    poja_window_size(&mode.w, &mode.h);
    mode.refresh_rate = (float)poja_refresh_rate();
    if (SDL_AddBasicVideoDisplay(&mode) == 0) {
        return false;
    }
    SDL_Mouse *mouse = SDL_GetMouse();
    mouse->SetRelativeMouseMode = SetRelativeMouseMode;
    mouse->WarpMouse = WarpMouse;
    mouse->CreateSystemCursor = CreateSystemCursor;
    mouse->CreateCursor = CreateCursor;
    mouse->ShowCursor = ShowCursor;
    mouse->FreeCursor = FreeCursor;
    SDL_SetDefaultCursor(CreateSystemCursor(SDL_SYSTEM_CURSOR_DEFAULT));
    SDL_AddKeyboard(SDL_DEFAULT_KEYBOARD_ID, NULL);
    SDL_AddMouse(SDL_DEFAULT_MOUSE_ID, NULL);
    return true;
}

static void VideoQuit(SDL_VideoDevice *_this)
{
}

static bool SetDisplayMode(SDL_VideoDevice *_this, SDL_VideoDisplay *display, SDL_DisplayMode *mode)
{
    return true;
}

static bool CreateSDLWindow(SDL_VideoDevice *_this, SDL_Window *window, SDL_PropertiesID create_props)
{
    int w, h;
    poja_window_size(&w, &h);
    window->x = 0;
    window->y = 0;
    window->w = w;
    window->h = h;
    window->internal = (SDL_WindowData *)window;
    if (!screen) {
        screen = window;
    }
    return true;
}

static void ShowWindow(SDL_VideoDevice *_this, SDL_Window *window)
{
    screen = window;
    fit(window);
    SDL_SetMouseFocus(window);
    SDL_SetKeyboardFocus(window);
}

static void NoWindow(SDL_VideoDevice *_this, SDL_Window *window)
{
}

static bool SetWindowPosition(SDL_VideoDevice *_this, SDL_Window *window)
{
    SDL_SendWindowEvent(window, SDL_EVENT_WINDOW_MOVED, 0, 0);
    return true;
}

static void SetWindowSize(SDL_VideoDevice *_this, SDL_Window *window)
{
    fit(window);
}

static SDL_FullscreenResult SetWindowFullscreen(SDL_VideoDevice *_this, SDL_Window *window, SDL_VideoDisplay *display, SDL_FullscreenOp fullscreen)
{
    fit(window);
    return SDL_FULLSCREEN_SUCCEEDED;
}

static bool SetWindowIcon(SDL_VideoDevice *_this, SDL_Window *window, SDL_Surface *icon)
{
    return true;
}

static bool SetWindowMouseGrab(SDL_VideoDevice *_this, SDL_Window *window, bool grabbed)
{
    return true;
}

static void DestroyWindow(SDL_VideoDevice *_this, SDL_Window *window)
{
    if (screen == window) {
        screen = NULL;
    }
    window->internal = NULL;
}

static bool GL_LoadLibrary(SDL_VideoDevice *_this, const char *path)
{
    return true;
}

static void GL_UnloadLibrary(SDL_VideoDevice *_this)
{
}

static SDL_FunctionPointer GL_GetProcAddress(SDL_VideoDevice *_this, const char *proc)
{
    return (SDL_FunctionPointer)poja_gl_address(proc);
}

static SDL_GLContext GL_CreateContext(SDL_VideoDevice *_this, SDL_Window *window)
{
    PojaContext *share = NULL;
    if (_this->gl_config.share_with_current_context) {
        share = (PojaContext *)SDL_GL_GetCurrentContext();
    }
    const bool core = _this->gl_config.profile_mask == SDL_GL_CONTEXT_PROFILE_CORE;
    PojaContext *made = poja_gl_create(share, window == screen, _this->gl_config.major_version, _this->gl_config.minor_version, core);
    if (!made || !poja_gl_make_current(made)) {
        SDL_SetError("Pojarush: %s", poja_gl_error());
        return NULL;
    }
    return (SDL_GLContext)made;
}

static bool GL_MakeCurrent(SDL_VideoDevice *_this, SDL_Window *window, SDL_GLContext context)
{
    if (!poja_gl_make_current((PojaContext *)context)) {
        return SDL_SetError("Pojarush: %s", poja_gl_error());
    }
    return true;
}

static bool GL_SetSwapInterval(SDL_VideoDevice *_this, int interval)
{
    _this->gl_config.accelerated = 1;
    poja_gl_interval(interval < 0 ? 1 : interval);
    return true;
}

static bool GL_GetSwapInterval(SDL_VideoDevice *_this, int *interval)
{
    *interval = 1;
    return true;
}

static bool GL_SwapWindow(SDL_VideoDevice *_this, SDL_Window *window)
{
    poja_gl_swap((PojaContext *)SDL_GL_GetCurrentContext());
    return true;
}

static bool GL_DestroyContext(SDL_VideoDevice *_this, SDL_GLContext context)
{
    poja_gl_destroy((PojaContext *)context);
    return true;
}

static bool Vulkan_LoadLibrary(SDL_VideoDevice *_this, const char *path)
{
    if (_this->vulkan_config.loader_handle) {
        return SDL_SetError("Vulkan already loaded");
    }
    if (!path) {
        path = SDL_getenv("POJARUSH_VULKAN");
    }
    if (!path || !*path) {
        path = "libvulkan.so";
    }
    _this->vulkan_config.loader_handle = SDL_LoadObject(path);
    if (!_this->vulkan_config.loader_handle) {
        return false;
    }
    SDL_strlcpy(_this->vulkan_config.loader_path, path, SDL_arraysize(_this->vulkan_config.loader_path));
    PFN_vkGetInstanceProcAddr get = (PFN_vkGetInstanceProcAddr)SDL_LoadFunction(_this->vulkan_config.loader_handle, "vkGetInstanceProcAddr");
    if (get) {
        _this->vulkan_config.vkGetInstanceProcAddr = (void *)get;
        _this->vulkan_config.vkEnumerateInstanceExtensionProperties = (void *)get(VK_NULL_HANDLE, "vkEnumerateInstanceExtensionProperties");
    }
    if (!get || !_this->vulkan_config.vkEnumerateInstanceExtensionProperties) {
        SDL_UnloadObject(_this->vulkan_config.loader_handle);
        _this->vulkan_config.loader_handle = NULL;
        return SDL_SetError("%s is no Vulkan loader", path);
    }
    return true;
}

static void Vulkan_UnloadLibrary(SDL_VideoDevice *_this)
{
    if (_this->vulkan_config.loader_handle) {
        SDL_UnloadObject(_this->vulkan_config.loader_handle);
        _this->vulkan_config.loader_handle = NULL;
    }
}

static char const *const *Vulkan_GetInstanceExtensions(SDL_VideoDevice *_this, Uint32 *count)
{
    static const char *const extensions[] = { VK_KHR_SURFACE_EXTENSION_NAME, VK_KHR_ANDROID_SURFACE_EXTENSION_NAME };
    if (count) {
        *count = SDL_arraysize(extensions);
    }
    return extensions;
}

static bool Vulkan_CreateSurface(SDL_VideoDevice *_this, SDL_Window *window, VkInstance instance, const struct VkAllocationCallbacks *allocator, VkSurfaceKHR *surface)
{
    PFN_vkGetInstanceProcAddr get = (PFN_vkGetInstanceProcAddr)_this->vulkan_config.vkGetInstanceProcAddr;
    PFN_vkCreateAndroidSurfaceKHR create = get ? (PFN_vkCreateAndroidSurfaceKHR)get(instance, "vkCreateAndroidSurfaceKHR") : NULL;
    if (!create) {
        return SDL_SetError("Vulkan has no Android surfaces");
    }
    ANativeWindow *native = poja_window(5000, NULL);
    if (!native) {
        return SDL_SetError("there is no window to draw in");
    }
    VkAndroidSurfaceCreateInfoKHR info;
    SDL_zero(info);
    info.sType = VK_STRUCTURE_TYPE_ANDROID_SURFACE_CREATE_INFO_KHR;
    info.window = native;
    const VkResult result = create(instance, &info, allocator, surface);
    ANativeWindow_release(native);
    if (result != VK_SUCCESS) {
        return SDL_SetError("vkCreateAndroidSurfaceKHR failed: %d", (int)result);
    }
    vulkan_shown = true;
    return true;
}

static void Vulkan_DestroySurface(SDL_VideoDevice *_this, VkInstance instance, VkSurfaceKHR surface, const struct VkAllocationCallbacks *allocator)
{
    PFN_vkGetInstanceProcAddr get = (PFN_vkGetInstanceProcAddr)_this->vulkan_config.vkGetInstanceProcAddr;
    PFN_vkDestroySurfaceKHR destroy = get ? (PFN_vkDestroySurfaceKHR)get(instance, "vkDestroySurfaceKHR") : NULL;
    if (destroy) {
        destroy(instance, surface, allocator);
    }
}

static bool Vulkan_GetPresentationSupport(SDL_VideoDevice *_this, VkInstance instance, VkPhysicalDevice device, Uint32 family)
{
    return true;
}

static bool StartTextInput(SDL_VideoDevice *_this, SDL_Window *window, SDL_PropertiesID props)
{
    poja_set_typing(1);
    return true;
}

static bool StopTextInput(SDL_VideoDevice *_this, SDL_Window *window)
{
    poja_set_typing(0);
    return true;
}

static bool SetClipboardText(SDL_VideoDevice *_this, const char *text)
{
    poja_set_clipboard(text);
    return true;
}

static char *GetClipboardText(SDL_VideoDevice *_this)
{
    return SDL_strdup(poja_clipboard());
}

static bool HasClipboardText(SDL_VideoDevice *_this)
{
    return *poja_clipboard() != 0;
}

static void DeleteDevice(SDL_VideoDevice *device)
{
    SDL_free(device);
}

static SDL_VideoDevice *CreateDevice(void)
{
    SDL_VideoDevice *device = (SDL_VideoDevice *)SDL_calloc(1, sizeof(SDL_VideoDevice));
    if (!device) {
        return NULL;
    }
    device->device_caps = VIDEO_DEVICE_CAPS_FULLSCREEN_ONLY;
    device->VideoInit = VideoInit;
    device->VideoQuit = VideoQuit;
    device->SetDisplayMode = SetDisplayMode;
    device->CreateSDLWindow = CreateSDLWindow;
    device->ShowWindow = ShowWindow;
    device->HideWindow = NoWindow;
    device->RaiseWindow = NoWindow;
    device->MaximizeWindow = NoWindow;
    device->MinimizeWindow = NoWindow;
    device->RestoreWindow = NoWindow;
    device->SetWindowTitle = NoWindow;
    device->SetWindowIcon = SetWindowIcon;
    device->SetWindowPosition = SetWindowPosition;
    device->SetWindowSize = SetWindowSize;
    device->SetWindowMinimumSize = NoWindow;
    device->SetWindowMaximumSize = NoWindow;
    device->SetWindowFullscreen = SetWindowFullscreen;
    device->SetWindowMouseGrab = SetWindowMouseGrab;
    device->DestroyWindow = DestroyWindow;
    device->PumpEvents = PumpEvents;
    device->WaitEventTimeout = WaitEventTimeout;
    device->SendWakeupEvent = SendWakeupEvent;
    device->GL_LoadLibrary = GL_LoadLibrary;
    device->GL_UnloadLibrary = GL_UnloadLibrary;
    device->GL_GetProcAddress = GL_GetProcAddress;
    device->GL_CreateContext = GL_CreateContext;
    device->GL_MakeCurrent = GL_MakeCurrent;
    device->GL_SetSwapInterval = GL_SetSwapInterval;
    device->GL_GetSwapInterval = GL_GetSwapInterval;
    device->GL_SwapWindow = GL_SwapWindow;
    device->GL_DestroyContext = GL_DestroyContext;
    device->Vulkan_LoadLibrary = Vulkan_LoadLibrary;
    device->Vulkan_UnloadLibrary = Vulkan_UnloadLibrary;
    device->Vulkan_GetInstanceExtensions = Vulkan_GetInstanceExtensions;
    device->Vulkan_CreateSurface = Vulkan_CreateSurface;
    device->Vulkan_DestroySurface = Vulkan_DestroySurface;
    device->Vulkan_GetPresentationSupport = Vulkan_GetPresentationSupport;
    device->StartTextInput = StartTextInput;
    device->StopTextInput = StopTextInput;
    device->SetClipboardText = SetClipboardText;
    device->GetClipboardText = GetClipboardText;
    device->HasClipboardText = HasClipboardText;
    device->free = DeleteDevice;
    return device;
}

VideoBootStrap PRIVATE_bootstrap = {
    "pojarush", "Pojarush's window", CreateDevice, NULL, false
};

/* Links open in the phone's browser. */
bool SDL_SYS_OpenURL(const char *url)
{
    poja_open_url(url);
    return true;
}

/* The desktop services SDL's Linux part asks for. */
bool SDL_SetLinuxThreadPriorityAndPolicy(Sint64 threadID, int sdlPriority, int schedPolicy)
{
    return true;
}

void SDL_Gtk_Quit(void)
{
}
