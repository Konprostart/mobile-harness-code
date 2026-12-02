# APK Verification Report — Claude Code DeepSeek recipe, Anthropic key header and session watchdog (v1.26.11)

Generated: 2026-12-02 22:55:00 UTC
File: dist/apk/mobile-harness-online-1.26.11-signing-2026-12-02.apk
Size: 111945933 bytes
SHA-256: 0e0e8b3ba606722b391eba30d0faf84c3ba4f05b912c55f3cd0d3f19dd42d7b7
Release: https://github.com/Konprostart/mobile-harness-code/releases/tag/v1.26.11
Source: commit aff87bb (tag v1.26.11)
CI: run 46981448561 built, tested and linted main; run 46984276341 built, tested,
    linted and published the unsigned APK for the tag; the signed build below
    replaced that asset. The digest GitHub reports for the published asset is
    sha256:0e0e8b3ba606722b391eba30d0faf84c3ba4f05b912c55f3cd0d3f19dd42d7b7,
    which matches the SHA-256 above.

## Identity
```
package: name='com.mobileharness.code' versionCode='74' versionName='1.26.11' platformBuildVersionName='16' platformBuildVersionCode='36' compileSdkVersion='36' compileSdkVersionCodename='16'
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
an existing v1.26.10 install (package unchanged, versionCode increased 73 → 74).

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

## Installability

v1.26.10 was reported as rejected by the Android package installer ("package
appears to be invalid"). There is no ADB and no device in this build environment,
so no `INSTALL_FAILED_*` code could be captured, and the failure could not be
reproduced. Every check Android performs at install time was therefore repeated
against the artifact, and repeated against the working v1.26.9 for comparison.

`scripts/verify-apk.sh` is the repeatable form of those checks and is run on the
final artifact before publication:

```
  PASS  ZIP magic (504b0304)
  PASS  unzip integrity
  PASS  278 entries, 0 duplicate names
  PASS  local headers agree with central directory
  PASS  no overlapping entries
  PASS  all entry CRCs match
  PASS  AndroidManifest.xml parses
  PASS  minSdkVersion 28 is installable on current Android
  PASS  resources.arsc present / resource table parses
  PASS  4 dex files present, classes.dex header
  PASS  7 native libraries are ELF shared objects
  PASS  every arm64-v8a library is AArch64
  PASS  zipalign (4-byte)
  PASS  apksigner verifies / v1 / v2 / v3
  PASS  certificate matches the expected signing identity
```

Additional comparisons between v1.26.9 (installed successfully) and v1.26.10
(reported as rejected):

- identical entry set: 278 entries in both, no additions or removals;
- the 11 differing entries are only `AndroidManifest.xml` (version fields),
  `resources.arsc`, the four dex files, the baseline profiles, the v1 signing
  files and `META-INF/version-control-info.textproto` — i.e. version bump plus
  code, no structural change;
- the 7 native libraries are byte-identical in both;
- every `PT_LOAD` segment of every native library is 16 KB-aligned, so the
  libraries are also valid on 16 KB page-size devices;
- `android:extractNativeLibs="true"` and the libraries are deflated, so no
  stored-entry page-alignment requirement applies;
- the published v1.26.10 asset was downloaded again during this investigation:
  111952552 bytes, sha256 `70b648ffef514f8eecb0095c600a7b7f4ce103e53f6a08daf95a0935498071c5`
  — byte-identical to the local signed build, so the release served the correct
  signed file, not the CI unsigned one;
- all twelve APKs in `dist/apk/` carry the same signing certificate, so no
  conflicting-signature situation is possible.

Conclusion: the v1.26.10 artifact is not defective in anything the installer
parses. The most likely causes remaining are device-side — an incomplete
download of a 112 MB file, or an installer that could not read the whole file —
and they cannot be proven from here. What is proven is that v1.26.11 is
structurally sound and identical in structure to the build that installed.

## What changed

### Claude Code + DeepSeek

DeepSeek documents an exact environment for Claude Code
(<https://api-docs.deepseek.com/quick_start/agent_integrations/claude_code/>).
Three of its settings were never sent, and three variables that Claude Code does
not read at all were sent instead.

| Setting | Before | After |
|---|---|---|
| `CLAUDE_CODE_AUTO_COMPACT_WINDOW` | absent | `786432` for DeepSeek |
| `CLAUDE_CODE_EFFORT_LEVEL` | absent | the saved `low`/`high`/`max` effort |
| `[1m]` context marker | absent | on the main, opus and sonnet aliases |
| `ANTHROPIC_SMALL_MODEL` | set | removed — not a Claude Code variable |
| `ANTHROPIC_FAST_MODEL` | set | removed — not a Claude Code variable |
| `CLAUDE_CODE_DISABLE_TOKEN_COUNTING` | set | removed — not a Claude Code variable |

The marker is added only to the CLI's environment; the provider profile itself is
never modified, so the app's own API calls (discovery, Test connection, sidekick)
keep sending the plain model id and cannot receive `[1m]`. `--model` is now taken
from the same value as `ANTHROPIC_MODEL`, so the flag and the variable cannot
disagree.

### Claude Code + Anthropic

The official Anthropic API now receives the key only as `ANTHROPIC_API_KEY`, the
documented `X-Api-Key` header. Setting `ANTHROPIC_AUTH_TOKEN` as well made the CLI
send the key as `Authorization: Bearer`, which is the OAuth path rather than the
API-key path. Anthropic-compatible gateways still receive both, since they accept
either.

### Session watchdog

A CLI that produces no output at all for 15 minutes is destroyed and reported as
a stall naming the model and the window (`ClaudeCodeLaunchPolicy.hasStalled`).
A turn that is still streaming refreshes the timestamp, so a slow but live answer
is never interrupted. An exit without a diagnostic now reports the exit code
instead of failing silently, and a missing key is reported as missing rather than
as rejected.

### Scope

Only the Claude Code launch path changed: `RuntimeLaunchConfigBuilder.build`,
`ClaudeRuntimeBridge`, and the new pure `ClaudeCodeLaunchPolicy`. The Goose fix
from v1.26.10, OpenCode Zen and Go, Antigravity, MCP, SSH, GROM, the encrypted key
vault, the security model and the signing identity are untouched.

## Tests

```
classes=237  tests=2016  failures=0  errors=0  skipped=1
```
2016 tests, up from 1977 in v1.26.10. The 39 new tests:

- `ClaudeCodeLaunchPolicyTest` (21): protocol resolution per provider kind, the
  DeepSeek endpoint detection, the 1M marker applied once and never doubled, the
  marker stripped for background aliases, effort validation and fallback, gateway
  model discovery enabled only where it can matter, the stall predicate at its
  boundary (no stall just under the window, stall at it, and never for a clock
  that moves backwards), and the two user-facing messages.
- `ClaudeCodeLaunchConfigWiringTest` (18): DeepSeek gets the compact window and
  the effort, the marker is on the main/opus/sonnet aliases and absent from
  haiku/subagent, the three retired variables are absent from the builder, the
  official Anthropic API gets `ANTHROPIC_API_KEY` and not `ANTHROPIC_AUTH_TOKEN`,
  gateways get both, OpenRouter keeps its own key wiring, Claude subscription
  login still blanks both, `--model` matches `ANTHROPIC_MODEL`, the watchdog is
  consulted inside the read loop and destroys the process, and the Goose fix from
  v1.26.10 is still present.

`lintOnlineRelease` passed in the same build and in CI: 0 errors, 318
pre-existing warnings, 8 hints.

`testOnlineReleaseUnitTest` was executed from scratch for this build (the task
ran, it was not `UP-TO-DATE`).

## Contents

Confirmed inside the published artifact:

- dex: `CLAUDE_CODE_AUTO_COMPACT_WINDOW`, `CLAUDE_CODE_EFFORT_LEVEL`,
  `ClaudeCodeLaunchPolicy`; absent from dex: `ANTHROPIC_SMALL_MODEL`,
  `ANTHROPIC_FAST_MODEL`, `CLAUDE_CODE_DISABLE_TOKEN_COUNTING`
- 7 native libraries under `lib/arm64-v8a`, byte-identical to v1.26.9
- the offline `agy` bundle is unchanged (41870025 bytes)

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

Released as `mobile-harness-online.apk` on GitHub Release v1.26.11.
The asset published in the release is byte-for-byte the local signed build and
both SHA-256 values are
`0e0e8b3ba606722b391eba30d0faf84c3ba4f05b912c55f3cd0d3f19dd42d7b7`
(the file was downloaded back from the release and compared with `cmp`), and the
downloaded file passes `scripts/verify-apk.sh` including the v1/v2/v3 signature
and the signing-certificate identity check.
The published `mobile-harness-update.json` is byte-identical to the tracked
manifest in this repository (1918 bytes, sha256
`84407428b713935ecd1ae1de8d8ba0daf8a336e7c98a9f9bc4090af018a68e63`).
