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
- **Nothing without signing in.** Until somebody has signed in, Store shows the title row and "Sign
  into Nexus for Nexus Android App Store", and loads neither apps nor games. That also covers
  updates of Store itself; the website still has every app. The circle in the corner is whoever is
  signed in (picture, else initial, else empty), and tapping it offers to sign in or out. The gate
  is in this app only: the catalogue and the APKs on the website are public.
  - Anybody with a HarithKavish Account may sign in. `Nexus` opens `connect.harithkavish.com` in the
    browser; what is allowed there comes back as a one-time code, which Store trades for its own
    key. The answer opens the released app only, so a debug build cannot sign in. Store is listed on
    the person's Nexus page and can be stopped there, which signs this phone out.
  - `GameKey` keeps that key sealed with the phone's own keystore, and `Account` keeps the name and
    picture address, so Store still opens without a network. No key is in this repository or the APK.
- **Games** (`games/`, the second half of the bar at the bottom) come from a private repository,
  `HarithKavish/game-archive`, not from this public catalogue. Store never reads it: `GameArchive`
  asks Nexus (`service/src/games.js` there), which passes on the list, icons and downloads the
  person signed in may have. The archive's README says how to publish a game, and which ones
  others see. Nothing here changes when a game is added.
  - `Http` sends the key to Nexus's own game addresses only. It follows redirects by hand, so the
    key never goes to the storage server a download comes from.
  - Updates go by Android's version code, since other makers' version names need not be SemVer.
- The page itself stays still: title, search and filter, then the apps in a rounded panel that
  scrolls inside (beside them when the phone is sideways). Tapping a card opens it in place
  (`ui/ExpandLayout`) for the description, features and versions from `catalog.json`. No app is
  singled out: the catalogue's `featured` flag is for the website only.
- `ui/Look` is the look, chosen under Personalisation: Light, Dark or System, and Default or
  Glassy. The choices and colours are those of My Life and Gallery. Colours are theme attributes
  (`values/attrs.xml`), valued per look in `values/themes.xml`; `LookTest` checks that every text
  can be read in every look, over a white and a black wallpaper.
- Cards change in place and are never rebound while an install runs (`AppAdapter.bindLive`,
  `ui/ActionButton`, `ui/AppIconView`). A full rebind made RecyclerView cross-fade the card on
  every percent, so the button blinked.
- `update/Installs` runs every install, the way Google Play does:
  - Up to three apps download at once.
  - `update/ApkInstaller` streams each APK straight into a `PackageInstaller` session and
    commits it. There is no `DownloadManager` and no temporary file.
  - `update/InstallResultReceiver` gets each session's status.
  - Store's own update always goes last, because installing it ends the running app.

**What still needs a tap**
- **The first app ever:** Android wants "Allow from this source" turned on for Store, once.
  The install goes on by itself when the user comes back.
- **A first install:** Android's own confirmation dialog appears, once per app, one at a time.
  - On Android 14+ it comes before the download (`Session.requestUserPreapproval`), so one
    answer covers download and install. Android then requires the APK's label to match the name
    it showed, which is the catalogue's `name`. When they differ, Store starts that install
    over and the question comes at the end.
  - On older versions it comes when the download finishes.
- **An update, on Android 12+:** no tap when two conditions hold.
  - Store installed the copy being updated, or Store is updating itself.
  - The app targets a recent enough SDK (`USER_ACTION_NOT_REQUIRED` plus the
    `UPDATE_PACKAGES_WITHOUT_USER_ACTION` permission).

  A copy that came from somewhere else may ask once; after Store has installed it, its updates
  are silent. The SDK rule moves up each Android release (Android 16 needs targetSdk 34 or
  later, Android 17 needs 35), so apps should keep their targetSdk current.
- **When Play Protect has not seen a build:** it offers to scan it ("App scan recommended"),
  whatever Store does. Checked 2026-12-31 against Google's
  [guidance](https://developers.google.com/android/play-protect/warning-dev-guidance):
  - It goes by the file, and every release is a new one. Google Play's apps are known to it
    already, and Play and the phone maker's store come with the phone, trusted to install.
  - Google's way for another store to install in one tap is the
    [Registered App Store](https://developer.android.com/registered-app-stores/enroll)
    programme: a registered organisation and $10,000 a year.
  - Scanning, rather than "Install without scanning", is what makes a build known to Google.

  On a phone
  (2026-12-24) a silent update ended there even after "Install without scanning", and tapping
  Update again brought Android's own dialog, so the user was asked twice.
  - Android reports a failed Play Protect check with the same status as the user's no
    (`STATUS_FAILURE_ABORTED`). Only the message differs, so `SessionResult.from` reads it.
  - The second dialog comes from Android's `SilentUpdatePolicy`: one silent update per app in
    30 seconds. `Installs.secondTry` waits that out and then finishes without asking. It tries
    once, can be stopped, and Play Protect checks it like the first.
  - Why the first try ends is not known. Android's own words are kept under Details, "Last try"
    (`InstallNotes`), for the next time.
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
