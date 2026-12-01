# APK Verification Report — Wi-Fi lock during runtime tasks (v1.26.4)

Generated: 2026-12-01 20:20:00 UTC
File: dist/apk/mobile-harness-online-1.26.4-signing-2026-12-01.apk
Size: 111877721 bytes
SHA-256: ac4fd678b495decd6f0934ec013cee895568ff7e0f9b2cbaf04bd4c7af1931e5
Release: https://github.com/Konprostart/mobile-harness-code/releases/tag/v1.26.4
Source: commit 8a02d99 (tag v1.26.4)
CI: run 46731494483 built, tested and linted main; run 46733395868 built, tested,
    linted and published the unsigned APK for the tag; the signed build below
    replaced that asset. The digest GitHub reports for the published asset is
    sha256:ac4fd678b495decd6f0934ec013cee895568ff7e0f9b2cbaf04bd4c7af1931e5,
    which matches the SHA-256 above.

## Identity
```
package: name='com.mobileharness.code' versionCode='67' versionName='1.26.4' platformBuildVersionName='16' platformBuildVersionCode='36' compileSdkVersion='36' compileSdkVersionCodename='16'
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
an existing v1.26.3 install (package unchanged, versionCode increased 66 → 67).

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

## Changes from this pass present in dex
```
WifiLockGuard, WifiLockGuard$Result, WifiLockPolicy, WifiLockMode,
acquirePlatformWifiLock, releasePlatformWifiLock
```

## Permission surface

No manifest change in this release. Holding a Wi-Fi lock
(`WifiManager.createWifiLock`) requires only `android.permission.WAKE_LOCK`,
which the CPU wake lock already declared. `ACCESS_WIFI_STATE`,
`CHANGE_WIFI_STATE`, `ACCESS_FINE_LOCATION` and `NEARBY_WIFI_DEVICES` are
deliberately absent: the feature never reads or changes Wi-Fi state, it only
asks the platform to keep the radio powered. `WifiLockWiringTest` pins this.

## Safety properties verified by tests

- `WifiLockGuardTest` (17 tests): acquisition on task start, idempotent second
  acquire, release, double release, release without acquire, missing radio,
  refused lock, throwing platform calls, release that throws, task cancellation
  followed by re-acquisition, refusal retried by the next task, three full task
  cycles, and the mode chosen for API 28 versus API 29+ (checked against the
  values the platform declares: 1, 3 and 4).
- `WifiLockWiringTest` (15 tests): exactly one acquisition site, no acquire or
  release on progress updates, no release on a stop request, release on
  complete/failure, cancellation, service destruction and CPU budget exhaustion,
  reference counting disabled, mode taken from the per-SDK policy, platform
  failures contained, and the CPU wake-lock budget left intact.

## Publication

Released as `mobile-harness-online.apk` on GitHub Release v1.26.4.
The asset published in the release is byte-for-byte the local signed build and
both SHA-256 values are
`ac4fd678b495decd6f0934ec013cee895568ff7e0f9b2cbaf04bd4c7af1931e5`.
