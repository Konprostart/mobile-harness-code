# APK Verification Report — Signing Key Vault / Cloud Backup

Generated: 2026-11-30 21:16:56 UTC
File: dist/apk/mobile-harness-online-1.26.1-signing-vault.apk
Size: 111751712 bytes
SHA-256: 2961f29b9ee6e27ccf11a830860cf3133ad8b8d834ffa539f93a2f9d2d45616d

## Identity
```
package: name='com.mobileharness.code' versionCode='64' versionName='1.26.1' platformBuildVersionName='16' platformBuildVersionCode='36' compileSdkVersion='36' compileSdkVersionCodename='16'
minSdkVersion:'28'
```

## Signature
```
Result: Verifies
Signer #1 certificate DN: CN=Mobile Harness Code, OU=Mobile, O=Konprostart, L=Internet, C=US
Signer #1 certificate SHA-256 digest: f72043e45e10a2974925e38569d4b09db176dee4caf156eb98e90ff930a5750f
```
Scheme coverage:
```
v1 (SDK 21-23): 1
v2 (SDK 24-27): 1
v3 (SDK 28-35): 1
```

## ZIP alignment (16 KiB pages)
```
Verification successful
```

## ZIP integrity
```
No errors detected in compressed data of mobile-harness-online-1.26.1-signing-vault.apk.
```

## Native libraries (arm64-v8a, AArch64 ELF, built from source on CI)
```
lib/arm64-v8a/libandroid-shmem.so        15752
lib/arm64-v8a/libandroidx.graphics.path.so 10096
lib/arm64-v8a/libpocketspawn.so          8712
lib/arm64-v8a/libproot.so                232632
lib/arm64-v8a/libprootloader.so          18120
lib/arm64-v8a/libtalloc.so               38024
lib/arm64-v8a/libzstd-jni-1.5.7-12.so    628680
```

## Change markers present in dex (absent in previous v1.26.1 APK)
```
ReleaseKeystorePlacement, KeystorePlacement, SigningErrorText,
ReleaseKeystoreStaging, ReleaseWorkspaceGuard, backupErrorText, reimportKeystore
```
