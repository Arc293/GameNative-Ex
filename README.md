# GameNative-Ex for Android

An integrated GameNative fork with Hubcap manifest imports and explicit game-file tools. Steam, Epic, GOG, Amazon, containers, controls, and the existing GameNative interface are retained. Imported games appear in the regular Steam library; no Custom Game registration is needed.

Android package: `app.gamenative.steamidra`. Source namespace and JNI names remain `app.gamenative`. This is a separate installation from upstream GameNative, with separate app data. The upstream documentation below describes the inherited features; upstream download links do **not** distribute this fork.

[Ex builds and checks](https://github.com/Arc293/GameNative-Ex/actions/workflows/ex.yml) · [Signed releases](https://github.com/Arc293/GameNative-Ex/releases) · [Sync and signing guide](docs/ex-releases.md)

Release names follow GameNative’s version. For example, `1.4.2-ex.2-beta.1` is the first preview of the second Ex release based on GameNative 1.4.2.

## Getting started

1. Install the built APK on an ARM64 Android device (Android 10 or later for the modern flavor). Complete GameNative's runtime setup and sign in to Steam.
2. Open **Ex catalog & tools** from the library menu, then **Set up Hubcap → Sign in via Discord**. Copy your Hubcap API key in the browser, return to the app, and tap **Paste → Verify & Save**.
3. Search **Catalog**, then **Import** or **Import & download**. Choose the installation location through GameNative's storage settings. Registered titles also appear under **Registered** and in the main library.
4. Use **Refresh** to fetch a newer manifest bundle. A paused or queued download retains its original bundle; finish or remove that download before changing its source. **Verify Files** checks the installed manifest version.
5. Open a game's **Fixes** panel to preview a tool's file changes, apply it, inspect history, or restore its backup. Downloads, fixes, restores, and running games share a per-game mutation lock.

The catalog hides DLC, soundtracks, tools, software and non-Windows entries by default, using batched public Steam metadata cached for 24 hours. Standalone re-releases remain visible. Exact app-ID searches and **Show DLC and other entries** reveal hidden entries; toggling the filter makes no Hubcap request. Search results favor exact and close title matches within the fetched page. Page counts refer to API entries, so filtered pages can contain fewer visible games. Unknown metadata stays visible when Steam is unavailable.

CrakFiles search and file selection appear before Preview. Download or import a payload, then preview its files before applying. Disabled Preview explains the required next step; progress and errors remain visible at the bottom of Tools.

## Renewing your Hubcap key

The catalog and Ex settings show the remaining time and offer **Renew via Discord** in the final 24 hours. Hubcap’s expiry time takes priority. If it is unavailable, the app estimates seven days from when the key was saved. Rechecking the same key does not restart that timer. Choose **Later** to dismiss a renewal prompt or **Update key** to replace a key early. The current key stays encrypted on the device until a replacement verifies successfully or you select **Clear key**.

## Manual clean files

Open **Ex catalog & tools → Clean files**, or choose **Clean files** from a catalog result or Steam game page. Select **Steam account** or **Hubcap**, find a game, then explicitly load its depots. Select the depots you want, including Linux or macOS when supplied, choose a local destination, review the output paths, and start the download. Steam account downloads require access to the selected depots. Both sources use the signed-in Steam session for CDN access.

Each depot is stored separately at `<destination>/<game>_<appId>/depot_<depotId>/<manifestId>/`. Manual downloads do not register a game or apply fixes. Current accessible branch manifests are available through Steam; Hubcap supplies the versions in its bundle. Cached Hubcap bundles are reused until **Refresh manifests** is selected. Refreshing discovery does not change an existing download's saved manifest selection.

Track overall and per-depot progress under **Downloads → Clean files**. Pause, resume, or cancel without deleting partial files. Interrupted jobs remain paused after an app restart until you resume them. Resume requires the same destination and its ownership markers; unrelated existing directories are not overwritten. The app's configured parallel-download limit also applies to manual jobs.

The default destination is app-specific external storage. For another writable local folder, allow the requested Android storage access. Local SD/USB folders are supported when mounted and writable; cloud document providers are not. Some Linux/macOS depots need a case-sensitive filesystem or symbolic links, which Android shared storage may not support. Use **Use internal app folder** for private app storage, or choose another compatible destination; app-specific files are removed when the app is uninstalled. Unsupported destinations report the required filesystem capability rather than changing filenames or dropping files. Downloading a Linux depot does not add native Linux game execution support.

## Non-Steam game files only

Open an owned **GOG, Epic, Amazon Games, EA or Ubisoft** title, then select **Download files only**. Pick a writable local folder (including mounted SD cards and USB drives). The preview shows the new game subfolder that will be created. Existing folders and GameNative-managed installations are never overwritten; use the same saved job to resume. GOG and Epic download the base Windows game in your default container language (with the existing store language fallback). Other stores use their available package selection. Separate GOG dependencies, GameNative install metadata, shader-pool downloads, cloud saves, and container setup are not included. The export does not change the installed status in the library.

Track, pause, resume and cancel these jobs from the title's download-only dialog or **Downloads → Clean files → Non-Steam file downloads**. The ordinary download limit also applies. Cancel leaves partial files in the selected location; pause/resume verifies files through the store downloader. A game may still require its official launcher, DRM, prerequisites, or a compatible filesystem; this mode does not bypass them. Cloud document providers and Android-restricted folders are not supported by the native transfer engines.

## Included tools

| Tool | Behavior |
| --- | --- |
| Online Fix | Opens the browser search; downloaded archives can be imported manually. No site credentials are stored. |
| CrakFiles | Searches the curated catalog, downloads selected archives, previews and applies their files. |
| Goldberg / ColdClient | Uses bundled GameNative components or an imported payload; writes per-game configuration. ColdClient uses a game-local loader. |
| ColdLoader | Imports matching proxy/client components and enables the Wine native proxy override for that game. |
| Steamless | Queues a selected executable for processing in Wine before the next game launch. Applies the output through the rollback journal. |
| SmokeAPI / CreamAPI / Uplay R1/R2 | Imports matching payloads and generates configuration. These payloads are not bundled. |

GameNative automatic setup is the default for each game and follows its existing launch settings. In the game's Fixes menu, turning off **Automatic GameNative setup** restores tracked originals and removes generated setup files before enabling manual fixes. Saves are preserved. Restore failures leave automatic mode enabled; older setups without a restore record require clean-file recovery first. Existing manual fixes remain in manual mode. Restore manual fixes and cancel queued Steamless before switching automatic setup back on.

After reinstall or verification, automatic setup reconciles tracked files that already match their recorded originals, including generated files that are already absent. Remaining changes retain their undo records. Unknown changed content, damaged backups and interrupted captures still block cleanup rather than overwrite files. Manual ColdClient carries the selected executable's launch arguments and working directory into its configuration and includes the bundled injection files when the game's unpack setting requests them. Verified imported fixes using supported proxy DLLs receive native Wine loading overrides without removing unrelated overrides.

ZIP, 7z and RAR tool archives are supported, including password-protected archives supported by the bundled libarchive. Archive paths and sizes are checked before extraction. A fix does not automatically run merely because a game was downloaded. Game updates/verification mark affected fix history stale; rollback refuses to overwrite newer or unexpected file contents.

Parallel downloads are configurable from 1–4 games and share a bounded worker budget across stores. Recent tool imports can be selected again. Backups cover explicitly selected saves/config folders, plus automatic file backups for fixes; they are not whole-game snapshots. Settings export/import excludes keys, passwords and Steam sessions. Hubcap registrations do not grant Steam account licenses or Steam Cloud access; provider-only installations use local saves.

## Build and validation

Use JDK 17, Android SDK 36, NDK `27.3.13750724`, and Rust with Android targets. Set `ANDROID_NDK_HOME` and configure `sdk.dir` in local.properties (or `ANDROID_HOME`). The native downloader must be rebuilt when its Rust source changes:

```sh
git submodule update --init --recursive iq80-leveldb/upstream snappy-java/upstream
touch local.properties
rustup target add aarch64-linux-android armv7-linux-androideabi
bash tools/build-gn-download.sh
bash tools/build-gpu-helper.sh
bash tools/build-ex-gamepad.sh
./gradlew :app:assembleModernDebug
./gradlew :app:testModernDebugUnitTest --tests 'app.gamenative.ex.*' --tests 'app.gamenative.service.download.*'
cargo test --locked --release --manifest-path app/src/main/cpp/gn-download/rust/Cargo.toml
```

APK output: `app/build/outputs/apk/modern/debug/app-modern-debug.apk` (development signing). Upstream binary update prompts are disabled because GameNative APKs cannot update this separate package; install future fork builds manually until a fork release feed is configured. Room/Keystore instrumentation tests are under `app/src/androidTest/java/app/gamenative/ex`. Five upstream Rust path-casing tests require a case-sensitive filesystem; they fail on a typical case-insensitive macOS volume even before this fork's changes.

Physical-device acceptance is still required for real Hubcap/Steam downloads, pause/resume across process death, Wine/Steamless, representative fix archives, and game compatibility. Compilation and host tests do not establish those outcomes. Hubcap credentials and a Steam session are supplied in the app, never in the repository.

## Android VM testing

Use an ARM64 system image for the modern APK; an x86 emulator cannot exercise its ARM64 native libraries. After starting an Android 10+ ARM64 emulator and selecting its serial with `ANDROID_SERIAL`:

```sh
./gradlew :app:assembleModernDebug :app:assembleModernDebugAndroidTest
adb install -r app/build/outputs/apk/modern/debug/app-modern-debug.apk
adb install -r app/build/outputs/apk/androidTest/modern/debug/app-modern-debug-androidTest.apk
adb shell am instrument -w -r -e package app.gamenative.ex \
  app.gamenative.steamidra.test/androidx.test.runner.AndroidJUnitRunner
```

The instrumentation suite covers Room registration replacement/removal, Android Keystore storage, supplied-manifest installation through the packaged JNI downloader, manifest identity rejection, native archive extraction, unsafe archive path rejection, and the packaged Vulkan capability probe. It uses synthetic local fixtures and needs no Steam login or Hubcap key. Add `-e requireVulkan true` when the test device is configured to expose Vulkan; this additionally requires a usable version and nonempty device extensions. Real downloads, Wine/game launches, and GPU performance require separate acceptance tests.

The initial Android 15 / API 35 ARM64 VM run passed all 6 then-existing instrumentation tests and all 254 cross-compiled Rust tests, including the five path-casing tests that fail on macOS. Normal startup exposed a bug in the inherited `libwinlator_11.so`: its Vulkan request omitted application information and it dereferenced a device handle without checking the returned count. A standalone diagnostic on the same Mac sees the Apple M1 Pro device when application information is supplied, but returns zero devices for the old request.

`GPUHelper` now uses `libgamenative_gpu.so`, built from the repository's C source with explicit application information and empty-device checks. Separate JNI entry points prevent accidental binding to the older Winlator symbols. Run `bash tools/build-gpu-helper.sh` after changing the probe. `bash tools/build-gpu-helper.sh --tests` also builds `app/build/gpu-helper-tests/gpu-helper-tests`; push it to `/data/local/tmp/` and run it on ARM64 Android to check empty, disappearing, null, valid, and incomplete device enumeration responses. This probe fix does not establish Vulkan game compatibility or performance in an emulator.

After this fix, all 8 instrumentation tests passed with `requireVulkan=true`, all 5 native probe cases passed, and the app reached its sign-in screen with no crash recorded. The visible API 35 emulator ran with `-gpu host -feature Vulkan`; the probe identified the Apple M1 Pro through the emulator as Vulkan 1.3.0. No macOS driver installation or system configuration change was needed.

The QR renderer now uses black-on-white pixels in every theme, a four-module quiet zone, and sharp scaling. Two additional screenshot-decoding tests cover light and dark themes; all 10 instrumentation tests passed after this change. A normal decoder also read the live Steam QR from the emulator screenshot without color inversion. Steam Guard approval still requires manual testing on the user's phone.

## Keeping up with GameNative

Upstream updates are maintainable but cannot be guaranteed conflict-free. Most additions live under `ex/`; the shared download scheduler, Steam service, library screens, launch lifecycle, and native downloader also modify upstream files and require review when GameNative changes them.

Keep fork changes committed in focused patches. Fetch upstream and merge its `master` into a temporary integration branch, resolve source conflicts, rebuild the native downloader and GPU probe with `tools/build-gn-download.sh` and `tools/build-gpu-helper.sh`, and run the JVM, Rust, and Android instrumentation suites above before updating the maintained fork branch. Resolve native-library conflicts by rebuilding the merged source, not by choosing one side's `.so` files. Also smoke-test every store's download queue and the game launch/exit lifecycle: a clean textual merge alone does not establish compatibility. Keep this fork's application ID and release feed separate from upstream.

Merged [GameNative 1.4.2](https://github.com/utkarshdalal/GameNative/commit/23668e641d0e938b20eebbb056678c0da32d30fd) from the original base `c78519cd9ab25f48f42b1528bd9b027f5c468403`, with workflows inspired by [SFF](https://github.com/drappula/SFF). Existing GPL licensing and upstream attribution are retained.

---

<div align="center">

# GameNative

**Play the PC games you already own — from Steam, Epic and GOG — on your Android device, with cloud saves.**

<a href="https://trendshift.io/repositories/14497" target="_blank"><img src="https://trendshift.io/api/badge/repositories/14497" alt="utkarshdalal%2FGameNative | Trendshift" style="width: 250px; height: 55px;" width="250" height="55"/></a>

<a href="https://www.star-history.com/utkarshdalal/gamenative">
 <picture>
  <source media="(prefers-color-scheme: dark)" srcset="https://api.star-history.com/badge?repo=utkarshdalal/GameNative&theme=dark" />
  <source media="(prefers-color-scheme: light)" srcset="https://api.star-history.com/badge?repo=utkarshdalal/GameNative" />
  <img alt="Star History Rank" src="https://api.star-history.com/badge?repo=utkarshdalal/GameNative" />
 </picture>
</a>

[![GitHub Release](https://img.shields.io/github/v/release/utkarshdalal/GameNative?style=flat-square&logo=github&label=latest)](https://github.com/utkarshdalal/GameNative/releases/latest)
[![GitHub stars](https://img.shields.io/github/stars/utkarshdalal/GameNative?style=flat-square&logo=github&color=ffd700)](https://github.com/utkarshdalal/GameNative/stargazers)
[![Discord](https://img.shields.io/badge/dynamic/json?url=https%3A%2F%2Fdiscord.com%2Fapi%2Fv9%2Finvites%2F2hKv4VfZfE%3Fwith_counts%3Dtrue&query=%24.approximate_member_count&style=flat-square&logo=discord&logoColor=white&label=discord&color=5865F2&suffix=%20members)](https://discord.gg/2hKv4VfZfE)
[![License](https://img.shields.io/badge/license-GPL%203.0-blue?style=flat-square)](https://github.com/utkarshdalal/GameNative/blob/master/LICENSE)
[![Membership](https://img.shields.io/badge/ko--fi-membership-FF5E5B?style=flat-square&logo=ko-fi&logoColor=white)](https://ko-fi.com/gamenative)

[**Download**](https://github.com/utkarshdalal/GameNative/releases/download/v1.4.3/gamenative-v1.4.3.apk) · [**Discord**](https://discord.gg/2hKv4VfZfE) · [**Become a member**](https://ko-fi.com/gamenative)

<video src="https://github.com/user-attachments/assets/95b5397b-908a-44ef-a10a-dac7723580b0" autoplay loop muted playsinline width="100%"></video>

</div>

---

GameNative lets you run the PC games in your Steam, Epic and GOG libraries directly on Android — no streaming required. Your saves sync to the cloud, so you can stop on your PC and keep going on your phone.

It's still early. Not every game runs yet, and some need tweaking to play well, but the community is constantly finding and sharing configs that work — and these get applied automatically. You can see if anyone has tried running your game successfully at https://gamenative.app/compatibility.

## What you get

- Play games you actually own on Steam, Epic, GOG and Amazon
- Cloud saves that carry over between your PC and your phone
- Automatically applied known configs, so many games just work out of the box with no tweaking required
- Controller and touch support, with a custom control editor and on-screen HUD
- Steam DLC, workshop and branch support
- Active support over Discord if you need help getting a game running
- Optimize: games tuned to your device (members)
- AI help that finds and fixes what's stopping a game from running (members)

## Demo

[TechDweeb](https://www.youtube.com/@TechDweeb) walks through setting up GameNative on an Android handheld in a couple of minutes:

<div align="center">

<a href="https://youtu.be/QqIChmAu2_A?si=Ha6xzTQXZA2H8HUN&t=53" target="_blank"><img src="https://github.com/user-attachments/assets/6957e3a1-34ac-41f5-b558-0f1868dbf3d4" alt="Youtube Video" /></a>

</div>

## How to use

1. Download the latest release [here](https://downloads.gamenative.app/releases/1.4.3/gamenative-v1.4.3.apk)
2. Install the APK on your Android device
3. Log in to your Steam account
4. Install your game
5. Hit play and enjoy

## Support

The fastest way to get help is the [Discord server](https://discord.gg/2hKv4VfZfE) — we're 35k+ strong and someone's usually around.

Please **don't** open issues on GitHub; they're closed automatically. Bring it to Discord instead.

[**Become a member**](https://ko-fi.com/gamenative) to get Optimize, AI help and early access builds.

Questions about paid features, or tuning games yourself? See the [FAQ](FAQ.md).

## Contributing

Want to help out? Message us to get into the **#development** channel on [Discord](https://discord.gg/2hKv4VfZfE), or open a thread there. Things we're currently looking for help with live on our [Trello board](https://trello.com/b/vGRkFoAM/open-source-board).

### Fix a game that doesn't work

Every night we publish the list of games that don't run in GameNative, built from real usage data, at [GameNative/gamenative-compat](https://github.com/GameNative/gamenative-compat). Each broken game has [an open issue](https://github.com/GameNative/gamenative-compat/issues?q=is%3Aopen+label%3Adoes-not-work) with the numbers behind it: how many players hit it, what they report, whether the game window ever renders.

If you want to take one on:

1. Pick a game from the list and open its issue. Check the comments to see whether someone is already on it, then leave a comment saying you are taking it.
2. Work out why it fails. Most fixes land in this repo, in [proton-wine](https://github.com/GameNative/proton-wine), in [FEX](https://github.com/GameNative/FEX), in the GPU driver wrappers or in the per-game config.
3. Open a pull request in the right repo, then comment on the game's issue with a link to it. Once the fix ships and players start getting the game to run, the issue closes itself.

Own a broken game and want to donate a key so someone can fix it? Email [support@gamenative.app](mailto:support@gamenative.app).

### Building

Most of the time you don't need this — if you just want to play, grab the release above. This is for contributors.

1. After cloning, fetch the submodules (the vendored leveldb and snappy-java are built from them):
   ```sh
   git submodule update --init --recursive
   ```
2. Build it like any normal Android Studio project. Ask on Discord if you get stuck.
3. **SteamGridDB API key (optional):** to pull game artwork for custom games, add your key to `local.properties`:
   ```properties
   STEAMGRIDDB_API_KEY=your_api_key_here
   ```
   You can get one from your [SteamGridDB preferences](https://www.steamgriddb.com/profile/preferences). Without it everything still works — it just won't fetch images.

## Analytics & privacy

GameNative uses [PostHog](https://posthog.com) for anonymous analytics. No personal information is ever collected — no names, emails, IPs or device identifiers.

**Always collected**, to improve game compatibility:
- Game launch, close and exit events (game name, store, session length, average FPS, container config)
- Game install, cancel and uninstall events

This is how we figure out which games work, how well they run, and which configs to apply automatically for the next person. It can't identify you.

**Optional**, and switchable under *Settings → Info → Usage Analytics*:
- Feature usage (on-screen keyboard, controller, HUD, control editor)
- Login success/failure events
- Recommendation interactions
- App lifecycle events (foreground/background)
- Cloud sync events

The full [Privacy Policy](PrivacyPolicy/README.md) has the details.

## Sponsors

GameNative is sponsored by [CodeRabbit](https://coderabbit.link/gnative).

[![Star History Chart](https://star-history.dera.page/svg?repos=utkarshdalal/GameNative&type=Date&theme=dark)](https://star-history.dera.page/#utkarshdalal/GameNative&Date)

## License

[GPL 3.0](https://github.com/utkarshdalal/GameNative/blob/master/LICENSE).

See [THIRD_PARTY_NOTICES](THIRD_PARTY_NOTICES) for attributions, copyleft source offers, and notices about third-party and proprietary components bundled with the app.

---

**Disclaimer:** This software is meant for playing games that you legally own. Don't use it for piracy or anything else illegal. The maintainer takes no responsibility for misuse.
