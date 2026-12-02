# APK Verification Report — OpenCode Zen restored (v1.26.9)

Generated: 2026-12-02 15:47:59 UTC
File: dist/apk/mobile-harness-online-1.26.9-signing-2026-12-02.apk
Size: 111947205 bytes
SHA-256: 77a374cfe7861a1a8cba708b9dd49830297588b1e389a6ff8c5b3586e618a890
Release: https://github.com/Konprostart/mobile-harness-code/releases/tag/v1.26.9
Source: commit 701ef85 (tag v1.26.9)
CI: run 46912626583 built, tested and linted main; run 46915400168 built, tested,
    linted and published the unsigned APK for the tag; the signed build below
    replaced that asset. The digest GitHub reports for the published asset is
    sha256:77a374cfe7861a1a8cba708b9dd49830297588b1e389a6ff8c5b3586e618a890,
    which matches the SHA-256 above.

## Identity
```
package: name='com.mobileharness.code' versionCode='72' versionName='1.26.9' platformBuildVersionName='16' platformBuildVersionCode='36' compileSdkVersion='36' compileSdkVersionCodename='16'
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
an existing v1.26.8 install (package unchanged, versionCode increased 71 → 72).

Scheme coverage is reported by `apksigner verify --min-sdk-version 21`: all three
schemes are present. Without that flag apksigner derives minSdk 28 from the
manifest and stops reporting v1/v2 as unnecessary. `META-INF/MANIFEST.MF`,
`META-INF/CERT.SF` and `META-INF/CERT.RSA` are physically present in the archive:

```
    32221  META-INF/CERT.SF
     1361  META-INF/CERT.RSA
    32144  META-INF/MANIFEST.MF
```

## ZIP alignment (16 KiB pages)
```
zipalign -c -P 16 4 → exit 0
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

The bundled offline Antigravity package is unchanged and still present:
`assets/runtime/pocketdev-agy-arm64-2026.09.1.tar.zst`, 41870025 bytes.

## OpenCode Zen surface

One function hid Zen from every picker, and nothing else in the codebase agreed
with it. The provider's wire surface had stayed fully wired the whole time:

```
endpoint     https://opencode.ai/zen/v1        (fixedBaseUrl, fixedProtocol)
protocol     openai-responses
dsh route    opencode-zen  (api: openai-responses)
models       deepseek-v4-flash, gpt-oss-120b, qwen3-coder
key slot     OPENCODE_ZEN (separate from OPENCODE_GO)
```

`providersForAgent()` is what the agent picker and the model picker both build
their provider list from, and its `CLAUDE_CODE` branch carried
`entries.filterNot { it == ProviderKind.OPENCODE_ZEN }` while
`DEEPSEEK_HARNESS_PROVIDERS` omitted Zen entirely. The result was a provider that
`loadProvider()` would migrate away from even when a profile and key existed.

The fix is scoped to visibility and adds nothing to the wire path:

- `DEEPSEEK_HARNESS_PROVIDERS` gains `OPENCODE_ZEN`, so its existing
  `opencode-zen` route becomes selectable again.
- `providersForAgent(CLAUDE_CODE)` returns the full `ProviderKind` list again.
  Zen reaches the CLI through the local format gateway, because Claude Code only
  speaks Anthropic Messages and Zen speaks OpenAI Responses.
- Goose and Antigravity still exclude Zen. Goose's provider registry has no
  channel for a custom Responses base URL or custom headers, and Antigravity
  signs in with a Google account; offering Zen there would only produce a
  provider that always fails.
- `loadProvider()` needed no change: it already restores a stored kind whenever
  the agent offers it, so a saved Zen selection, its model and its key come back
  untouched with no migration and no data loss.

Zen and OpenCode Go remain separate in every dimension — subscription, endpoint,
model ids and key slot — so neither absorbs the other.

## Tests

New: `OpenCodeZenVisibilityTest` (15 tests) pins visibility per agent, separation
from OpenCode Go (endpoint, model, protocol, key id, session header), the pinned
endpoint under stored drift, the model set without Go's ids leaking in, the
distinct dsh route names, the format gateway that makes Zen usable in Claude
Code, saved-profile restoration in `loadProvider`, picker wiring, and the
translated labels in all seven locales.

Updated in place: `DshBridgeTest.AgentProviderPresetTest` previously encoded the
regression itself — `openCodeZenIsNotOfferedForAnyAgent()` asserted that no agent
could see Zen, and the DSH provider count was pinned at 8. It now asserts the
correct contract (Zen offered for DSH and Claude Code, not for Goose or
Antigravity) and the count is 9. No other assertion was weakened.

## Full suite

```
classes=233  tests=1951  failures=0  errors=0  skipped=1
```
1951 tests, up from 1936 in v1.26.8. The 15 new tests are
`OpenCodeZenVisibilityTest`. The single skipped test is pre-existing.
`lintOnlineRelease` passed locally in the same build and in CI (0 errors, 318
pre-existing warnings).

## Reproducing this artifact

```
MH_UPLOAD_STORE_FILE=... MH_UPLOAD_STORE_PASSWORD=... \
MH_UPLOAD_KEY_ALIAS=... MH_UPLOAD_KEY_PASSWORD=... \
gradle --no-daemon --max-workers=2 \
  -PmhPrebuiltJni=true \
  assembleOnlineRelease testOnlineReleaseUnitTest lintOnlineRelease
```

Without `MH_UPLOAD_*` the same command produces an unsigned APK
(`app-online-release-unsigned.apk`), which is what CI runs before its own
unsigned artifact is replaced by this signed build.

## Publication

Released as `mobile-harness-online.apk` on GitHub Release v1.26.9.
The asset published in the release is byte-for-byte the local signed build and
both SHA-256 values are
`77a374cfe7861a1a8cba708b9dd49830297588b1e389a6ff8c5b3586e618a890`.
The published `mobile-harness-update.json` is byte-identical to the tracked
manifest in this repository (1698 bytes, sha256
`f90678482aac6a1ea496d3681016aab5eb2c4c5ab1cc92c217a3f6bed46665e5`).
