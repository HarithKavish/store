# Store (Android)

The on-device client for the [Harith Kavish app catalogue](../catalog.json):
search every app in the ecosystem, see what's actually installed on the phone
against what's current, and install or update any of them — including Store
itself — without a trip back to the browser.

Native Kotlin, following the same project layout and toolchain pins as
[ReWeb](https://github.com/HarithKavish/ReWeb) — the only other native Android
app in the ecosystem.

## How it works

- `catalog/CatalogRepository` fetches `catalog.json`, then each app's
  `latest.json` manifest (the same files `store.js` reads for the web
  catalogue — see the root [README](../README.md)).
- `installed/InstalledAppsResolver` asks `PackageManager` what's actually
  installed for a given `package_name`. This is the one field every catalogue
  entry needs to set for Store to check it — see the root README's "Adding an
  app" section — and it's what makes new apps show up here automatically, with
  no Store code change: nothing past this point is specific to any one app.
- `ui/StoreListActivity` compares the two per app (`ui/AppRowState`,
  `catalog/SemVer`) and offers Install / Update / Open accordingly. Store's own
  catalogue entry (`slug: "store"`, `package_name: com.harithkavish.store`)
  goes through the identical path — that's what makes self-update fall out for
  free.
- `update/Installs` runs every install, the way Google Play does:
  - Up to three apps download at once.
  - `update/ApkInstaller` streams each APK straight into a `PackageInstaller` session and
    commits it. There is no `DownloadManager` and no temporary file.
  - `update/InstallResultReceiver` gets each session's status.
  - Store's own update always goes last, because installing it ends the running app.

**What still needs a tap**
- **A first install:** Android's own confirmation dialog appears, once per app. Store shows
  the dialogs one at a time as the downloads finish, never stacked.
- **An update, on Android 12+:** no tap when two conditions hold.
  - Store installed the copy being updated, or Store is updating itself.
  - The app targets a recent enough SDK (`USER_ACTION_NOT_REQUIRED` plus the
    `UPDATE_PACKAGES_WITHOUT_USER_ACTION` permission).

  A copy that came from somewhere else may ask once; after Store has installed it, its updates
  are silent. The SDK rule moves up each Android release (Android 16 needs targetSdk 34 or
  later, Android 17 needs 35), so apps should keep their targetSdk current.
- **Older versions:** Store 0.0.2 and earlier used `DownloadManager` and the installer intent.
  Its completion broadcast never reached the unexported receiver, so rows stayed on
  "Downloading" until the app was reopened.

## Building

```
./gradlew :app:lintRelease :app:testReleaseUnitTest :app:assembleDebug
```

A release build needs a signing keystore — see the root README's "Publishing
Store itself" section for how CI supplies one, or drop a `keystore.properties`
next to this file (same shape as ReWeb's, see its `BUILD.md`) to sign locally.

## Releasing

Handled by `.github/workflows/publish-store-app.yml` — build, sign, tag a
GitHub Release, and copy the APK into `../apps/store/mobile/android/` in the
same commit (Store's source and the catalogue it publishes to are the same
repository, so no cross-repo push is needed here, unlike Jarvis or ReWeb).
