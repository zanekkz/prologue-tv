# Releasing PROLOGUE

Use the latest GitHub Release for in-app updates. Reserve odd patch numbers for urgent fixes and use even patch numbers for regular releases.

## Prepare the tag

1. For the first public release use `1.0.0` and `versionCode 20`. For later releases, set the release name and a higher `versionCode` in `app/build.gradle`. The application ID stays `dev.prologue`. Review the [third-party inventory](third-party.md) against the exact build and confirm all release blockers are resolved.
2. Commit the corresponding source, build scripts, notices and licenses. Create a local tag named `v<VERSION>` on that commit. Use a clean checkout with JDK 17, the Android SDK, Python 3.11 or newer, ZIP command-line tools, and an SDK configured through `ANDROID_HOME`. The build uses an extracted copy of the tag.
3. Load these environment variables from the maintainer's private signing configuration. Pass only the certificate fingerprint to the command. Keep keystore material outside the repository.

   - `PROLOGUE_RELEASE_KEYSTORE`, absolute path to the approved distribution keystore
   - `PROLOGUE_RELEASE_STORE_PASSWORD`
   - `PROLOGUE_RELEASE_KEY_ALIAS`
   - `PROLOGUE_RELEASE_KEY_PASSWORD`

   If there is no existing distribution key, create a dedicated key locally with
   Android Studio's signing wizard or JDK 17's `keytool`. Use an RSA 3072-bit key,
   the `prologue-release` alias, and a validity of at least 25 years. Save the
   keystore outside every Git checkout, use a unique password, and make encrypted
   backups. The certificate subject is visible in the APK. A project name is
   sufficient. With PKCS#12, pass the same password for the store and key
   environment variables. Use a fingerprint from the certificate as the
   `CERT_SHA256` argument. Never pass the private key or passwords in chat.

   Use the same approved distribution signing key for later updates. Debug-signed builds belong on test devices. A device already running a differently signed APK needs a separate migration or reinstall. Back up recoverable settings and history before reinstalling.

4. Generate the local release materials with the existing update manifest generator.

   ```sh
   tools/prepare-release.sh VERSION VERSION_CODE CERT_SHA256 \
     "$ANDROID_HOME/build-tools/36.0.0" /path/to/release-notes.txt
   ```

   The script requires a clean tagged checkout, builds both ABI APKs, verifies the certificate and APK metadata via `tools/update-manifest.py`, and writes the APKs, checksums, manifest, license materials and tagged corresponding-source archive under `build/distribution/`. It does not contact a release service.

## Publish and verify

Upload both signed APKs, the corresponding source and license archives, SHA256SUMS.txt and updates.json to the matching GitHub Release. Check the package, certificate, version and file digests before making it Latest.

Verify anonymous access to https://github.com/zanekkz/prologue-tv/releases/latest/download/updates.json and check both downloads against the manifest.
