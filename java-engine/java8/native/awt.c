/* libawt_xawt.so for a Java 8 without X11: the functions the classes of java.awt ask for when there is a
 * window toolkit. Theirs remember the fields X11's code reads; Caciocavallo, the toolkit used here, is all
 * Java. The rest of AWT is in libawt.so and libawt_headless.so, which this library brings with it. */
#include <jni.h>

#define NOTHING(name) \
    JNIEXPORT void JNICALL name(JNIEnv *env, jclass type) { (void)env; (void)type; }

NOTHING(Java_java_awt_AWTEvent_initIDs)
NOTHING(Java_java_awt_Button_initIDs)
NOTHING(Java_java_awt_Checkbox_initIDs)
NOTHING(Java_java_awt_Component_initIDs)
NOTHING(Java_java_awt_Container_initIDs)
NOTHING(Java_java_awt_Cursor_initIDs)
NOTHING(Java_java_awt_Dialog_initIDs)
NOTHING(Java_java_awt_Event_initIDs)
NOTHING(Java_java_awt_FileDialog_initIDs)
NOTHING(Java_java_awt_Frame_initIDs)
NOTHING(Java_java_awt_Insets_initIDs)
NOTHING(Java_java_awt_KeyboardFocusManager_initIDs)
NOTHING(Java_java_awt_MenuComponent_initIDs)
NOTHING(Java_java_awt_MenuItem_initIDs)
NOTHING(Java_java_awt_Menu_initIDs)
NOTHING(Java_java_awt_ScrollPane_initIDs)
NOTHING(Java_java_awt_Scrollbar_initIDs)
NOTHING(Java_java_awt_TextArea_initIDs)
NOTHING(Java_java_awt_TextField_initIDs)
NOTHING(Java_java_awt_TrayIcon_initIDs)
NOTHING(Java_java_awt_Window_initIDs)
NOTHING(Java_java_awt_event_InputEvent_initIDs)
NOTHING(Java_java_awt_event_KeyEvent_initIDs)
NOTHING(Java_sun_awt_SunToolkit_closeSplashScreen)

JNIEXPORT void JNICALL Java_java_awt_AWTEvent_nativeSetSource(JNIEnv *env, jobject event, jobject peer) {
    (void)env, (void)event, (void)peer;
}

JNIEXPORT void JNICALL Java_java_awt_Cursor_finalizeImpl(JNIEnv *env, jclass type, jlong data) {
    (void)env, (void)type, (void)data;
}
