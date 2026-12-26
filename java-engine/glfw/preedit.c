/* What Minecraft 26.1 and 26.2 ask of GLFW beyond 3.4: the text an input method is still composing.
 * Android's keyboard shows that itself and gives the game finished text, so these keep what they are told
 * and call nobody back. */
#include "internal.h"

typedef void (*Callback)(void);

static Callback preedit, status, candidate;
static int rectangle[4];

static Callback swap(Callback *kept, Callback next) {
    Callback before = *kept;
    *kept = next;
    return before;
}

GLFWAPI Callback glfwSetPreeditCallback(GLFWwindow *window, Callback callback) {
    (void) window;
    return swap(&preedit, callback);
}

GLFWAPI Callback glfwSetIMEStatusCallback(GLFWwindow *window, Callback callback) {
    (void) window;
    return swap(&status, callback);
}

GLFWAPI Callback glfwSetPreeditCandidateCallback(GLFWwindow *window, Callback callback) {
    (void) window;
    return swap(&candidate, callback);
}

GLFWAPI void glfwSetPreeditCursorRectangle(GLFWwindow *window, int x, int y, int width, int height) {
    (void) window;
    rectangle[0] = x, rectangle[1] = y, rectangle[2] = width, rectangle[3] = height;
}

GLFWAPI void glfwGetPreeditCursorRectangle(GLFWwindow *window, int *x, int *y, int *width, int *height) {
    (void) window;
    if (x) *x = rectangle[0];
    if (y) *y = rectangle[1];
    if (width) *width = rectangle[2];
    if (height) *height = rectangle[3];
}

GLFWAPI void glfwResetPreeditText(GLFWwindow *window) {
    (void) window;
}

GLFWAPI unsigned int *glfwGetPreeditCandidate(GLFWwindow *window, int index, int *count) {
    (void) window, (void) index;
    if (count) *count = 0;
    return NULL;
}
