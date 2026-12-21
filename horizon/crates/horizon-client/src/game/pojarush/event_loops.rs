//! The winit event loop, built on Android with the activity the launcher started.
use winit::{error::EventLoopError, event_loop::EventLoop};

pub(in crate::game) fn new_event_loop() -> std::result::Result<EventLoop<()>, EventLoopError> {
    #[cfg(target_os = "android")]
    {
        use winit::platform::android::EventLoopBuilderExtAndroid;
        EventLoop::builder()
            .with_android_app(crate::android::app())
            .build()
    }
    #[cfg(not(target_os = "android"))]
    {
        EventLoop::new()
    }
}
