# GameNative-Ex maintenance

The [workflow](../.github/workflows/ex.yml) runs on master pushes, manual dispatch and a six-hour schedule at minute 23 UTC. The schedule fetches GameNative master. If the fork already contains the upstream commit, it skips the build. A merge conflict or a workflow change stops the sync for review. Check the Actions summary for paths.

A clean merge is pushed to a temporary `ex-sync-<run id>` branch. The workflow builds that exact revision, runs Rust tests and selected Android JVM tests, and builds the modern release APK with fresh native libraries. Only a passing candidate can advance master. A concurrent change to master stops promotion. A failed candidate stays available for inspection. Resolve failed merges on a local integration branch and validate before publishing.

## Signing and distribution

The build job never receives the production key. Its artifact is for testing only. The isolated publish job runs only when the repository variable `EX_RELEASES` is `enabled`. It expects these encrypted GitHub Actions secrets.

| Secret | Contents |
| --- | --- |
| EX_KEYSTORE | Base64 of a dedicated Android signing keystore |
| EX_ALIAS | Signing entry alias |
| EX_PASSWORD | Shared keystore and private-key password |

Back up the key and password separately from GitHub. Keep the same certificate for all updates to an existing installation. Never commit signing material. Disable publishing by clearing the repository variable.

Passing master builds and automatic syncs publish prereleases when enabled. To publish a stable build, run **GameNative-Ex** on master and select **Publish this revision as a stable release**. Version codes are 10000 plus the workflow run number. Keep that sequence increasing. The release contains the signed modern APK and SHA-256 checksum. Use `apksigner verify --print-certs GameNative-Ex.apk` to compare its certificate with the known release certificate.

No CI check replaces device testing. Before a stable release, verify upgrade installation, launch and exit, gamepad input, per-store downloads, pause and resume, verification, manual exports and restore behavior.

