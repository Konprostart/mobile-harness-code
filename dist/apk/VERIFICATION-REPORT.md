# APK Verification Report — security + honesty hardening pass

Generated: 2026-12-01 06:42:33 UTC
File: dist/apk/mobile-harness-online-1.26.1-signing-2026-12-01.apk
Size: 111772192 bytes
SHA-256: 22d296387ce089f200e031ec130f73cb678bb68eb02b4df166c94a8858adc44f
Built by: GitHub Actions run 46588937400 (commit 93c8ab1, ubuntu-latest, NDK 28.2.13676358)

## Identity
```
package: name='com.mobileharness.code' versionCode='64' versionName='1.26.1' platformBuildVersionName='16' platformBuildVersionCode='36' compileSdkVersion='36' compileSdkVersionCodename='16'
minSdkVersion:'28'
```

## Signature
```
Signer #1 certificate DN: CN=Mobile Harness Code, OU=Mobile, O=Konprostart, L=Internet, C=US
Signer #1 certificate SHA-256 digest: f72043e45e10a2974925e38569d4b09db176dee4caf156eb98e90ff930a5750f
```

Scheme coverage verified per SDK range: v1 (21-23) OK, v2 (24-27) OK, v3 (28-36) OK.

## ZIP alignment (16 KiB pages)
```
OK
```

## ZIP integrity
```
No errors detected
```

## Native libraries (arm64-v8a, AArch64 ELF, built from source on CI)
```
lib/arm64-v8a/libandroid-shmem.so              15752
lib/arm64-v8a/libandroidx.graphics.path.so     10096
lib/arm64-v8a/libpocketspawn.so                8712
lib/arm64-v8a/libproot.so                      232632
lib/arm64-v8a/libprootloader.so                18120
lib/arm64-v8a/libtalloc.so                     38024
lib/arm64-v8a/libzstd-jni-1.5.7-12.so          628680
```

## Changes from this pass present in dex
```
ArchivePathGuard, PermissionScope, GromUrlPolicy, UserFacingException,
SigningErrorText, ReleaseKeystoreStaging, ReleaseWorkspaceGuard, KeystorePlacement
```

## Publication

Released as `mobile-harness-online.apk` on GitHub Release v1.26.1.
GitHub's own asset digest matches the SHA-256 above.
