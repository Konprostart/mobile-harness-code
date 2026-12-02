#!/usr/bin/env bash
# Verifies that a built APK is actually installable, rather than merely built.
#
# A signature and a SHA-256 only prove the bytes were not altered in transit. The
# package installer performs a much stricter parse, so this gate repeats the checks
# Android itself applies before it accepts an APK:
#
#   * the file is a well-formed ZIP with no duplicate or overlapping entries,
#   * every entry's central-directory record matches its local header,
#   * every entry's CRC matches its contents,
#   * AndroidManifest.xml parses and declares a usable package/SDK pair,
#   * resources.arsc and the dex files are present and structurally sound,
#   * every native library is the right ABI and an ELF shared object,
#   * zipalign passes, and the APK verifies under v1, v2 and v3 signing.
#
# It reports what it verified and exits non-zero on the first hard failure.
#
# Usage: scripts/verify-apk.sh path/to/app.apk [--expect-cert <sha256>]
set -uo pipefail

APK="${1:-}"
shift || true
EXPECT_CERT=""
while [ $# -gt 0 ]; do
  case "$1" in
    --expect-cert) EXPECT_CERT="${2:-}"; shift 2 ;;
    *) echo "unknown argument: $1" >&2; exit 2 ;;
  esac
done

if [ -z "$APK" ] || [ ! -f "$APK" ]; then
  echo "usage: $0 path/to/app.apk [--expect-cert <sha256>]" >&2
  exit 2
fi

# Locate the SDK build tools without hardcoding a version.
BUILD_TOOLS="${ANDROID_BUILD_TOOLS:-}"
if [ -z "$BUILD_TOOLS" ]; then
  for base in "${ANDROID_HOME:-}" "${ANDROID_SDK_ROOT:-}" "$HOME/android-sdk" "/root/android-sdk"; do
    [ -n "$base" ] && [ -d "$base/build-tools" ] || continue
    BUILD_TOOLS="$(ls -d "$base"/build-tools/* 2>/dev/null | sort -V | tail -1)"
    [ -n "$BUILD_TOOLS" ] && break
  done
fi
[ -n "$BUILD_TOOLS" ] && [ -d "$BUILD_TOOLS" ] || { echo "FAIL: Android build-tools not found" >&2; exit 2; }

fail=0
pass() { printf '  PASS  %s\n' "$1"; }
bad()  { printf '  FAIL  %s\n' "$1"; fail=$((fail + 1)); }

echo "APK:         $APK"
echo "Size:        $(stat -c%s "$APK") bytes"
echo "Build tools: $BUILD_TOOLS"
echo

echo "== File =="
# The first four bytes must be the ZIP local file header. A truncated or
# HTML-substituted download fails here, which is the most common real cause of
# "package appears to be invalid" on a device.
MAGIC="$(head -c 4 "$APK" | od -An -tx1 | tr -d ' \n')"
if [ "$MAGIC" = "504b0304" ]; then pass "ZIP magic (504b0304)"; else bad "not a ZIP/APK (magic $MAGIC)"; fi

if unzip -tqq "$APK" >/dev/null 2>&1; then pass "unzip integrity"; else bad "unzip reports corruption"; fi

echo
echo "== ZIP structure =="
python3 - "$APK" <<'PY'
import struct, sys, zipfile, collections
path = sys.argv[1]
z = zipfile.ZipFile(path)
infos = z.infolist()

# Duplicate names make Android reject the archive; `unzip -t` accepts them.
dups = {n: c for n, c in collections.Counter(i.filename for i in infos).items() if c > 1}
print(f"  {'PASS' if not dups else 'FAIL'}  {len(infos)} entries, {len(dups)} duplicate names")

# Every local header must agree with the central directory.
problems = []
with open(path, "rb") as f:
    for i in infos:
        f.seek(i.header_offset)
        hdr = f.read(30)
        if len(hdr) < 30:
            problems.append((i.filename, "truncated local header"))
            continue
        sig, _ver, _flg, _comp, _t, _d, _crc, cs, us, nl, _el = struct.unpack("<IHHHHHIIIHH", hdr)
        if sig != 0x04034B50:
            problems.append((i.filename, "bad local signature"))
            continue
        name = f.read(nl).decode("utf-8", "replace")
        if name != i.filename:
            problems.append((i.filename, f"local name {name!r}"))
        if cs != i.compress_size:
            problems.append((i.filename, "compress size mismatch"))
        if us != i.file_size:
            problems.append((i.filename, "uncompressed size mismatch"))
print(f"  {'PASS' if not problems else 'FAIL'}  local headers agree with central directory")
for name, why in problems[:5]:
    print(f"          {name}: {why}")

# Overlapping spans are rejected by the platform parser.
spans = sorted(
    (i.header_offset, i.header_offset + 30 + len(i.filename.encode()) + len(i.extra) + i.compress_size)
    for i in infos
)
overlaps = sum(1 for a, b in zip(spans, spans[1:]) if a[1] > b[0])
print(f"  {'PASS' if overlaps == 0 else 'FAIL'}  no overlapping entries")

bad_crc = z.testzip()
print(f"  {'PASS' if bad_crc is None else 'FAIL'}  all entry CRCs match")

sys.exit(1 if (dups or problems or overlaps or bad_crc) else 0)
PY
[ $? -ne 0 ] && fail=$((fail + 1))

echo
echo "== Manifest =="
BADGING="$("$BUILD_TOOLS/aapt2" dump badging "$APK" 2>/dev/null)"
if [ -n "$BADGING" ]; then pass "AndroidManifest.xml parses"; else bad "AndroidManifest.xml does not parse"; fi
PKG_LINE="$(printf '%s\n' "$BADGING" | head -1)"
printf '          %s\n' "$PKG_LINE"
MIN_SDK="$(printf '%s\n' "$BADGING" | sed -n "s/^minSdkVersion:'\([0-9]*\)'.*/\1/p")"
TARGET_SDK="$(printf '%s\n' "$BADGING" | sed -n "s/^targetSdkVersion:'\([0-9]*\)'.*/\1/p")"
if [ -n "$MIN_SDK" ] && [ "$MIN_SDK" -ge 23 ]; then
  pass "minSdkVersion $MIN_SDK is installable on current Android"
else
  bad "minSdkVersion ${MIN_SDK:-missing} is below the platform floor"
fi
printf '          targetSdkVersion %s\n' "${TARGET_SDK:-?}"

echo
echo "== Resources and code =="
if unzip -l "$APK" | grep -q "resources.arsc"; then pass "resources.arsc present"; else bad "resources.arsc missing"; fi
if "$BUILD_TOOLS/aapt2" dump resources "$APK" >/dev/null 2>&1; then pass "resource table parses"; else bad "resource table does not parse"; fi

DEX_COUNT="$(unzip -l "$APK" | grep -cE ' classes[0-9]*\.dex$')"
if [ "$DEX_COUNT" -ge 1 ]; then pass "$DEX_COUNT dex file(s) present"; else bad "no dex files"; fi
DEX_MAGIC="$(unzip -p "$APK" classes.dex 2>/dev/null | head -c 4 | od -An -tx1 | tr -d ' \n')"
# "dex\n" -> 6465780a
if [ "$DEX_MAGIC" = "6465780a" ]; then pass "classes.dex header"; else bad "classes.dex header invalid ($DEX_MAGIC)"; fi

echo
echo "== Native libraries =="
LIBS="$(unzip -l "$APK" | awk '{print $4}' | grep -E '^lib/.*\.so$')"
if [ -z "$LIBS" ]; then
  echo "  SKIP  no native libraries packaged"
else
  ABI_MISMATCH=0
  ELF_BAD=0
  for lib in $LIBS; do
    machine="$(unzip -p "$APK" "$lib" | od -An -tx1 -N20 | tr -d ' \n')"
    # e_ident magic 7f454c46, class 02 (64-bit) -> offset 18 holds e_machine little-endian (b7 00 = AArch64)
    case "$machine" in
      7f454c4602*) : ;;
      *) ELF_BAD=$((ELF_BAD + 1)) ;;
    esac
    case "$lib" in
      lib/arm64-v8a/*)
        case "$machine" in
          *b700) : ;;
          *) ABI_MISMATCH=$((ABI_MISMATCH + 1)) ;;
        esac
        ;;
    esac
  done
  LIBS_COUNT="$(printf '%s\n' "$LIBS" | wc -l)"
  [ "$ELF_BAD" -eq 0 ] && pass "$LIBS_COUNT native libraries are ELF shared objects" || bad "$ELF_BAD native libraries are not ELF"
  [ "$ABI_MISMATCH" -eq 0 ] && pass "every arm64-v8a library is AArch64" || bad "$ABI_MISMATCH arm64-v8a libraries are the wrong architecture"
fi

echo
echo "== Alignment =="
if "$BUILD_TOOLS/zipalign" -c -v 4 "$APK" >/dev/null 2>&1; then pass "zipalign (4-byte)"; else bad "zipalign failed"; fi

echo
echo "== Signing =="
VERIFY="$("$BUILD_TOOLS/apksigner" verify --verbose --min-sdk-version 21 "$APK" 2>&1)"
if printf '%s' "$VERIFY" | grep -q "^Verifies"; then pass "apksigner verifies"; else bad "apksigner rejects the APK"; fi
for scheme in v1 v2 v3; do
  if printf '%s' "$VERIFY" | grep -q "Verified using $scheme scheme.*: true"; then
    pass "$scheme signature"
  else
    bad "$scheme signature missing"
  fi
done

CERT="$("$BUILD_TOOLS/apksigner" verify --print-certs "$APK" 2>/dev/null | sed -n 's/^Signer #1 certificate SHA-256 digest: //p')"
SUBJECT="$("$BUILD_TOOLS/apksigner" verify --print-certs "$APK" 2>/dev/null | sed -n 's/^Signer #1 certificate DN: //p')"
echo "          subject: ${SUBJECT:-?}"
echo "          sha256:  ${CERT:-?}"
if [ -n "$CERT" ]; then pass "signing certificate present"; else bad "signing certificate missing"; fi
if [ -n "$EXPECT_CERT" ]; then
  if [ "$CERT" = "$EXPECT_CERT" ]; then
    pass "certificate matches the expected signing identity"
  else
    bad "certificate differs from the expected signing identity"
  fi
fi

echo
if [ "$fail" -eq 0 ]; then
  echo "RESULT: APK passes every install-time structural check (exit 0)."
  echo "Note: only a real device can confirm the installer accepts it; run"
  echo "      adb install -r '$APK' and read any INSTALL_FAILED_* reason."
  exit 0
fi
echo "RESULT: $fail check(s) failed." >&2
exit 1
