# APK Verification Report — Antigravity CLI 1.5.20 and the sign-in fix (v1.26.5)

Generated: 2026-12-02 04:55:00 UTC
File: dist/apk/mobile-harness-online-1.26.5-signing-2026-12-01.apk
Size: 111891862 bytes
SHA-256: c3ab7400721c774cc29c046012c90b9c6bb188f9da0560cbcfb3ff32a8b2c6d0
Release: https://github.com/Konprostart/mobile-harness-code/releases/tag/v1.26.5
Source: commit 8541ee5 (tag v1.26.5)
CI: run 46756092157 built, tested and linted main; run 46810656479 built, tested,
    linted and published the unsigned APK for the tag; the signed build below
    replaced that asset. The digest GitHub reports for the published asset is
    sha256:c3ab7400721c774cc29c046012c90b9c6bb188f9da0560cbcfb3ff32a8b2c6d0,
    which matches the SHA-256 above.

## Identity
```
package: name='com.mobileharness.code' versionCode='68' versionName='1.26.5' platformBuildVersionName='16' platformBuildVersionCode='36' compileSdkVersion='36' compileSdkVersionCodename='16'
minSdkVersion:'28'
targetSdkVersion:'28'
```

## Signature
```
Verifies
Verified using v1 scheme (JAR signing): true
Verified using v2 scheme (APK Signature Scheme v2): true
Verified using v3 scheme (APK Signature Scheme v3): true
Signer #1 certificate DN: CN=Mobile Harness Code, OU=Mobile, O=Konprostart, L=Internet, C=US
Signer #1 certificate SHA-256 digest: f72043e45e10a2974925e38569d4b09db176dee4caf156eb98e90ff930a5750f
```
Same release certificate as every previous release; upgrades install in place over
an existing v1.26.4 install (package unchanged, versionCode increased 67 → 68).

Scheme coverage is reported by `apksigner verify --min-sdk-version 21`: all three
schemes are present. Without that flag apksigner derives minSdk 28 from the
manifest and stops reporting v1/v2 as unnecessary. `META-INF/MANIFEST.MF`,
`META-INF/CERT.SF` and `META-INF/CERT.RSA` are physically present in the archive.

## ZIP alignment (16 KiB pages)
```
Verification successful
```

## ZIP integrity
```
No errors detected
```

## Native libraries (arm64-v8a, AArch64 ELF)
```
lib/arm64-v8a/libandroid-shmem.so              15752
lib/arm64-v8a/libandroidx.graphics.path.so     10096
lib/arm64-v8a/libpocketspawn.so                 8712
lib/arm64-v8a/libproot.so                     232632
lib/arm64-v8a/libprootloader.so                18120
lib/arm64-v8a/libtalloc.so                     38024
lib/arm64-v8a/libzstd-jni-1.5.7-12.so         628680
```
The C sources in app/src/main/cpp are unchanged in this release. This build was
produced on an aarch64 host where the installed NDK cannot run its x86_64 host
tools, so it packaged the five project libraries through the supported
`-PmhPrebuiltJni=true` path from prebuilt-jni/; their digests are identical to
the libraries in the v1.26.1 signed release, which CI compiled from these same
sources. libzstd-jni is the third-party Maven AAR and differs from v1.26.1 only
in ELF section-name ordering (identical code and data).

## Antigravity CLI release pin

The upgrade target is a single immutable release, not a "latest" lookup:

```
version   1.5.20
url       https://storage.googleapis.com/antigravity-public/antigravity-cli/1.5.20-6722198040346624/linux-arm/cli_linux_arm64.tar.gz
size      94461381 bytes
sha512    03b1ead36217ab57eb10ab7ddeb2957133da12011b8b579786419a35c51a94757a66240af2cbd0e6de20a29020f9c8447d46baf8e812330f3f351e247f3755df
```
The downloaded archive was fetched during this pass and its size and SHA-512 were
verified against these constants before the build. It is an AArch64 ELF, so the
package really is the linux-arm64 build the constants claim.

Offline installation is unchanged and was re-verified: the bundled
`runtime/pocketdev-agy-arm64-2026.09.1.tar.zst` is present in the published APK
at 41870025 bytes with SHA-256
`a659ab9188956fc4721ca86fb21b5118e0e489f47a5e02ae6b4f2fb423659d78`, exactly the
`AGY_BUNDLE` constant. The bundle contains 1.1.27 and now records that version in
the marker, so an offline install is offered the 1.5.20 upgrade instead of hiding
it behind a newer marker.

## Changes from this pass present in dex
```
AGY_MINIMUM_VERSION, AGY_RELEASE_URL
isSignedInScreen, latestLicensePrompt, antigravitySignInCheck,
extractGoogleOAuthUrl, AntigravitySignInCheck, awaitCredentialSettled,
refreshAntigravityModels, clearAntigravityModelCache
```
Present in resources.arsc: `md_reason_antigravity_ineligible`,
`rt_agy_account_ineligible`, `rt_agy_selecting_license`.

## Permission surface

No manifest change in this release, and no new permission. The upgrade path only
downloads over HTTPS from the pinned URL and installs inside the guest rootfs.
`ACCESS_WIFI_STATE`, `CHANGE_WIFI_STATE`, `ACCESS_FINE_LOCATION` and
`NEARBY_WIFI_DEVICES` remain absent, as pinned by the Wi-Fi lock tests.

## Safety properties verified by tests

- `AntigravityCliUpdateTest` (16 tests): the pinned release is the documented
  one, installs below it are flagged and anything equal or newer is not, the
  version comparison is numeric rather than lexical (so `1.5.9` is older than
  `1.5.20`), an unknown or blank installed version is treated as below the floor,
  the license picker is detected and is not mistaken for a finished sign-in, the
  most recent license prompt wins, a main screen with no picker still finishes
  the sign-in, a genuine missing sign-in still asks for Google sign-in, an
  ineligible account is never reported as signed in and gets its own
  explanation, a network failure is never reported as a missing sign-in, and a
  quota or unknown model error is not hidden behind a stale auth line in the log
  tail.
- `AntigravityUpdateWiringTest` (12 tests): the upgrade is pinned to the verified
  ARM64 release and the download is checked with SHA-512, a below-minimum install
  is always offered the pinned release without a network check, upgrades are
  serialised so two paths cannot stage the same binary, the staged binary must
  report the exact requested version, the offline bundle is still installed and
  still referenced and records the version it really contains, the model list is
  cached, restored, refreshed after a successful upgrade, and dropped on sign-out
  and on account change, and signing out no longer wipes the account on a stale
  auth line.
- The full suite passes: 226 classes, 1808 tests, 0 failures, 0 errors, 1
  pre-existing skip.
- `lintOnlineRelease` passes locally and in CI.

## Publication

Released as `mobile-harness-online.apk` on GitHub Release v1.26.5.
The asset published in the release is byte-for-byte the local signed build and
both SHA-256 values are
`c3ab7400721c774cc29c046012c90b9c6bb188f9da0560cbcfb3ff32a8b2c6d0`.
