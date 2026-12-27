# Peak bento UI implementation

The selected mockups under `design/` are the visual direction, not screenshots of a running build.

## Implemented

- Shared rounded translucent bento surfaces and lavender/mint defaults. Existing saved accent/font preferences remain respected.
- Responsive dashboard, Accounts, Controls, Graphics, Interface and Other card groups: two columns where content width permits, one in narrow windows. Packs uses matching responsive installed/catalog rows. The remaining pages share the new surface theme and section-entry transitions.
- Labeled, selected-state navigation; the rail scrolls to retain all original advanced sections rather than hiding features to match a mockup.
- A persistent mint Play button preserves the existing preparation/launch controller while switching sections. It remains outside scrolling content so it is always reachable.
- Spring-based entry transitions, squash/stretch presses on navigation, quick actions, presets and Play, plus an opening logo reveal. Motion preferences persist in Interface and Other. Reduce motion and Android's animator-scale setting disable these effects. No continuous new animation loop is used.
- A compressed static landscape fallback (about 84 KiB). User images, GIFs and looping videos remain supported through Interface → Wallpaper. The header pauses/resumes custom wallpaper; videos/GIFs pause when the activity is not resumed and release their resources when removed. Pausing video while the game is open is automatic, not an optional toggle.
- Removed the tutorial implementation, its replay button and all spotlight hooks. Removed the mandatory first-run wizard. Accounts, optional storage access, downloads, crash reporting, licenses and credits remain available through normal UI actions.
- Official CurseForge integration with explicit no-key/author-restricted-download fallback; see `curseforge.md`.

## Validation and remaining device checks

`git diff --check`, string-resource reference checks and XML parsing pass. A Kotlin syntax-parser comparison found no new parser errors in modified files; new Kotlin files parse cleanly. The parser also reports unsupported/pre-existing syntax in some unchanged portions of the project, so it is not a substitute for compilation.

`./gradlew :Pojarush:testDebugUnitTest` cannot start here: `JAVA_HOME` is unset and Java is absent. No APK, emulator screenshots, animation smoothness measurement, or live CurseForge test is claimed. Android compilation and device validation are still required.

Device checklist:

1. Fresh install opens directly to the dashboard. Play requests an account and offers game preparation without any guide. Storage permission remains optional.
2. Visit every rail section on phone/tablet and at large font scales. Scroll the rail, check dialog focus and selected-state announcements. Check both one- and two-column layouts.
3. Press/release/cancel drags on bouncy buttons; rapid section switching must not trigger duplicate game launches. Begin preparation, switch sections and confirm the persistent Play controller still auto-launches on completion.
4. Disable jelly bounce, opening animation and all motion separately; restart and check persistence. Check Android animator scale zero as well.
5. Choose a video, pause/resume it, background/resume the app, start/exit the game, change wallpaper, then remove it. Confirm there is no background video audio, leaked player or frozen new wallpaper.
6. Validate API-enabled and no-key CurseForge paths as described in `curseforge.md`.

The emulator smoke script now checks that the guide does not block the dashboard instead of stepping through the removed tour. Existing coordinate-based screenshots may need adjustment for the new layouts after the first emulator run.
