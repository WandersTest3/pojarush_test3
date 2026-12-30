# CurseForge shader and resource-pack downloads

## In the launcher

Open **Packs → Resource packs or Shaders → Download → CurseForge**.

- With an approved application key, the launcher searches the official API, paginates results, and installs ZIPs using the existing pack validator and temporary-file workflow.
- Downloads select an available file explicitly marked for the bundled Minecraft version. The launcher does not silently install files for a different version. Shader compatibility with Horizon still varies.
- Only API-provided HTTPS ForgeCDN links are used, with the file's published SHA-1 checksum. The API credential is not forwarded to the CDN; API redirects are disabled.
- When an author disables third-party downloads, use the project's website link. The launcher does not reconstruct download URLs or scrape pages.
- With no configured key, the CurseForge source shows a clear explanation and **Open site** action. Download a ZIP in the browser and use **Import** on the Packs page. Browser downloads are not automatically imported.
- CurseForge Fabric/Forge/NeoForge code mods are not offered: they cannot run in Horizon.

## Build configuration

Obtain an application key and the necessary approval from CurseForge. Supply it through the `CURSEFORGE_API_KEY` environment variable or a local `.curseforge_api_key.txt` file at the repository root. The file is gitignored. The Nightly release workflow reads an optional repository secret named `CURSEFORGE_API_KEY`; without it the manual website/import path remains available.

**A key compiled into an APK is extractable, not a confidential server secret.** Only use an application credential explicitly approved for this distribution model. If your agreement requires a server-held secret, leave this build option unset and use an authorized backend integration in a separate change. Never commit a key or put one in chat.

The approved application key is supplied as an Actions secret, not committed. The nightly build checks the official games endpoint and both resource-pack and shader search endpoints before building; successful run `52792643763` exercised those API calls. The key is still extractable from any public APK, as noted above. Installation of an actual pack on a phone has not yet been exercised here.

## Tests

`CurseForgeTest` covers search parsing and pagination bounds, supported pack kinds, compatible file selection, unavailable files, disabled API links, host/scheme validation, unsafe filenames and missing checksums. Run with:

```sh
./gradlew :Peak:testDebugUnitTest
```

Also test on a device with a configured approved build: search both tabs, paginate, install a compatible pack, confirm it appears under Installed, delete/reinstall it, disconnect the network, and try a project whose author disables API downloads. Verify the no-key build still supports website browsing and manual import.
