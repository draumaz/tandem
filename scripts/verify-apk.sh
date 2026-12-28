#!/usr/bin/env bash
# Used by the local release build and by the isolated GitHub runner.
set -euo pipefail
apk=${1:?Expected an APK path}
tag=${2:?Expected a version tag}
cert=3832d7ed3219fd3059874ad1ca465a693d2e8394fe9bd82762c4e67d4a3f2f5b
sdk=${ANDROID_HOME:-${ANDROID_SDK_ROOT:?Set ANDROID_HOME}}
tools=$(find -L "$sdk/build-tools" -mindepth 1 -maxdepth 1 -type d -name '[0-9]*' | sort -V | tail -1)
version=$(awk '$1 == "versionName" {gsub(/"/, "", $3); print $3}' app/build.gradle.kts)
code=$(awk '$1 == "versionCode" {print $3}' app/build.gradle.kts)
[[ $tag =~ ^v[0-9]+\.[0-9]+\.[0-9]+$ && $tag == "v$version" && $code =~ ^[0-9]+$ ]] ||
    { echo "Tag must match versionName in app/build.gradle.kts" >&2; exit 1; }

signature=$("$tools/apksigner" verify --verbose --print-certs "$apk")
# Build Tools 37 reports "V2 Signer:" where earlier versions report "Signer #1".
grep -qx 'Number of signers: 1' <<< "$signature" || { echo "Expected one signer" >&2; exit 1; }
signers=$(awk '/^(Signer #[0-9]+|V[0-9.]+ Signer:) certificate SHA-256 digest:/ {print $NF}' <<< "$signature" | sort -u)
[[ $signers == "$cert" ]] || { echo "Unexpected signing certificate" >&2; exit 1; }

manifest=$("$tools/aapt2" dump badging "$apk")
[[ $manifest == "package: name='xyz.draumaz.tandem' versionCode='$code' versionName='$version' "* ]] ||
    { echo "Wrong package, version code or version name" >&2; exit 1; }
if grep -q '^application-debuggable' <<< "$manifest"; then
    echo "Refusing a debuggable build" >&2
    exit 1
fi
echo "Verified xyz.draumaz.tandem $version ($code), signer SHA-256 $cert"
