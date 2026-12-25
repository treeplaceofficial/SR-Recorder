#!/usr/bin/env bash
set -euo pipefail

MODE=""
APK=""
EXPECTED_CERT_SHA256="09516d4e1c6202cad61c0cece479a6694017b68e142246b103556185b2631f40"
EXPECTED_VERSION_NAME=""
MIN_VERSION_CODE="10000"
MAPPING_FILE=""

while [[ $# -gt 0 ]]; do
  case "$1" in
    --mode) MODE="$2"; shift 2 ;;
    --apk) APK="$2"; shift 2 ;;
    --expected-cert-sha256) EXPECTED_CERT_SHA256="${2//:/}"; shift 2 ;;
    --expected-version-name) EXPECTED_VERSION_NAME="$2"; shift 2 ;;
    --min-version-code) MIN_VERSION_CODE="$2"; shift 2 ;;
    --mapping) MAPPING_FILE="$2"; shift 2 ;;
    *)
      if [[ -z "$APK" && ! "$1" =~ ^-- ]]; then
        APK="$1"; shift
      else
        echo "Unknown argument: $1" >&2
        exit 2
      fi
      ;;
  esac
done

if [[ -z "$MODE" || -z "$APK" ]]; then
  echo "Usage: $0 --mode <debug|release-unsigned|release-signed> <apk> [options]" >&2
  exit 2
fi

if [[ ! -f "$APK" ]]; then
  echo "ERROR: APK file not found: $APK" >&2
  exit 1
fi

SDK_ROOT="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-/opt/android-sdk}}"
find_build_tool() {
  local tool="$1"
  if [[ -d "$SDK_ROOT/build-tools" ]]; then
    local found
    found="$(find "$SDK_ROOT/build-tools" -maxdepth 2 -type f -name "$tool" 2>/dev/null | sort -V | tail -n 1 || true)"
    if [[ -n "$found" && -x "$found" ]]; then
      echo "$found"
      return 0
    fi
  fi
  command -v "$tool"
}

AAPT2="$(find_build_tool aapt2)"
APKSIGNER="$(find_build_tool apksigner)"

echo "=== Zenkai APK Verification Gate ==="
echo "Mode:      $MODE"
echo "APK:       $APK"
echo "Size:      $(stat -c%s "$APK" 2>/dev/null || stat -f%z "$APK") bytes"
echo "SHA-256:   $(sha256sum "$APK" | awk '{print $1}')"
echo "aapt2:     $AAPT2"
echo "apksigner: $APKSIGNER"

if [[ -n "$MAPPING_FILE" ]]; then
  if [[ ! -s "$MAPPING_FILE" ]]; then
    echo "ERROR: Expected non-empty R8 mapping file at $MAPPING_FILE" >&2
    exit 1
  fi
  echo "R8 mapping verified: $MAPPING_FILE ($(wc -l < "$MAPPING_FILE") lines)"
fi

BADGING="$("$AAPT2" dump badging "$APK")"
XMLTREE="$("$AAPT2" dump xmltree "$APK" --file AndroidManifest.xml)"

CERT_OUT=""
if [[ "$MODE" == "release-signed" ]]; then
  CERT_OUT="$("$APKSIGNER" verify --verbose --print-certs "$APK")"
fi

export MODE APK EXPECTED_CERT_SHA256 EXPECTED_VERSION_NAME MIN_VERSION_CODE BADGING XMLTREE CERT_OUT

python3 - << 'PY'
import os
import re
import sys
import zipfile

mode = os.environ["MODE"]
apk_path = os.environ["APK"]
expected_cert = os.environ["EXPECTED_CERT_SHA256"].lower().replace(":", "")
expected_ver_name = os.environ["EXPECTED_VERSION_NAME"]
min_ver_code = int(os.environ["MIN_VERSION_CODE"])
badging = os.environ["BADGING"]
xmltree = os.environ["XMLTREE"]
cert_out = os.environ["CERT_OUT"]

errors = []

def fail(msg: str):
    errors.append(msg)

# 1. Package, versionCode, versionName, SDK versions
m_pkg = re.search(r"package:\s+name='([^']+)'\s+versionCode='(\d+)'\s+versionName='([^']+)'", badging)
if not m_pkg:
    fail("Could not parse package metadata from aapt2 dump badging")
    pkg_name, ver_code, ver_name = "", 0, ""
else:
    pkg_name, ver_code, ver_name = m_pkg.group(1), int(m_pkg.group(2)), m_pkg.group(3)
    want_pkg = "com.zenkai.recorder.debug" if mode == "debug" else "com.zenkai.recorder"
    if pkg_name != want_pkg:
        fail(f"Unexpected applicationId '{pkg_name}', expected '{want_pkg}'")
    if ver_code < min_ver_code:
        fail(f"versionCode {ver_code} is below minimum {min_ver_code}")
    if expected_ver_name:
        want_ver = f"{expected_ver_name}-debug" if mode == "debug" else expected_ver_name
        if ver_name != want_ver:
            fail(f"versionName '{ver_name}' does not match expected '{want_ver}'")

m_min = re.search(r"minSdkVersion:'(\d+)'", badging)
m_tgt = re.search(r"targetSdkVersion:'(\d+)'", badging)
if not m_min or m_min.group(1) != "26":
    fail(f"Unexpected minSdkVersion: {m_min.group(1) if m_min else 'missing'} (expected 26)")
if not m_tgt or m_tgt.group(1) != "37":
    fail(f"Unexpected targetSdkVersion: {m_tgt.group(1) if m_tgt else 'missing'} (expected 37)")

# 2. Debuggable flag
is_debuggable = ("application-debuggable" in badging) or bool(re.search(r"android:debuggable\([^)]*\)=true", xmltree))
if mode in ("release-unsigned", "release-signed") and is_debuggable:
    fail("Release APK MUST NOT be debuggable (SR-APK-005)")
if mode == "debug" and not is_debuggable:
    fail("Debug APK should have debuggable=true")

# 3. Permissions policy (Offline-first: strictly no INTERNET or unexpected permissions)
perms = set(re.findall(r"uses-permission:\s+name='([^']+)'", badging))
forbidden_perms = {
    "android.permission.INTERNET",
    "android.permission.ACCESS_NETWORK_STATE",
    "android.permission.ACCESS_WIFI_STATE",
    "android.permission.CHANGE_WIFI_STATE",
    "android.permission.READ_CONTACTS",
    "android.permission.ACCESS_FINE_LOCATION",
    "android.permission.ACCESS_COARSE_LOCATION",
    "android.permission.MANAGE_EXTERNAL_STORAGE",
    "android.permission.REQUEST_INSTALL_PACKAGES",
    "android.permission.READ_PHONE_STATE",
}
found_forbidden = perms & forbidden_perms
if found_forbidden:
    fail(f"FORBIDDEN permissions present in APK (SR-PROD-004 / SR-CI-003): {sorted(found_forbidden)}")

allowed_perms = {
    "android.permission.FOREGROUND_SERVICE",
    "android.permission.FOREGROUND_SERVICE_MEDIA_PROJECTION",
    "android.permission.FOREGROUND_SERVICE_MICROPHONE",
    "android.permission.FOREGROUND_SERVICE_CAMERA",
    "android.permission.FOREGROUND_SERVICE_SPECIAL_USE",
    "android.permission.POST_NOTIFICATIONS",
    "android.permission.POST_PROMOTED_NOTIFICATIONS",
    "android.permission.RECORD_AUDIO",
    "android.permission.CAMERA",
    "android.permission.SYSTEM_ALERT_WINDOW",
    "android.permission.READ_MEDIA_VIDEO",
    "android.permission.READ_MEDIA_IMAGES",
    "android.permission.READ_EXTERNAL_STORAGE",
    "android.permission.WRITE_EXTERNAL_STORAGE",
    "android.permission.WAKE_LOCK",
    f"{pkg_name}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION",
}
unexpected_perms = perms - allowed_perms
if unexpected_perms:
    fail(f"Unapproved permissions detected in merged manifest: {sorted(unexpected_perms)}")

# 4. Component export & permission hardening (SR-SEC-004, SR-CI-003)
comp_tags = {"activity", "activity-alias", "service", "receiver", "provider"}
components = []
cur = None
cur_indent = -1

for raw in xmltree.splitlines():
    stripped = raw.lstrip(" ")
    indent = len(raw) - len(stripped)
    m_el = re.match(r"E:\s+([A-Za-z0-9_-]+)\s+\(line=\d+\)", stripped)
    if m_el:
        tag = m_el.group(1)
        if cur is not None and indent <= cur_indent:
            components.append(cur)
            cur = None
        if tag in comp_tags:
            cur = {"tag": tag, "attrs": {}}
            cur_indent = indent
        continue
    if cur is not None and indent == cur_indent + 2:
        m_at = re.match(r'A:\s+(?:http://schemas\.android\.com/apk/res/android:)?([A-Za-z0-9_]+)(?:\([^)]*\))?=(.+)', stripped)
        if m_at:
            k, v = m_at.group(1), m_at.group(2)
            m_str = re.match(r'"([^"]*)"', v)
            cur["attrs"][k] = m_str.group(1) if m_str else v.strip()

if cur is not None:
    components.append(cur)

allowed_exported = {
    "com.srrecorder.app.ui.MainActivity",
    "com.srrecorder.app.LauncherZenkaiDark",
    "com.srrecorder.app.LauncherZenkaiLight",
    "com.srrecorder.app.LauncherZenkaiAdaptive",
    "com.srrecorder.app.LauncherSrDark",
    "com.srrecorder.app.LauncherSrLight",
    "com.srrecorder.app.LauncherSrAdaptive",
    "com.srrecorder.app.IconTonal",
    "com.srrecorder.app.IconAmoled",
    "com.srrecorder.app.IconAdaptive",
    "com.srrecorder.app.IconClassic",
    "com.srrecorder.app.IconNeon",
    "com.srrecorder.app.IconMint",
    "com.srrecorder.app.tile.RecordTile",
    "com.srrecorder.app.tile.ShotTile",
    "androidx.profileinstaller.ProfileInstallReceiver",
}
if mode == "debug":
    allowed_exported.add("androidx.compose.ui.tooling.PreviewActivity")

must_not_export = {
    "com.srrecorder.app.rec.ProjectionActivity",
    "com.srrecorder.app.rec.CaptureService",
    "com.srrecorder.app.rec.BubbleService",
    "com.srrecorder.app.rec.DoneReceiver",
    "androidx.core.content.FileProvider",
}

seen_names = set()
for c in components:
    name = c["attrs"].get("name", "")
    if name.startswith("."):
        name = "com.srrecorder.app" + name
    seen_names.add(name)
    exported = c["attrs"].get("exported") == "true"
    perm = c["attrs"].get("permission", "")
    if name in must_not_export and exported:
        fail(f"Internal component {name} MUST NOT be exported")
    if exported and name not in allowed_exported:
        fail(f"Unexpected exported {c['tag']} in manifest: {name}")
    if name in ("com.srrecorder.app.tile.RecordTile", "com.srrecorder.app.tile.ShotTile"):
        if perm != "android.permission.BIND_QUICK_SETTINGS_TILE":
            fail(f"Tile {name} missing BIND_QUICK_SETTINGS_TILE permission guard")
    if name == "androidx.profileinstaller.ProfileInstallReceiver" and exported:
        if perm != "android.permission.DUMP":
            fail(f"ProfileInstallReceiver missing android.permission.DUMP guard (got '{perm}')")

for req_comp in ("com.srrecorder.app.ui.MainActivity", "com.srrecorder.app.rec.CaptureService", "com.srrecorder.app.rec.ProjectionActivity"):
    if req_comp not in seen_names:
        fail(f"Required core component missing from manifest: {req_comp}")

# 5. ZIP contents: DEX, forbidden embedded files, ABI parity
forbidden_suffixes = (".jks", ".keystore", ".p12", ".pfx", ".pem", "keystore.properties", "signing.properties", "DebugProbesKt.bin")
with zipfile.ZipFile(apk_path, "r") as zf:
    entries = zf.namelist()
    dex_files = [e for e in entries if re.match(r"^classes\d*\.dex$", e)]
    if not dex_files:
        fail("APK contains no classes.dex")
    for e in entries:
        if e.endswith(forbidden_suffixes):
            fail(f"Forbidden secret or debug artifact packaged inside APK: {e}")
    abi_libs = {}
    for e in entries:
        m_so = re.match(r"^lib/([^/]+)/([^/]+\.so)$", e)
        if m_so:
            abi_libs.setdefault(m_so.group(1), set()).add(m_so.group(2))
    if abi_libs:
        for required_abi in ("arm64-v8a", "armeabi-v7a"):
            if required_abi not in abi_libs:
                fail(f"Missing required device ABI '{required_abi}' in APK lib/ (found: {sorted(abi_libs)})")
        ref_abi = next(iter(abi_libs))
        ref_set = abi_libs[ref_abi]
        for abi, libs in sorted(abi_libs.items()):
            if libs != ref_set:
                fail(f"ABI native library mismatch between {ref_abi} ({sorted(ref_set)}) and {abi} ({sorted(libs)})")

# 6. Signature verification (release-signed)
if mode == "release-signed":
    if "Verified using v2 scheme (APK Signature Scheme v2): true" not in cert_out:
        fail("Release APK must be signed with APK Signature Scheme v2")
    if "Verified using v3 scheme (APK Signature Scheme v3): true" not in cert_out:
        fail("Release APK must be signed with APK Signature Scheme v3")
    digests = sorted(set(d.lower() for d in re.findall(r"certificate SHA-256 digest:\s*([0-9a-fA-F]{64})", cert_out)))
    if not digests:
        fail("Could not extract Signer SHA-256 digest from apksigner output")
    else:
        if len(digests) != 1:
            fail(f"Expected exactly one signing certificate, got {digests}")
        actual = digests[0]
        # Standard AOSP / debug certificate subjects
        if "CN=Android Debug" in cert_out:
            fail("Release APK is signed with an Android Debug key! (SR-CI-006)")
        if expected_cert and actual != expected_cert:
            fail(f"Certificate SHA-256 mismatch: got {actual}, expected {expected_cert}")

if errors:
    print("\nAPK VERIFICATION FAILED:", file=sys.stderr)
    for err in errors:
        print(f"  - {err}", file=sys.stderr)
    sys.exit(1)

print(f"Package:   {pkg_name} v{ver_name} ({ver_code})")
print(f"Perms:     {len(perms)} verified (0 network permissions)")
print(f"ABIs:      {sorted(abi_libs.keys()) if abi_libs else ['universal-no-jni']}")
if mode == "release-signed":
    print(f"Cert SHA256: {expected_cert} (V2+V3 verified)")
print("APK VERIFICATION PASSED.")
PY
