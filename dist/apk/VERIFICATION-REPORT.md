# APK Verification Report — Claude Code custom HTTP headers (v1.26.6)

Generated: 2026-12-02 07:30:00 UTC
File: dist/apk/mobile-harness-online-1.26.6-signing-2026-12-02.apk
Size: 111916219 bytes
SHA-256: f9edcd2ab11b71c0ef79b4ccf2881ac95405f014c8d9d074d7921c2d5690f683
Release: https://github.com/Konprostart/mobile-harness-code/releases/tag/v1.26.6
Source: commit 24d6abe (tag v1.26.6)
CI: run 46827142464 built, tested and linted main; run 46828954529 built, tested,
    linted and published the unsigned APK for the tag; the signed build below
    replaced that asset. The digest GitHub reports for the published asset is
    sha256:f9edcd2ab11b71c0ef79b4ccf2881ac95405f014c8d9d074d7921c2d5690f683,
    which matches the SHA-256 above.

## Identity
```
package: name='com.mobileharness.code' versionCode='69' versionName='1.26.6' platformBuildVersionName='16' platformBuildVersionCode='36' compileSdkVersion='36' compileSdkVersionCodename='16'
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
an existing v1.26.5 install (package unchanged, versionCode increased 68 → 69).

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

## Custom header surface

Headers reach the CLI through `ANTHROPIC_CUSTOM_HEADERS`, the CLI's own supported
mechanism, and only when the endpoint the CLI will call is the endpoint the user
configured them for.

Storage is deliberately separate from the API-key vault:

```
preference file   pocket_custom_headers        (ApiKeyVault uses pocket_secrets)
keystore alias    mobileharness.custom-headers.v1
                  (ApiKeyVault uses pocket-provider-key)
payload           {"baseUrl": <normalized URL>, "headers": <text>}
```

Consequences, each pinned by a test:

- `ApiKeyVault.exportAll()` — and therefore the API-key backup export — cannot
  see the headers, so a restore never turns them into a key entry and the key
  list never displays them.
- Removing a provider's last API key cannot delete its headers.
- A stored value is returned only while the configured base URL still matches the
  one it was entered for; repointing a provider at another host silently stops
  sending it.
- `ProviderProfile` has no header field. A header value can carry a token and the
  orchestrator hands profiles to other agents, so the Claude bridge resolves them
  per launch from the store (`customHeadersFor`) instead.
- App-side connection requests attach the headers only to the configured
  endpoint and set `instanceFollowRedirects = false`, so a 3xx cannot forward
  them to another host.

Rejected outright: `Host` and `Content-Length` (they redirect or re-frame the
request rather than identify the client), duplicate names (case-insensitive),
empty values, malformed names, and any non-printable or non-ASCII character —
the last of these is what makes header injection through the environment
variable structurally impossible.

## Changes from this pass present in dex
```
CustomHeaderStore, CustomHeadersField
agentAcceptsCustomHeaders, customHeadersFor
ANTHROPIC_CUSTOM_HEADERS
```
Present in resources.arsc: `provider_custom_headers`,
`provider_custom_headers_help`, `provider_custom_headers_invalid`.

## Permission surface

No manifest change in this release and no new permission. The field is reachable
only from the Claude Code provider card for providers whose base URL the CLI
calls directly; a subscription login, or a provider routed through the local
format gateway, never offers or receives headers.

## Safety properties verified by tests

- `CustomHeadersTest` (22 tests): one and many header lines parse and keep their
  order; blank lines are ignored; blank text means "no headers" rather than an
  error; CRLF input never leaks a line break into a value; a line without a
  separator, an empty name, an empty value, an illegal name character, a
  non-printable or non-ASCII value, a duplicate name and the reserved names
  `Host`/`Content-Length` are all rejected; the headers this feature exists for
  (authorization, `x-api-key`, `anthropic-beta`, a session id) are accepted;
  format and parse round-trip; base URL normalisation is case-insensitive for
  scheme and host with default ports and trailing slashes dropped while path case
  is preserved; headers apply only to the exact configured URL; and the agent and
  provider gate admits Claude Code on direct Anthropic-family endpoints while
  refusing subscription login, gateway-routed providers and every other agent.
- `CustomHeadersWiringTest` (15 tests): the launch config exports
  `ANTHROPIC_CUSTOM_HEADERS`; the injection is gated on the origin of the URL the
  CLI will actually call; app-side requests disable redirect following; the store
  uses its own preference file and its own Keystore alias and never touches the
  vault; the backup export still reads only the API-key vault; `saveProvider`
  never clears or rewrites headers; headers never appear on `ProviderProfile`;
  the Claude bridge resolves them per launch and the builder takes them as a
  parameter; the store rejects unparseable text on write and re-validates on
  read; the field masks its values and reports invalid text; the field is offered
  only where the CLI sends the headers; and all three strings exist in all seven
  shipped locales.

Existing guard preserved: `AgentProviderResolverTest.resolvedProfileCarriesNoSecret`
still asserts the exact field set of `ProviderProfile`, which is why the headers
are resolved per launch rather than stored on the profile.

## Full suite

```
classes=228  tests=1845  failures=0  errors=0  skipped=1
```
1845 tests, up from 1808 in v1.26.5. The 37 new tests are the two classes above.
The single skipped test is pre-existing. `lintOnlineRelease` passed locally in the
same build and in CI.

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

Released as `mobile-harness-online.apk` on GitHub Release v1.26.6.
The asset published in the release is byte-for-byte the local signed build and
both SHA-256 values are
`f9edcd2ab11b71c0ef79b4ccf2881ac95405f014c8d9d074d7921c2d5690f683`.
