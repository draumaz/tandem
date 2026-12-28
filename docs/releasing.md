# Publishing Tandem

Sign locally with the existing release key. GitHub Actions verifies and publishes the APK without access to the keystore or passwords.

1. Increment `versionCode` and set `versionName` in `app/build.gradle.kts`. Commit and push the release commit to `main`.
2. On a trusted machine, configure the ignored `keystore.properties` with `storeFile` (absolute path), `storePassword`, `keyAlias` and `keyPassword`. Set `ANDROID_HOME` and use JDK 17.
3. Run the following from a clean checkout. Change the tag for each release.

```bash
set -euo pipefail
tag=v1.0.0
apk="tandem-$tag.apk"
test -z "$(git status --porcelain)"
./gradlew --no-configuration-cache :app:testDebugUnitTest :app:lintDebug :app:assembleRelease
mkdir -p dist
cp app/build/outputs/apk/release/app-release.apk "dist/$apk"
scripts/verify-apk.sh "dist/$apk" "$tag"
gh release create "$tag" "dist/$apk" --draft --target "$(git rev-parse HEAD)" \
  --title "Tandem ${tag#v}" --generate-notes
git tag "$tag"
git push origin "refs/tags/$tag"
```

The tag push triggers [Release](../.github/workflows/release.yml). The workflow requires a draft targeting the tagged commit with exactly one APK. It checks the release certificate, package, version name, version code and debug flag, then rechecks the draft and asset digest before publishing.

If verification fails, inspect the run, correct the draft and rerun the failed job. Never replace a published APK or move a published tag. Ship changes as a new version.
