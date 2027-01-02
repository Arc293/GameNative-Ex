# GameNative-Ex maintenance

The [workflow](../.github/workflows/ex.yml) runs on master pushes, manual dispatch and a six-hour schedule at minute 23 UTC. The schedule fetches GameNative master. If the fork already contains the upstream commit, it skips the build. A merge conflict or a workflow change stops the sync for review. Check the Actions summary for paths.

A clean merge is pushed to a temporary `ex-sync-<run id>` branch. The workflow builds that exact revision, runs Rust tests and selected Android JVM tests, and builds the full-featured legacy release APK with fresh native libraries. Only a passing candidate can advance master. A concurrent change to master stops promotion. A failed candidate stays available for inspection. Resolve failed merges on a local integration branch and validate before publishing.

## Version numbers

The workflow reads GameNative's `versionName` from the exact checkout being built. The [version script](../tools/ex-version.mjs) counts published GitHub releases for that upstream version. Drafts, failed builds and scheduled checks with no changes do not advance either counter.

| Event | Version |
| --- | --- |
| First stable on GameNative 1.4.2 | `1.4.2-ex.1` |
| Next two prereleases | `1.4.2-ex.2-beta.1`, `1.4.2-ex.2-beta.2` |
| Next stable | `1.4.2-ex.2` |
| First beta on GameNative 1.4.3 | `1.4.3-ex.1-beta.1` |
| First stable on GameNative 1.4.3 | `1.4.3-ex.1` |

The first tested stable APK keeps its original `ex-5` release URL and embedded Android version `1.4.2-ex.5`. The tag `1.4.2-ex.1` identifies that same commit. Starting with the next beta, the GitHub tag and Android version name match. Local builds default to `-ex.dev`.

Use the stable workflow input to build a stable version from the tested master revision. Changing only a beta's GitHub label would leave its Android version and tag marked as beta. For automated checks run `node --test tools/ex-version.test.mjs`.

## Signing and distribution

The build job never receives the production key. Its artifact is for testing only. The isolated publish job runs only when the repository variable `EX_RELEASES` is `enabled`. It expects these encrypted GitHub Actions secrets.

| Secret | Contents |
| --- | --- |
| EX_KEYSTORE | Base64 of a dedicated Android signing keystore |
| EX_ALIAS | Signing entry alias |
| EX_PASSWORD | Shared keystore and private-key password |

Back up the key and password separately from GitHub. Keep the same certificate for all updates to an existing installation. Never commit signing material. Disable publishing by clearing the repository variable.

Passing master builds and automatic syncs publish prereleases when enabled. To publish a stable build, run **GameNative-Ex** on master and select **Publish this revision as a stable release**. Version codes are 10000 plus the workflow run number. Keep that sequence increasing. The release contains the signed standard (legacy) APK and SHA-256 checksum. Use `apksigner verify --print-certs GameNative-Ex.apk` to compare its certificate with the known release certificate.

Pull requests against master run build and validation without signing, promoting or publishing. The standard APK uses the upstream legacy flavor (target SDK 28), with the existing Ex application ID, certificate and monotonic version code. An update from an older modern Ex build may request external-storage permission; no uninstall or clearing of app data is intended.

No CI check replaces device testing. Before a stable release, verify upgrade installation, launch and exit, gamepad input, per-store downloads, pause and resume, verification, manual exports and restore behavior.

