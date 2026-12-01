# APK Verification Report — startup crash-loop recovery (v1.26.3)

Generated: 2026-12-01 18:25:00 UTC
File: dist/apk/mobile-harness-online-1.26.3-signing-2026-12-01.apk
Size: 111872399 bytes
SHA-256: 5f67f07108d3e5d196edaccbb2481f0c287a4660056ac9bd5e98ef653af1c3e1
Release: https://github.com/Konprostart/mobile-harness-code/releases/tag/v1.26.3
Source: commit f696835 (tag v1.26.3)
CI: run 46711715390 built, tested, linted and published the unsigned APK; the
    signed build below replaced that asset. The digest GitHub reports for the
    published asset is sha256:5f67f07108d3e5d196edaccbb2481f0c287a4660056ac9bd5e98ef653af1c3e1,
    which matches the SHA-256 above.

## Identity
```
package: name='com.mobileharness.code' versionCode='66' versionName='1.26.3' platformBuildVersionName='16' platformBuildVersionCode='36' compileSdkVersion='36' compileSdkVersionCodename='16'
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
an existing v1.26.2 install (package unchanged, versionCode increased 65 → 66).

Scheme coverage is reported by `apksigner verify --min-sdk-version 21`: all three
schemes are present. Without that flag apksigner derives minSdk 28 from the
manifest and stops reporting v1/v2 as unnecessary, which is why earlier reports
under-stated the coverage. `META-INF/MANIFEST.MF`, `META-INF/CERT.SF` and
`META-INF/CERT.RSA` are physically present in the archive.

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
CrashGuard, CrashGuardPolicy, CrashGuardState, RecoveryScreen
```
New string resources `recovery_title`, `recovery_body`, `recovery_data_safe`,
`recovery_try_again`, `recovery_safe_mode`, `recovery_safe_mode_help`,
`recovery_details_show`, `recovery_details_hide`, `recovery_details_title`,
`recovery_copy_details`, `recovery_copied`, `recovery_no_details`,
`recovery_history_title`, `recovery_history_entry`, `recovery_evidence_crashes`,
`recovery_evidence_launches` and `recovery_safe_mode_active` are present in
resources.arsc and translated in ar, el, es, hi, ru and zh.

## Safety properties verified by tests

- `CrashGuardPolicyTest` (17 tests): crash-loop threshold, launch threshold,
  window expiry, graceful-stop exemption, process-restart and reboot handling,
  corrupt guard state, healthy reset, usable-stage gate.
- `RecoverySafetyGuardsTest` (6 tests): the recovery screen does not reference
  MainViewModel, CrashGuard deletes no user data, crash history is never cleared
  from recovery, the activity does not construct the view model in recovery mode,
  and a single crash handler feeds both consumers.

## Publication

Released as `mobile-harness-online.apk` on GitHub Release v1.26.3.
The asset published in the release is byte-for-byte the local signed build and
both SHA-256 values are
`5f67f07108d3e5d196edaccbb2481f0c287a4660056ac9bd5e98ef653af1c3e1`.
