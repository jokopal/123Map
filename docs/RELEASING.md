# Releasing 123Map

Releases are published on GitHub Releases. Installed apps check `releases/latest` once a day (Settings → Check for updates) and offer the APK when its tag is newer than their version.

## One-time setup: the release key

The release key signs every update. **If it is lost, installed apps can no longer be updated.** Keep two backups of both the keystore and its passwords, somewhere other than this PC.

- `keystore/123map-release.jks`: the key. It is git-ignored.
- `keystore.properties` in the repository root: the passwords. It is git-ignored too.

```properties
storeFile=keystore/123map-release.jks
storePassword=…
keyAlias=123map
keyPassword=…
```

Without `keystore.properties`, `assembleRelease` still works but produces an unsigned APK.

## Cutting a release

1. Bump `versionCode` and `versionName` in `app/build.gradle.kts`. The code is `major*10000 + minor*100 + patch`, so 1.2.3 becomes 10203.
2. Add the version to `CHANGELOG.md`.
3. Build and test:
   ```powershell
   docker compose -p 123map run --rm build ./gradlew test lint assembleDebug assembleRelease
   ```
4. Copy `app/build/outputs/apk/release/app-release.apk` to `release/123Map-<version>.apk`.
5. Commit, tag and publish:
   ```powershell
   git tag v<version>; git push origin main --tags
   gh release create v<version> release/123Map-<version>.apk --title "123Map <version>" --notes-file <notes.md>
   ```
   The APK name must end in `.apk`, because that is the file the app downloads. The tag must be `v` plus the versionName.
