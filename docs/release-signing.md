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

- `POJARUSH_KEYSTORE_B64`: base64 of the original release keystore.
- `POJARUSH_STORE_PASSWORD`: its store password.
- `POJARUSH_KEY_PASSWORD`: the private key password.
- `POJARUSH_KEY_ALIAS`: the existing alias (defaults to `pojarush`).

These legacy secret names are retained for compatibility. Never put the keystore
or passwords in Git, issues or chat. Back up the keystore securely outside CI.
If the original is unavailable, the owner must provision and back up a new
permanent key; this only establishes compatibility for subsequent builds, not
with APKs signed by lost keys. Do not rotate keys casually.

The nightly workflow now fails before downloading game files if the persistent
identity is missing, validates the store/alias, and never generates a replacement.
Numbered releases reuse exact tested nightly artifacts, preserving their signer.

For device diagnosis, obtain the actual Package Installer/ADB error. To compare
APKs locally with Android SDK build-tools, use `apksigner verify --print-certs`
on each APK and compare signer certificate SHA-256 digests. Different certificates
confirm that the files cannot update each other normally. Also check versionCode
and ABI, especially when moving between 32-bit and 64-bit builds.

## Fresh start when no other users need the old identity

The owner can authorize a new permanent identity when the previous key is lost.
This requires a one-time reinstall for the old app; it does not bypass Android's
signature check. Back up anything still needed before that reinstall.

A one-time setup helper is available for an owner-authenticated Linux terminal
with GitHub CLI, a JDK (`keytool`) and OpenSSL installed:

```sh
bash tools/ci/setup_release_signing.sh /path/to/private-durable-backup/peak
```

Use a durable private backup location outside the checkout. The helper checks
GitHub secrets access first, refuses to overwrite existing signing secrets,
generates a permanent keystore and strong random password, and uploads them
directly to Actions secrets without printing their values. If upload fails after
key generation, retain the files and configure the same identity manually.
A temporary cloud terminal is not a durable backup: securely preserve these files
before deleting the terminal. Never paste keys or passwords into chat.

After configuring secrets, rerun the failed Nightly release workflow in Actions.
The new signing identity must then be kept unchanged for all subsequent releases.
