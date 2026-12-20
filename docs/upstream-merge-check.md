# GameNative-Ex upstream merge preview

The pre-merge snapshot was based on GameNative `c78519cd9ab25f48f42b1528bd9b027f5c468403`. The preview used [master at 23668e64](https://github.com/utkarshdalal/GameNative/commit/23668e641d0e938b20eebbb056678c0da32d30fd) for both runs. The subsequent full merge in `2ad37d6b` resolved these 19 regions plus one Java conflict in `BionicProgramLauncherComponent.java` outside the original preview. Refer to the [Actions runs](https://github.com/Arc293/GameNative-Ex/actions) for post-merge validation.

Each run used Git's three-way file merge on the same 47 locally modified upstream paths covering Kotlin, Gradle scripts, the Android manifest, localized strings, the Rust downloader and its build script. Counts are text conflict regions. This check excludes repository-level renames, new-file collisions, submodules and binary assets. An automatic text merge can still introduce incompatible APIs.

| File | Before | After |
| --- | ---: | ---: |
| MainViewModel.kt | 5 | 5 |
| GameDownloadService.kt | 5 | 3 |
| PluviaMain.kt | 3 | 2 |
| XServerScreen.kt | 2 | 2 |
| depot_writer.rs | 2 | 1 |
| DownloadsViewModel.kt | 1 | 1 |
| GOGService.kt | 1 | 1 |
| HomeScreen.kt | 1 | 1 |
| IntentLaunchManager.kt | 1 | 1 |
| SteamAppScreen.kt | 1 | 1 |
| SteamService.kt | 1 | 1 |
| LibraryViewModel.kt | 2 | 0 |
| PluviaApp.kt | 1 | 0 |
| PluviaScreen.kt | 1 | 0 |
| PrefManager.kt | 1 | 0 |
| depot_downloader.rs | 1 | 0 |
| app/build.gradle.kts | 1 | 0 |
| **Total** | **30** | **19** |

## Integration review

- Check both ordinary and argument-based launches. Preserve runtime lease release on cancellation, failure, exit and cloud-sync errors.
- Check upstream DLC-only queue requests against the Ex queue, including retries, cancellation, and the shared limit for manual jobs.
- Review the symlink replacement conflict in `depot_writer.rs` for dangling links, parent containment and existing directories. Run the Rust tests on a case-sensitive filesystem.
- Verify offline navigation, opening a game from the Ex catalog, and old and new launch shortcuts.

## Code boundaries

The feature package is `app.gamenative.ex`. The library and launch hooks live in `ExLibrary.kt` and `ExLaunch.kt`. The download service delegates scheduling to `ExDownloadQueue.kt` and manual depot work to `ExManualDownloads.kt`. Native path rules, manifest validation and their tests live under `app/src/main/cpp/gn-download/rust/src/store_dl/steam/ex/`.

Keep the existing Android application ID, storage paths, preference keys, keystore alias, installation fallback directory and ownership marker compatible across upgrades. New shortcuts use `gamenative-ex://run`. The old URI scheme is accepted for existing shortcuts.

## Pre-merge validation

The Kotlin parser accepted 1,135 files. All 15 standalone DownloadQueueSlots and DownloadWorkerBudget tests passed. The manifest and localized string XML parsed, with all 30 application and login labels set to GameNative-Ex. Full Android compilation, device tests and Rust tests remain unverified.
