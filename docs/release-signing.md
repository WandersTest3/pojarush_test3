# Update-compatible Peak signing

Android updates require the same application ID (`net.pl.peak`), the same signing
identity and a non-decreasing version code. Version names do not override this.
Do not uninstall or clear storage to diagnose a failed update: worlds may be lost.

## Previous builds

The old nightly workflow generated a new disposable signing key on each runner
when release secrets were absent. Those APKs cannot update one another. An APK
contains its public certificate, not the private signing key; downloading an old
APK does not recover that key. GitHub-hosted runner files are not a key backup.

There is no app-code setting that bypasses Android's signing requirement. To
update an existing installation in place, restore the exact original keystore.
If it was a disposable key that was never backed up, in-place updates to that
installation cannot be provided. Keep it installed until its data is safely
exported and a migration plan is agreed.

## Repository owner setup

In GitHub repository Settings > Secrets and variables > Actions, configure:

- `PEAK_KEYSTORE_B64`: one-line base64 of the backed-up Peak release keystore.
- `PEAK_STORE_PASSWORD`: its store password.
- `PEAK_KEY_PASSWORD`: the private key password (the same as the store password for this key).
- `PEAK_KEY_ALIAS`: `peak`.

The release workflow reads these Peak-named secrets only. Never put the keystore
or passwords in Git, issues, public release assets or chat. Back up the keystore
and password securely outside CI; an Actions secret cannot be recovered later.
The owner has approved a fresh start because the prior temporary signing key was
not preserved. A new permanent **Peak** identity is already generated and stored
in an owner-only private backup outside Git. Its public certificate SHA-256 is
`E3:3F:75:9F:F3:42:70:47:51:A4:82:82:8F:F2:9F:2A:B3:1C:C7:BC:A9:EC:E6:6C:4B:1A:C6:CD:FB:0D:B7:BB`
(pinned without colons in `tools/ci/release_cert_sha256.txt`). A new key cannot
update APKs signed by lost keys. Keep a second offline copy in a password manager
and secure storage; do not rotate this identity.

The build workflow now fails before downloading game files if the persistent
identity is missing, validates the store, alias, private key entry, key password and
pinned certificate, never generates a replacement, and verifies each built APK with
`apksigner` (both APKs must share the pinned signer certificate and a non-decreasing
version code). Numbered releases verify the APK signatures again before reusing
exact tested build artifacts.

For device diagnosis, obtain the actual Package Installer/ADB error. To compare
APKs locally with Android SDK build-tools, use `apksigner verify --print-certs`
on each APK and compare signer certificate SHA-256 digests. Different certificates
confirm that the files cannot update each other normally. Also check versionCode
and ABI, especially when moving between 32-bit and 64-bit builds.

## Restore the already backed-up key to Actions

The new key and its password were created once and backed up in an owner-only
private location. The keystore now uses alias `peak`; changing that label did
**not** change the private key or its pinned public certificate. If you downloaded
the backup before the Peak alias update, download `peak-release.jks` again.
**Do not generate another key** or use `setup_release_signing.sh`: that helper
refuses to rotate a pinned identity.
The password is a single 64-character hex line with no trailing newline.

### Android phone only

For the browser helper, download **both** `peak-release.jks` and `password.txt`
from the owner-only Drive backup to Files / Downloads (Drive's three-dot menu >
Download). Open the local HTML helper at `tools/ci/mobile-signing/index.html`
through the trusted HTTPS preview, not an online base64 converter. It runs
entirely in the phone's browser: it does not upload either file or save them in
browser storage. It checks the current encrypted keystore file's SHA-256 before
enabling Copy. If Android gives the downloaded file a suffix like `(1)`, the
content check still works.

**Low-memory alternative:** The same owner-only Drive folder also has
`peak-release-base64.txt`, containing the one-line base64 of the *existing*
encrypted keystore. Open it in the Drive app and Select all > Copy. This skips
the browser helper and file picker; it does not create a new signing key. Handle
this text as a secret, just like the original keystore. Copy the password from
`password.txt` in the same private folder.

In Chrome, open the repository's **Settings > Secrets and variables > Actions >
New repository secret**. If the Settings tab is hidden on mobile, enable
Chrome's **Desktop site** (use the browser rather than the GitHub app). Copy the
one-line base64 from either the helper or the private Drive text copy into
`PEAK_KEYSTORE_B64`. Copy the password into `PEAK_STORE_PASSWORD`, then copy it
again into `PEAK_KEY_PASSWORD`. Set the fourth secret `PEAK_KEY_ALIAS` to `peak`
(the workflow also defaults to that alias). Save each secret separately. Never
paste the binary keystore itself, use an untrusted converter, or share the secret
values in chat. Afterward, clear the clipboard and keep an offline copy of
**both** original backup files before removing unprotected downloads from the phone.

### Linux terminal

From an owner-authenticated Linux terminal with GitHub CLI, a JDK (`keytool`,
`jar`, `jarsigner`) and OpenSSL, download BOTH backup files into a private
directory outside the Git checkout and run:

```sh
bash tools/ci/import_release_signing.sh /private/peak-release.jks /private/password.txt
```

The import helper checks GitHub Actions Secrets read/write access, refuses to
overwrite existing secrets, validates the keystore, key password and pinned public
certificate, and encrypts values locally before uploading them to Actions secrets.
If any secret upload fails, do not regenerate the key: finish configuring the
SAME identity from the existing backup. Never paste files or passwords into chat.
Keep an additional offline backup so a Drive account or connection problem does
not permanently prevent future updates.

The previous temporary key is lost, so installing with this key may require a
one-time reinstall after backing up worlds and settings. Do not uninstall or
clear data until the signed replacement APK is ready and a backup is secure.

The owner requested a one-time **reissue of the two APK assets on the existing
`v1.0.1` prerelease**, rather than a new `v1.0.2` release. The reissued APKs
retain Android version name 1.0.1 but have version codes **1152** and **1151**,
above the original 1.0.1 codes. Both passed tests, signature and version checks
in successful build run `52784637351` at commit
`b8b9ecd89e11b30b5405a66bff3a606482eb278c`; publishing run `52785625385`
replaced only those two APK assets. The rolling `nightly` release is not the
numbered replacement users should install.

The original `v1.0.1` tag stays on its original source commit per the owner's
request; the [numbered prerelease](https://github.com/kushaladhikari982648-lgtm/Peak/releases/tag/v1.0.1)
description records the exact verified build commit/run for its *replacement
APKs*. The reissue script only permits this specific tag, original release ID
and branch, and checks both old and new asset SHA-256 digests. Future releases
should use new tags, starting with `v1.0.2`, and keep this same signing identity.
Phone installation is still untested: prior APKs may have a different signer and
may require a one-time reinstall *after* backing up data. Do not uninstall or
clear app data merely to troubleshoot.
