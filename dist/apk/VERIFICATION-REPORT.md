# APK Verification Report — DeepSeek models and thinking effort (v1.26.8)

Generated: 2026-12-02 13:25:00 UTC
File: dist/apk/mobile-harness-online-1.26.8-signing-2026-12-02.apk
Size: 111947316 bytes
SHA-256: ca9a5e5d849e676c93ab83ed03d13b0001f9b90c4eec5c0c36e72b10632d6f57
Release: https://github.com/Konprostart/mobile-harness-code/releases/tag/v1.26.8
Source: commit 53e02ad (tag v1.26.8)
CI: run 46884415854 built, tested and linted main; run 46886517907 built, tested,
    linted and published the unsigned APK for the tag; the signed build below
    replaced that asset. The digest GitHub reports for the published asset is
    sha256:ca9a5e5d849e676c93ab83ed03d13b0001f9b90c4eec5c0c36e72b10632d6f57,
    which matches the SHA-256 above.

## Identity
```
package: name='com.mobileharness.code' versionCode='71' versionName='1.26.8' platformBuildVersionName='16' platformBuildVersionCode='36' compileSdkVersion='36' compileSdkVersionCodename='16'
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
an existing v1.26.7 install (package unchanged, versionCode increased 70 → 71).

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

The bundled offline Antigravity package is unchanged and still present:
`assets/runtime/pocketdev-agy-arm64-2026.09.1.tar.zst`, 41870025 bytes.

## DeepSeek surface

The official provider now models what api.deepseek.com actually serves. The
catalogue is exactly two models — the same two the `/models` endpoint returns —
so the picker was never hiding anything; what was wrong was the ids and the
knowledge around them:

```
deepseek-flash     DeepSeek-V4.1-Flash   1 048 576 ctx   393 216 out   vision
deepseek-v4-pro    DeepSeek-V4-Pro       1 048 576 ctx   393 216 out   text only

retired 2026-07-24 and no longer offered:   deepseek-chat, deepseek-reasoner
legacy alias, still accepted, not offered:  deepseek-v4-flash
not a DeepSeek id at all:                   deepseek-v4.1-flash (OpenCode Go)
```

The discontinued ids remain in `ModelPresets` for the providers that still serve
them (Kimi, custom gateways, NVIDIA NIM) — only `ProviderKind.DEEPSEEK` lost
them, which `providerPresetsOfferOnlyTheLiveModels` pins.

Discovery is live and self-extending: `ModelResponseParser` reads the API's own
`name` field as the label (DeepSeek spells it that way, not `display_name`), plus
`context_window`, `max_output_tokens` and `input_modalities`. A model DeepSeek
adds later therefore appears on the next Refresh with no app update. Metadata
that the provider did not publish stays `null` rather than being invented as
zero, and an empty `pricing` object no longer marks a model free.

For the DeepSeek host, model discovery short-circuits to `/models` and
`/v1/models`; the two undocumented `/anthropic/*` candidates are skipped, which
removes two guaranteed round-trips from every refresh.

Thinking effort (`low` / `high` / `max`, documented default `high`) is a plain
preference — never vault material — chosen in the provider card and emitted as
`output_config: {"effort": …}` in the Anthropic-format body. It is attached to
DeepSeek requests only: `deepSeekEffortFor` returns null for every other kind,
and `outputConfig` returns null for anything that is not a documented level, so
"Default" leaves the body byte-identical to previous releases.

## Changes from this pass present in dex
```
DeepSeekProvider, deepSeekReasoningEffort
output_config, deepseek-flash, deepseek-v4-pro
```
Present in resources.arsc: `provider_deepseek_effort`,
`provider_deepseek_effort_help`, `provider_deepseek_effort_default` and
`st_effort_max` — all four in each of the seven shipped locales.

## Permission surface

No manifest change in this release and no new permission. Effort is not a
credential, so it lives in SharedPreferences next to the other provider settings
rather than in `ApiKeyVault`; the backup export therefore cannot carry it, and
nothing secret is stored or logged.

## Safety properties verified by tests

- `DeepSeekProviderTest` (20 tests): the catalogue is exactly the two documented
  models, the model the user asked for (`DeepSeek V4.1 Flash`) is `deepseek-flash`
  with its own name as the label, the two discontinued ids and the legacy alias
  are not canonical, the OpenCode Go id `deepseek-v4.1-flash` is not a DeepSeek
  model, lookup ignores case and surrounding space, the documented limits are
  1 048 576 / 393 216, the official host and its gateway path are recognised while
  OpenRouter, OpenCode and a look-alike host are not, discovery offers only
  `/models` and `/v1/models` and never probes `/anthropic`, an explicit port
  survives, other providers are untouched, the effort levels are exactly
  `low`/`high`/`max` with `high` the default, `medium` is rejected, unset and
  unknown values normalise to null, and `output_config` carries only `effort` and
  is absent when no effort was chosen.
- `DeepSeekProviderWiringTest` (24 tests): the default model, provider library,
  rotation and picker fallback all use canonical ids; the retired presets survive
  for other providers but not for DeepSeek; discovery parses `name`, context
  window, output ceiling and modalities and the new fields are optional with
  defaults; the offline cache round-trips them; discovery has no whitelist, so a
  new model shows up; context windows, pricing and model-specific vision match
  the documented figures; discovery skips the Anthropic probes; the effort
  reaches the request body and the connection test, is omitted when unset, is
  resolved only for DeepSeek, is passed on both app-side call paths, is stored as
  a plain preference and validated before storage, is applied to the sidekick's
  primary route only, and is shown only on the DeepSeek provider card with
  localized labels.
- `ModelResponseParserTest` (+12 tests): `name` becomes the label, an explicit
  display name still wins, a name equal to the id is not repeated, DeepSeek and
  OpenRouter metadata both parse, absent/zero/negative metadata stays null, an
  explicit vision flag is honoured, an empty pricing object is not free, and an
  unknown future model is parsed rather than filtered.
- `AiCompatibilityTest` (+1 test): DeepSeek vision is model-specific — Flash yes,
  Pro no.
- Updated in place to encode the corrected facts (no assertion was weakened):
  `ModelPresetsTest` (DeepSeek offers the two live models and none of the three
  retired ids), `ContextManagerTest` (documented windows; the discontinued ids
  claim none).

## Full suite

```
classes=232  tests=1936  failures=0  errors=0  skipped=1
```
1936 tests, up from 1879 in v1.26.7. The 57 new tests are the four items above
(20 contract, 24 wiring, 12 parser, 1 compatibility). The single skipped test is
pre-existing. `lintOnlineRelease` passed locally in the same build and in CI
(0 errors, 318 pre-existing warnings).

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

Released as `mobile-harness-online.apk` on GitHub Release v1.26.8.
The asset published in the release is byte-for-byte the local signed build and
both SHA-256 values are
`ca9a5e5d849e676c93ab83ed03d13b0001f9b90c4eec5c0c36e72b10632d6f57`.
The published `mobile-harness-update.json` is byte-identical to the tracked
manifest in this repository (2368 bytes, sha256
`a28db2656c0721527024147bf88c564274b4582cc38d0dac7360dd70f257406d`).
