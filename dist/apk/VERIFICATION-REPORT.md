# APK Verification Report — Goose provider fix (v1.26.10)

Generated: 2026-12-02 18:37:59 UTC
File: dist/apk/mobile-harness-online-1.26.10-signing-2026-12-02.apk
Size: 111952552 bytes
SHA-256: 70b648ffef514f8eecb0095c600a7b7f4ce103e53f6a08daf95a0935498071c5
Release: https://github.com/Konprostart/mobile-harness-code/releases/tag/v1.26.10
Source: commit 3b34d57 (tag v1.26.10)
CI: run 46934447513 built, tested and linted main; run 46935108486 built, tested,
    linted and published the unsigned APK for the tag; the signed build below
    replaced that asset. The digest GitHub reports for the published asset is
    sha256:70b648ffef514f8eecb0095c600a7b7f4ce103e53f6a08daf95a0935498071c5,
    which matches the SHA-256 above.

## Identity
```
package: name='com.mobileharness.code' versionCode='73' versionName='1.26.10' platformBuildVersionName='16' platformBuildVersionCode='36' compileSdkVersion='36' compileSdkVersionCodename='16'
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
an existing v1.26.9 install (package unchanged, versionCode increased 72 → 73).

Scheme coverage is reported by `apksigner verify --min-sdk-version 21`: all three
schemes are present. Without that flag apksigner derives minSdk 28 from the
manifest and stops reporting v1/2/3 as required. The JAR signature files are
physically present in the archive:

```
    32221  META-INF/CERT.SF
     1361  META-INF/CERT.RSA
    32144  META-INF/MANIFEST.MF
```

`zipalign -c 4` passes and `unzip -t` reports no errors.

## What changed

Goose never received a single provider credential. The bridge exported the key as
`GOOSE_PROVIDER__API_KEY` and the endpoint as `GOOSE_PROVIDER__HOST`. Goose has no
such variables: a provider resolves its credential by reading the environment
variable named by the key it declares (`Config::get_secret` →
`env::var(key.to_uppercase())`), and an endpoint through `get_param`, which reads
the same plain, uppercase name. Every provider therefore failed at startup with
"Required API key … is not set", which the app then reported as a *rejected* key.

| | Before | After |
|---|---|---|
| DeepSeek provider name | `deepseek` (not registered) | `custom_deepseek` |
| Anthropic key | `GOOSE_PROVIDER__API_KEY` | `ANTHROPIC_API_KEY` |
| OpenRouter key | `GOOSE_PROVIDER__API_KEY` | `OPENROUTER_API_KEY` |
| DeepSeek key | `GOOSE_PROVIDER__API_KEY` | `DEEPSEEK_API_KEY` |
| Kimi key | `GOOSE_PROVIDER__API_KEY` | `MOONSHOT_API_KEY` |
| NVIDIA NIM key | `GOOSE_PROVIDER__API_KEY` | `NVIDIA_API_KEY` |
| Custom API key | `GOOSE_PROVIDER__API_KEY` | `OPENAI_API_KEY` |
| Anthropic endpoint | — | `ANTHROPIC_HOST` |
| OpenRouter endpoint | — | `OPENROUTER_HOST` (without our `/api` suffix) |
| Kimi endpoint | Goose default (China Mainland) | `MOONSHOT_BASE_URL=https://api.moonshot.ai/v1` |
| Custom endpoint | `GOOSE_PROVIDER__HOST` (ignored, fell back to api.openai.com) | `OPENAI_BASE_URL` |
| Missing-key error | shown as "rejected the saved API key" | distinct localized message |

DeepSeek and NVIDIA NIM ship a literal `base_url` in their Goose definition and
expose no override variable, so no endpoint variable is emitted for them.

Endpoint values are converted to Goose's convention rather than passed through:
Goose appends `api/v1/chat/completions` to an OpenRouter host (so the app-side
`/api` suffix is stripped, otherwise the path would double), and it derives the
base path from a version segment (so `https://api.moonshot.ai/v1` becomes
`v1/chat/completions`).

The key values come from the app's existing encrypted vault and are only forwarded
to the spawned process. Nothing is re-saved, migrated or deleted; the saved
provider selection, model and key are used as they are. No other agent, provider,
key store, signing path or security control was touched, and the set of providers
Goose may be paired with is unchanged.

### Verified against Goose v1.61.1

The pinned version is also the `latest` release. The identifiers were read from
the sources of that exact tag (`66a0e6ce`), not inferred:

- `crates/oi-kit-providers/src/declarative/definitions/deepseek.json` →
  `"name": "custom_deepseek"`, `"api_key_env": "DEEPSEEK_API_KEY"`
- `.../moonshot.json` → `"name": "moonshot"`, `"api_key_env": "MOONSHOT_API_KEY"`,
  `"base_url": "${MOONSHOT_BASE_URL}"` (default `https://api.moonshot.cn/v1/chat/completions`)
- `.../nvidia.json` → `"name": "nvidia"`, `"api_key_env": "NVIDIA_API_KEY"`
- `crates/goose/src/config/base.rs` → `get_secret` / `get_param` read
  `env::var(key.to_uppercase())`
- `crates/goose/src/providers/anthropic_def.rs` → `ANTHROPIC_API_KEY`, `ANTHROPIC_HOST`
- `crates/goose/src/providers/openrouter_def.rs` → `OPENROUTER_API_KEY`, `OPENROUTER_HOST`
- `crates/goose/src/providers/openai_def.rs` → `OPENAI_API_KEY`, `OPENAI_BASE_URL`
  / `OPENAI_HOST`, host resolution order
- `crates/oi-kit-providers/src/openai.rs` → `derive_base_path` appends
  `chat/completions` to a version segment
- `crates/goose/src/providers/provider_registry.rs` → the registry key is the
  definition's `name` field

No occurrence of `GOOSE_PROVIDER__API_KEY` or `GOOSE_PROVIDER__HOST` remains in the
shipped dex (checked directly in `classes*.dex`).

## Tests

```
classes=235  tests=1977  failures=0  errors=0  skipped=1
```
1977 tests, up from 1951 in v1.26.9. The 26 new tests:

- `GooseProviderEnvironmentTest` (19): provider names for every offered kind,
  the credential variable for each, absence of both legacy variables, explicit
  Anthropic host, OpenRouter `/api` stripping, custom `OPENAI_BASE_URL`, Kimi
  international base URL (`.ai`, `.cn` and already-`/v1` inputs), no endpoint
  override for DeepSeek/NVIDIA, model forwarding, unchanged approval and loop
  bounds, safe fallback for kinds Goose is not offered, and the missing-key vs
  rejected-key classification including the order that makes "also mentions an
  API key" still a missing key.
- `GooseProviderWiringTest` (7): the bridge feeds the environment into the spawned
  process, no main source reintroduces either legacy variable, the classifier runs
  before the rejection message, the new message exists in all seven locales, the
  offered provider set is unchanged, and every offered kind has a mapping.

Updated in place: `GooseAcpTest` previously asserted the broken contract —
`GOOSE_PROVIDER__API_KEY` and `GOOSE_PROVIDER__HOST` and `deepseek` as the DeepSeek
provider. Those three assertions now encode the correct contract (the provider's
own key variable, `OPENAI_BASE_URL`, `custom_deepseek`). All other assertions in
the file are untouched; nothing was weakened to make the new code pass.

`lintOnlineRelease` passed in the same build and in CI: 0 errors, 318 pre-existing
warnings, 8 hints.

`testOnlineReleaseUnitTest` was executed from scratch for this build (the task ran,
it was not `UP-TO-DATE`).

## Contents

Confirmed inside the published artifact:

- dex: `custom_deepseek`, `gooseProviderName`, `gooseApiKeyVariable`,
  `gooseEndpointEnvironment`, `gooseCredentialFailure`, `OPENAI_BASE_URL`,
  `MOONSHOT_BASE_URL`
- absent from dex: `GOOSE_PROVIDER__API_KEY`, `GOOSE_PROVIDER__HOST`
- `resources.arsc`: `rt_goose_api_key_missing` ("Goose did not receive an API key
  for this provider…")
- 7 native libraries under `lib/arm64-v8a`

## Reproducing this artifact

```
MH_UPLOAD_STORE_FILE=... MH_UPLOAD_STORE_PASSWORD=... \
MH_UPLOAD_KEY_ALIAS=... MH_UPLOAD_KEY_PASSWORD=... \
gradle --no-daemon --max-workers=2 -PmhPrebuiltJni=true \
  testOnlineReleaseUnitTest lintOnlineRelease assembleOnlineRelease
```

Without `MH_UPLOAD_*` the same command produces an unsigned APK
(`app-online-release-unsigned.apk`), which is what CI builds before its own
unsigned artifact is replaced by this signed build.

## Publication

Released as `mobile-harness-online.apk` on GitHub Release v1.26.10.
The asset published in the release is byte-for-byte the local signed build and
both SHA-256 values are
`70b648ffef514f8eecb0095c600a7b7f4ce103e53f6a08daf95a0935498071c5`
(the file was downloaded back from the release and compared with `cmp`).
The published `mobile-harness-update.json` is byte-identical to the tracked
manifest in this repository (1838 bytes, sha256
`f2f1e6efbe8630422df7ac1996645a58b70630abac0ce1b1628123f3a693c5cb`).
