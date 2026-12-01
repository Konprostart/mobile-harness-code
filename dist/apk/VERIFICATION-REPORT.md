# APK Verification Report — device load guards (v1.26.2)

Generated: 2026-12-01 15:22:00 UTC
File: dist/apk/mobile-harness-online-1.26.2-signing-2026-12-01.apk
Size: 111813374 bytes
SHA-256: 50b0e39d4056b6eae552c9bf395cdce0406aabf0ad058326042e74900c291231
Release: https://github.com/Konprostart/mobile-harness-code/releases/tag/v1.26.2
Source: commit a6acc13 (tag v1.26.2)
CI: run 46674287922 built, tested, linted and published the unsigned APK; the
    signed build below replaced that asset. The published asset digest matches
    the SHA-256 above.

## Identity
```
package: name='com.mobileharness.code' versionCode='65' versionName='1.26.2' platformBuildVersionName='16' platformBuildVersionCode='36' compileSdkVersion='36' compileSdkVersionCodename='16'
minSdkVersion:'28'
```

## Signature
```
Signer #1 certificate DN: CN=Mobile Harness Code, OU=Mobile, O=Konprostart, L=Internet, C=US
Signer #1 certificate SHA-256 digest: f72043e45e10a2974925e38569d4b09db176dee4caf156eb98e90ff930a5750f
```
Same release certificate as every previous release; upgrades install in place.

Scheme coverage: v3 (APK Signature Scheme v3) verified. v1/v2 are not emitted by
AGP for minSdk 28 — v3 alone covers the supported installers.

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
AgentProcessGate, AgentProcessLimiter, RuntimeAdmission,
DeviceLoadGuard, WakeLockBudget
```
New string resources `an_build_device_blocked` and
`rt_exec_wake_budget_exhausted` are present in resources.arsc and translated in
ar, el, es, hi, ru and zh.

## Publication

Released as `mobile-harness-online.apk` on GitHub Release v1.26.2.
The asset downloaded from the release was compared byte for byte with the local
signed build and both SHA-256 values are
`50b0e39d4056b6eae552c9bf395cdce0406aabf0ad058326042e74900c291231`.
