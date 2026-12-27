# Peak identity and removal of promotional UI

## Identity

- Release application ID and Kotlin namespace: `net.pl.peak` (debug: `net.pl.peak.debug`).
- Gradle module/source directory: `Peak`, task prefix `:Peak:`.
- Android application class: `net.pl.peak.PeakApp`; activities and document providers use the same namespace.
- New private data root: `files/peak`; shared-storage directory: `Peak`.
- Launcher-owned components, resource styles/colors, preference identifiers, log names, bundled layout/icon-pack names and translated product text now use Peak.
- New control-layout exports use the `peak` schema marker; imports still accept the upstream schema. Original layout authors remain credited.
- Update checks point at this Peak repository rather than offering APKs for a different application ID.
- Version code increments to 110 (with the existing ABI offsets).

## Removed UI

The birthday scheduler, birthday popup/confetti, timed donation scheduler, payment dialogs, donation button and donor-enrollment popups have been removed. There is no automatic donation/birthday host in the launcher. The About screen opens directly and retains original creator attribution, engine/library credits and license access. The launcher ID explanation no longer solicits donations.

## Migration warning

This is a **separate Android application**, not an update to the old application ID. Android does not grant access to another app's private accounts/settings/worlds. Back up/export data before uninstalling the original application. After granting storage access in Peak, manually copy worlds/packs/layouts into the equivalent folders under `Peak`. The launcher does not delete or automatically move the original shared-storage directory.

## Intentional compatibility/provenance exceptions

A global search-and-replace would break the game. These original identifiers remain deliberately:

- One small `com.wanderstest3.pojarush.horizon.HorizonBridge` JNI shim, plus its keep rule. Prebuilt ARM64/ARMv7 Horizon libraries export exactly those JNI symbols. All new application code uses `net.pl.peak.horizon.HorizonBridge`, whose methods delegate to the shim. There is no old-package Activity/Application/provider.
- Upstream URLs and published remote asset filenames for runtime downloads, SDK/mod catalogs and wallpapers. Wallpapers save locally with Peak names. Renaming remote resources without publishing replacements would cause 404 errors.
- Engine environment-variable names, built-in mod IDs, engine-owned file names and migration markers. The bundled libraries still consume those names.
- Legacy layout schema recognition and original author/license/provenance notices. Rebranding does not transfer copyright or change licensing. The signing-keystore filename/default alias is also retained to avoid changing existing signing configuration.

The Horizon engine's own source/library identity is not relabeled as Peak authorship.

## Validation

XML and resource-reference checks, Kotlin syntax-parser regression checks, shell syntax checks, and Python compile checks are run in this workspace. Added tests verify legacy layout import/new Peak export with author preservation and all 16 JNI facade signatures. Full Android compilation, JVM tests and device launch still require the Java/Android build environment; no new APK or nightly publication is claimed by this source change.
