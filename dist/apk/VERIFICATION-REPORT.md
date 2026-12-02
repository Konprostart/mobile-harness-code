# APK Verification Report — OpenCode Go provider (v1.26.7)

Generated: 2026-12-02 10:25:00 UTC
File: dist/apk/mobile-harness-online-1.26.7-signing-2026-12-02.apk
Size: 111924186 bytes
SHA-256: d0a9593daa650a2a39dda6578a8c7883e7ebf9536fe4eab26dad85d1ba93daf9
Release: https://github.com/Konprostart/mobile-harness-code/releases/tag/v1.26.7
Source: commit 0476d13 (tag v1.26.7)
CI: run 46853034975 built, tested and linted main; run 46855497714 built, tested,
    linted and published the unsigned APK for the tag; the signed build below
    replaced that asset. The digest GitHub reports for the published asset is
    sha256:d0a9593daa650a2a39dda6578a8c7883e7ebf9536fe4eab26dad85d1ba93daf9,
    which matches the SHA-256 above.

## Identity
```
package: name='com.mobileharness.code' versionCode='70' versionName='1.26.7' platformBuildVersionName='16' platformBuildVersionCode='36' compileSdkVersion='36' compileSdkVersionCodename='16'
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
an existing v1.26.6 install (package unchanged, versionCode increased 69 → 70).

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

## OpenCode Go surface

Go is a distinct `ProviderKind`, not a second URL on Zen. Both live on
opencode.ai but on different paths and under different subscriptions, so
`OPENCODE_GO` pins its own endpoint, protocol, key slot and default model:

```
endpoint    https://opencode.ai/inference/go/anthropic
protocol    ProviderProtocol.ANTHROPIC_GATEWAY
default     deepseek-v4.1-flash
fixedBaseUrl / fixedProtocol = true   (a stored profile cannot repoint it)
```

`x-opencode-session` is the one header Go requires and nothing else supplies. It
is a routing hint rather than a credential, so it is derived from the project id
(`ses_` + alphanumerics, capped at 48 characters) instead of the conversation.
That makes it stable across turns, restarts and checkpoint restores, which is
what keeps Go's routing and prompt cache warm.

Where the header is emitted:

```
DeepSeek Harness   dedicated `opencode-go` route, written to settings.yaml as a
                   per-provider `headers:` block
Claude Code        joins the existing launch-header path, so it passes the same
                   base-URL origin gate as custom headers
ProviderApiClient  model discovery, connection test and sidekick calls, seeded
                   from the last opened project
```

Go is offered for DeepSeek Harness and Claude Code only. Goose has no channel for
custom HTTP headers and Antigravity authenticates with a Google account, so
offering Go there would produce a provider that always fails. Go is also
deliberately absent from provider-rotation alternatives, which may not assume
another subscription's key.

Zen is untouched: same endpoint, same key slot, same model, same settings path.
`zenKeepsItsOwnConfiguration`, `zenAndGoAreDistinctKinds` and
`apiClientKeepsTheZenPathUntouched` pin that.

## Changes from this pass present in dex
```
OPENCODE_GO, OPENCODE_GO_SESSION_HEADER
isOpenCodeGoEndpoint, openCodeGoSessionId
openCodeGoHeaders, openCodeGoAgentHeaders
x-opencode-session, deepseek-v4.1-flash, opencode-go
```
Present in resources.arsc: `provider_title_opencode_go`,
`provider_subtitle_opencode_go`, `md_model_opencode_go_default` — the last of
these in all seven shipped locales.

## Permission surface

No manifest change in this release and no new permission. Go uses the same
`oc_sk_…` bearer / `x-api-key` authentication path Zen already used, and the
session header carries a project-derived id, never a secret.

## Safety properties verified by tests

- `OpenCodeGoProviderTest` (22 tests): the Go endpoint is recognised and Zen is
  not mistaken for it; unrelated endpoints are not Go; the match ignores case;
  the session id uses the `ses_` prefix, keeps only alphanumerics, is stable for
  the same project, is bounded and never empty; Go requests carry the session
  header and identify the client, while non-Go endpoints receive none; agent
  headers are Go-only; Go is an anthropic-gateway kind at the documented endpoint
  and defaults to `deepseek-v4.1-flash`; a stored profile cannot redirect the
  endpoint; Go speaks Anthropic Messages over DSH; it is offered to DeepSeek
  Harness and Claude Code and withheld where its session header cannot be sent;
  it authenticates with a bearer token and an Anthropic-style key; Zen keeps its
  own configuration; the two kinds are distinct and keep their own key and model
  slots.
- `OpenCodeGoWiringTest` (12 tests): DSH has a dedicated Go route; `settings.yaml`
  forwards the session header; the DSH launch scopes it to the project; the
  Claude Code launch environment carries it and the bridge scopes it per launch;
  the header still passes the base-URL origin gate; the API client sends it on Go
  requests and the Zen path is untouched; both provider labels and the model
  label exist in every locale; the provider picker shows Go alongside Zen; model
  discovery is public in the same way Zen's is.

Intentional guard change: the DeepSeek Harness provider-count assertion moved
7 → 8 for the added provider. No other existing test was modified.

## Full suite

```
classes=230  tests=1879  failures=0  errors=0  skipped=1
```
1879 tests, up from 1845 in v1.26.6. The 34 new tests are the two classes above
(22 contract, 12 wiring). The single skipped test is pre-existing.
`lintOnlineRelease` passed locally in the same build and in CI.

## Reproducing this artifact

```
MH_UPLOAD_STORE_FILE=... MH_UPLOAD_STORE_PASSWORD=... \
MH_UPLOAD_KEY_ALIAS=... MH_UPLOAD_KEY_PASSWORD=... \
gradle --no-daemon --max-workers=2 \
  -PmhPrebuiltJni=true \
  assembleOnlineRelease testOnlineReleaseUnitTest lintOnlineRelease
```

Without `MH_UPLOAD_*` the same command produces an unsigned APK and fails the
release signing step, which is what CI runs before its own unsigned artifact is
replaced by this signed build.

## Publication

Released as `mobile-harness-online.apk` on GitHub Release v1.26.7.
The asset published in the release is byte-for-byte the local signed build and
both SHA-256 values are
`d0a9593daa650a2a39dda6578a8c7883e7ebf9536fe4eab26dad85d1ba93daf9`.
The published `mobile-harness-update.json` is byte-identical to the tracked
manifest in this commit (1858 bytes, sha256
`c3cf412cb03cdb3f89503a9fb433a85e95c77363df538afb012e3ceab4a4a333`).
