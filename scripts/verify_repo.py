#!/usr/bin/env python3
"""
Zenkai Repository, Localization, Manifest & Dependency License Gate.
Runs in CI, Release, and locally with zero third-party Python packages.
"""

from __future__ import annotations

import os
import re
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
ANDROID_NS = "{http://schemas.android.com/apk/res/android}"
TOOLS_NS = "{http://schemas.android.com/tools}"

REQUIRED_FILES = [
    "README.md",
    "CHANGELOG.md",
    "LICENSE",
    "NOTICE",
    "SECURITY.md",
    "CONTRIBUTING.md",
    "CODE_OF_CONDUCT.md",
    "SUPPORT.md",
    "docs/ARCHITECTURE.md",
    "docs/TESTING.md",
    "docs/COMPATIBILITY.md",
    "docs/LOCALIZATION.md",
    "docs/RELEASING.md",
    ".github/CODEOWNERS",
    ".github/dependabot.yml",
    ".github/pull_request_template.md",
    ".github/ISSUE_TEMPLATE/config.yml",
    ".github/ISSUE_TEMPLATE/bug_report.yml",
    ".github/ISSUE_TEMPLATE/feature_request.yml",
    ".github/workflows/ci.yml",
    ".github/workflows/release.yml",
    ".github/workflows/dependency-review.yml",
    ".github/workflows/codeql.yml",
]

# Explicitly audited GPL-3.0-compatible third-party dependency prefixes.
APPROVED_DEP_LICENSES = {
    "androidx.": "Apache-2.0",
    "org.jetbrains.kotlin": "Apache-2.0",
    "org.jetbrains.kotlinx": "Apache-2.0",
    "com.android.application": "Apache-2.0",
    "junit:junit": "EPL-1.0 (test-only)",
    "org.json:json": "Public Domain / JSON (test-only)",
}

FORBIDDEN_PERMS = {
    "android.permission.ACCESS_NETWORK_STATE",
    "android.permission.ACCESS_WIFI_STATE",
    "android.permission.CHANGE_WIFI_STATE",
    "android.permission.QUERY_ALL_PACKAGES",
    "android.permission.READ_CONTACTS",
    "android.permission.ACCESS_FINE_LOCATION",
    "android.permission.ACCESS_COARSE_LOCATION",
    "android.permission.MANAGE_EXTERNAL_STORAGE",
    "android.permission.READ_PHONE_STATE",
}

FMT_SPEC_RE = re.compile(r"%(?:\d+\$)?[-#+0,(]*\d*(?:\.\d+)?[bBhHsScCdoxXeEfgGaA]")


def check_required_files(errors: list[str]) -> int:
    ok = 0
    for rel in REQUIRED_FILES:
        p = ROOT / rel
        if not p.is_file():
            errors.append(f"Missing required file: {rel}")
        elif p.stat().st_size == 0:
            errors.append(f"Required file is empty: {rel}")
        else:
            ok += 1
    return ok


def check_license_and_notice(errors: list[str]) -> None:
    lic = (ROOT / "LICENSE").read_text(encoding="utf-8", errors="replace")
    if "GNU GENERAL PUBLIC LICENSE" not in lic or "Version 3, 29 June 2007" not in lic:
        errors.append("LICENSE does not contain verbatim GNU General Public License v3.0")

    notice = (ROOT / "NOTICE").read_text(encoding="utf-8", errors="replace")
    for token in ("Raitorinkus", "https://github.com/treeplaceofficial/Zenkai", "Section 7(b)"):
        if token not in notice:
            errors.append(f"NOTICE is missing required attribution token: '{token}'")


def check_gradle_and_licenses(errors: list[str]) -> tuple[list[str], list[str]]:
    app_gradle = (ROOT / "app/build.gradle.kts").read_text(encoding="utf-8")
    root_gradle = (ROOT / "build.gradle.kts").read_text(encoding="utf-8")

    expected_settings = {
        'applicationId = "com.zenkai.recorder"': "applicationId",
        "minSdk = 26": "minSdk",
        "targetSdk = 37": "targetSdk",
        "compileSdk = 37": "compileSdk",
        "includeInApk = false": "dependenciesInfo.includeInApk",
    }
    for needle, label in expected_settings.items():
        if needle not in app_gradle:
            errors.append(f"app/build.gradle.kts missing expected {label} setting: `{needle}`")

    # Parse localeFilters
    m_loc = re.search(r"localeFilters\s*\+=\s*listOf\((.*?)\)", app_gradle, re.S)
    locale_filters: list[str] = []
    if not m_loc:
        errors.append("Could not parse localeFilters in app/build.gradle.kts")
    else:
        locale_filters = re.findall(r'"([^"]+)"', m_loc.group(1))
        if len(locale_filters) != 20:
            errors.append(f"Expected 20 entries in localeFilters, found {len(locale_filters)}")

    # Audit declared dependencies and plugins against GPL-3.0-compatible allowlist
    deps: list[str] = []
    for text in (root_gradle, app_gradle):
        deps.extend(re.findall(r'(?:implementation|debugImplementation|testImplementation|androidTestImplementation|id)\(\s*"([^"]+)"\s*\)', text))

    unapproved: list[str] = []
    for dep in sorted(set(deps)):
        if not any(dep.startswith(prefix) for prefix in APPROVED_DEP_LICENSES):
            unapproved.append(dep)
    if unapproved:
        errors.append(
            "Unreviewed third-party dependencies (verify GPL-3.0 compatibility and update scripts/verify_repo.py): "
            + ", ".join(unapproved)
        )
    return locale_filters, sorted(set(deps))


def check_manifest(errors: list[str]) -> None:
    manifest_path = ROOT / "app/src/main/AndroidManifest.xml"
    try:
        tree = ET.parse(manifest_path)
    except ET.ParseError as exc:
        errors.append(f"AndroidManifest.xml XML parse error: {exc}")
        return

    root = tree.getroot()
    for elem in root.findall("uses-permission"):
        name = elem.attrib.get(f"{ANDROID_NS}name", "")
        node_action = elem.attrib.get(f"{TOOLS_NS}node", "")
        if name in FORBIDDEN_PERMS and node_action != "remove":
            errors.append(f"Forbidden permission declared in AndroidManifest.xml without tools:node=\"remove\": {name}")

    app_el = root.find("application")
    if app_el is None:
        errors.append("AndroidManifest.xml missing <application> element")
        return

    if app_el.attrib.get(f"{ANDROID_NS}supportsRtl") != "true":
        errors.append("AndroidManifest.xml <application> must set android:supportsRtl=\"true\" for ar/ur RTL support")

    capture_ok = False
    for svc in app_el.findall("service"):
        if svc.attrib.get(f"{ANDROID_NS}name", "").endswith(".CaptureService"):
            fg_type = svc.attrib.get(f"{ANDROID_NS}foregroundServiceType", "")
            if "mediaProjection" in fg_type:
                capture_ok = True
            else:
                errors.append(f"CaptureService foregroundServiceType missing mediaProjection: '{fg_type}'")
    if not capture_ok:
        errors.append("CaptureService with mediaProjection foregroundServiceType not found in AndroidManifest.xml")


def parse_strings(path: Path) -> tuple[dict[str, tuple[str, bool, bool]], dict[str, set[str]]]:
    tree = ET.parse(path)
    root = tree.getroot()
    strings: dict[str, tuple[str, bool, bool]] = {}
    plurals: dict[str, set[str]] = {}
    for child in root:
        if child.tag == "string":
            name = child.attrib["name"]
            formatted = child.attrib.get("formatted", "true").lower() != "false"
            translatable = child.attrib.get("translatable", "true").lower() != "false"
            text = "".join(child.itertext())
            strings[name] = (text, formatted, translatable)
        elif child.tag == "plurals":
            name = child.attrib["name"]
            plurals[name] = {item.attrib["quantity"] for item in child.findall("item")}
    return strings, plurals


def format_signature(text: str) -> list[str]:
    cleaned = text.replace("%%", "")
    return sorted(FMT_SPEC_RE.findall(cleaned))


def check_localizations(locale_filters: list[str], errors: list[str]) -> tuple[int, int]:
    res_dir = ROOT / "app/src/main/res"
    base_path = res_dir / "values/strings.xml"
    try:
        base_strings, base_plurals = parse_strings(base_path)
    except ET.ParseError as exc:
        errors.append(f"Base values/strings.xml parse error: {exc}")
        return 0, 0

    translatable_keys = {k for k, (_, _, tr) in base_strings.items() if tr}
    locale_dirs = sorted(p.name for p in res_dir.glob("values-*") if (p / "strings.xml").is_file())
    found_qualifiers = {"en"} | {d.removeprefix("values-") for d in locale_dirs}
    expected_qualifiers = set(locale_filters)
    if expected_qualifiers and found_qualifiers != expected_qualifiers:
        missing = sorted(expected_qualifiers - found_qualifiers)
        extra = sorted(found_qualifiers - expected_qualifiers)
        if missing:
            errors.append(f"Locales in localeFilters missing res/values-*/strings.xml: {missing}")
        if extra:
            errors.append(f"res/values-*/strings.xml not listed in localeFilters: {extra}")

    for folder in ["values"] + locale_dirs:
        p = res_dir / folder / "strings.xml"
        try:
            loc_strings, loc_plurals = parse_strings(p)
        except ET.ParseError as exc:
            errors.append(f"{folder}/strings.xml XML parse error: {exc}")
            continue

        if folder != "values":
            missing_keys = sorted(translatable_keys - set(loc_strings))
            extra_keys = sorted(set(loc_strings) - set(base_strings))
            if missing_keys:
                errors.append(f"{folder}/strings.xml missing {len(missing_keys)} keys (e.g. {missing_keys[:5]})")
            if extra_keys:
                errors.append(f"{folder}/strings.xml has {len(extra_keys)} extra keys (e.g. {extra_keys[:5]})")

            missing_plurals = sorted(set(base_plurals) - set(loc_plurals))
            if missing_plurals:
                errors.append(f"{folder}/strings.xml missing plurals: {missing_plurals}")

        for key, (val, formatted, _) in loc_strings.items():
            # Unescaped apostrophe check (ignore quoted strings wrapped in double quotes)
            stripped = val.strip()
            if not (stripped.startswith('"') and stripped.endswith('"')):
                if re.search(r"(?<!\\)'", val):
                    errors.append(f"{folder}/strings.xml key '{key}' contains unescaped apostrophe")
            if folder != "values" and key in base_strings:
                base_val, base_fmt, _ = base_strings[key]
                if base_fmt and formatted and format_signature(base_val) != format_signature(val):
                    errors.append(
                        f"{folder}/strings.xml key '{key}' format specifier mismatch: "
                        f"base={format_signature(base_val)} vs loc={format_signature(val)}"
                    )

    return len(found_qualifiers), len(base_strings)


def write_summary(summary_lines: list[str]) -> None:
    summary_path = os.environ.get("GITHUB_STEP_SUMMARY")
    if summary_path:
        with open(summary_path, "a", encoding="utf-8") as fh:
            fh.write("\n".join(summary_lines) + "\n\n")


def main() -> int:
    errors: list[str] = []
    docs_count = check_required_files(errors)
    check_license_and_notice(errors)
    locale_filters, deps = check_gradle_and_licenses(errors)
    check_manifest(errors)
    locale_count, string_count = check_localizations(locale_filters, errors)

    print("=== Zenkai Repository, Localization & Governance Gate ===")
    print(f"Required files:    {docs_count}/{len(REQUIRED_FILES)}")
    print(f"Localizations:     {locale_count} languages ({string_count} base strings)")
    print(f"Audited deps:      {len(deps)} Gradle coordinates/plugins (GPL-3.0 compatible)")
    print("Manifest & SDK:    minSdk=26, targetSdk=37, supportsRtl=true, MediaProjection FGS")

    summary = [
        "### Zenkai Repository & Governance Gate",
        f"- **Required OSS & governance files**: {docs_count}/{len(REQUIRED_FILES)}",
        f"- **Built-in localizations**: {locale_count} languages × {string_count} strings",
        f"- **Audited dependencies/plugins**: {len(deps)} (all GPL-3.0 compatible)",
        "- **Android compatibility invariants**: `minSdk=26`, `targetSdk=37`, `supportsRtl=true`, `MediaProjection` FGS",
    ]

    if errors:
        print("\nREPOSITORY VERIFICATION FAILED:", file=sys.stderr)
        summary.append(f"- **Status**: FAILED ({len(errors)} error(s))")
        for err in errors:
            print(f"  - {err}", file=sys.stderr)
            summary.append(f"  - {err}")
        write_summary(summary)
        return 1

    print("REPOSITORY VERIFICATION PASSED.")
    summary.append("- **Status**: PASSED")
    write_summary(summary)
    return 0


if __name__ == "__main__":
    sys.exit(main())
