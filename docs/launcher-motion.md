# Launcher-owned animation timing

MainActivity supplies `LauncherMotionDurationScale` (fixed 1x) to Compose's
`createLifecycleAwareWindowRecomposer`, then passes that recomposer as the
`setContent` parent. This covers Compose transitions, animate-as-state and
Animatable effects, rather than only removing the old system-settings check.
The lifecycle-aware recomposer pauses its clock when stopped and cancels on
destroy/detach. No global Android setting is modified. Game rendering, Android's
system splash/window transitions and video wallpaper playback are not overridden.

Launcher Reduce motion remains available under Interface > Motion. It disables
Peak's bespoke entry, press and intro effects; it does not inherit Android's
animation scale. Opening animation can also be switched off independently.

The new 1.15-second opening intro reveals the logo/title, holds briefly, then
crossfades into the launcher. Tap or Back skips it. Its completion is saved across
activity recreation so rotation/restoration does not repeatedly replay it.
Returning to a still-running activity does not replay it. Launcher content is
composed beneath it immediately, while its accessibility tree is hidden until
the intro is dismissed. There are no repeating animation timers.

Validation checklist on a device:
- Test Android animator duration scale at Off, 0.5x, 1x and 10x; launcher intro,
  navigation and jelly presses should keep the same timing.
- Background/resume during intro; rotate during and after intro.
- Tap/Back skips; underlying launcher controls cannot be clicked through it.
- Opening animation Off and Reduce motion On bypass the intro.
- Confirm Android permission dialogs and system splash transitions still work.

Unit tests cover the fixed scale and bounded intro/crossfade timeline. The Android
build checks API compatibility. Device timing/accessibility tests remain manual.
