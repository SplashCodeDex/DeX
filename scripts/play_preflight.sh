#!/usr/bin/env bash
# Google Play pre-submission audit for the DeX Android app (docs/IMPLEMENTATION_PLAN.md Phase 9).
#
# Fails (non-zero exit) when ANY of the following is violated:
#   1. The MERGED AndroidManifest.xml (app + every library) requests a banned permission.
#   2. A native Android .so artifact has an ELF PT_LOAD segment aligned below 16 KB (0x4000).
#   3. Required prominent-disclosure strings (Notification Access, Photo/Video) are missing or
#      the notification disclosure is not wired into app code.
#
# Usage:
#   scripts/play_preflight.sh [--manifest <path>]... [--so-dir <dir>]... [--apk <file>]
#                             [--require-all-native] [--allow-source-manifest] [--allow-missing-native]
#
#   --manifest <path>        merged manifest to audit (repeatable). Default: auto-discover the merged
#                            manifest(s) under DeX/app/build/intermediates (run `:app:assembleRelease`
#                            or `:app:processReleaseMainManifest` first).
#   --so-dir <dir>           directory searched recursively for *.so (repeatable). Default:
#                            DeX/app/src/main/jniLibs and DeX/app/build/intermediates/merged_native_libs.
#   --apk <file>             also audit every lib/**/*.so inside this APK and (if aapt2 is available)
#                            its packaged AndroidManifest.xml permissions.
#   --require-all-native     require libdex_quic.so, libdex_media.so and libdex_store.so (default: only
#                            libdex_quic.so is mandatory; others are audited when present).
#   --allow-source-manifest  if no merged manifest exists, audit the source manifest instead (honours
#                            tools:node="remove"). NOT a substitute for the merged check before release.
#   --allow-missing-native   warn instead of failing when no Android .so artifacts exist locally
#                            (for environments without Android NDK; NEVER use in release CI).
#
# Environment: ANDROID_HOME (used to locate llvm-readelf in the NDK and aapt2 in build-tools).
set -uo pipefail

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
APP_DIR="${REPO_ROOT}/DeX/app"

MANIFESTS=()
SO_DIRS=()
APK=""
REQUIRE_ALL_NATIVE=0
ALLOW_SOURCE_MANIFEST=0
ALLOW_MISSING_NATIVE=0
TMP_APK=""
trap '[[ -n "${TMP_APK}" ]] && rm -rf "${TMP_APK}"' EXIT

while [[ $# -gt 0 ]]; do
    case "$1" in
        --manifest) MANIFESTS+=("$2"); shift 2 ;;
        --so-dir) SO_DIRS+=("$2"); shift 2 ;;
        --apk) APK="$2"; shift 2 ;;
        --require-all-native) REQUIRE_ALL_NATIVE=1; shift ;;
        --allow-source-manifest) ALLOW_SOURCE_MANIFEST=1; shift ;;
        --allow-missing-native) ALLOW_MISSING_NATIVE=1; shift ;;
        -h|--help) sed -n '2,28p' "${BASH_SOURCE[0]}"; exit 0 ;;
        *) echo "Unknown argument: $1" >&2; exit 2 ;;
    esac
done

FAILURES=0
fail() { echo "  [FAIL] $*" >&2; FAILURES=$((FAILURES + 1)); }
ok() { echo "  [OK] $*"; }
warn() { echo "  [WARN] $*" >&2; }

BANNED_PERMISSIONS=(
    android.permission.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS
    android.permission.SYSTEM_ALERT_WINDOW
    android.permission.MANAGE_EXTERNAL_STORAGE
    android.permission.BIND_ACCESSIBILITY_SERVICE
    android.permission.READ_SMS
    android.permission.SEND_SMS
    android.permission.RECEIVE_SMS
    android.permission.READ_CALL_LOG
    android.permission.REQUEST_INSTALL_PACKAGES
)

find_aapt2() {
    local sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}" cand
    if command -v aapt2 >/dev/null 2>&1; then command -v aapt2; return; fi
    if [[ -n "${sdk}" && -d "${sdk}/build-tools" ]]; then
        cand="$(ls -1 "${sdk}"/build-tools/*/aapt2 2>/dev/null | sort -V | tail -n 1)"
        if [[ -n "${cand}" && -x "${cand}" ]]; then echo "${cand}"; return; fi
    fi
}

# ---------------------------------------------------------------------------------------------
# 1. Manifest permissions
# ---------------------------------------------------------------------------------------------
echo "==> [1/3] Banned permissions in merged manifest"

audit_manifest() {
    local manifest="$1" mode="$2"
    python3 - "$manifest" "$mode" "${BANNED_PERMISSIONS[@]}" <<'PY'
import sys
import xml.etree.ElementTree as ET

path, mode, *banned = sys.argv[1:]
ANDROID = "{http://schemas.android.com/apk/res/android}"
TOOLS = "{http://schemas.android.com/tools}"
root = ET.parse(path).getroot()

requested, banned_hits, banned_services = set(), [], []
for el in root.iter():
    if el.tag in ("uses-permission", "uses-permission-sdk-23", "permission"):
        if mode == "source" and el.get(TOOLS + "node") == "remove":
            continue  # explicit removal marker in a source manifest
        name = el.get(ANDROID + "name")
        if name:
            requested.add(name)
    if el.tag == "service" and el.get(ANDROID + "permission") == "android.permission.BIND_ACCESSIBILITY_SERVICE":
        banned_services.append(el.get(ANDROID + "name", "?"))

for name in sorted(requested):
    if name in banned:
        banned_hits.append(name)

print(f"     {path} ({mode}): {len(requested)} permissions declared")
for name in banned_hits:
    print(f"BANNED permission: {name}")
for svc in banned_services:
    print(f"BANNED accessibility service: {svc}")
sys.exit(1 if banned_hits or banned_services else 0)
PY
}

audit_apk_manifest() {
    local apk="$1" aapt2_bin="$2" perms tree hit=0
    perms="$("${aapt2_bin}" dump permissions "${apk}" 2>/dev/null || true)"
    tree="$("${aapt2_bin}" dump xmltree "${apk}" --file AndroidManifest.xml 2>/dev/null || true)"
    if [[ -z "${perms}" && -z "${tree}" ]]; then
        fail "Failed to inspect AndroidManifest.xml inside ${apk} using ${aapt2_bin}"
        return 1
    fi
    for p in "${BANNED_PERMISSIONS[@]}"; do
        if grep -Fq "'${p}'" <<<"${perms}" || grep -Fq "\"${p}\"" <<<"${tree}" || grep -Fq "${p}" <<<"${perms}"; then
            echo "BANNED permission in APK: ${p}" >&2
            hit=1
        fi
    done
    if (( hit )); then
        fail "banned permission(s) inside APK ${apk}"
        return 1
    fi
    ok "no banned permissions in APK ${apk} (via $(basename "${aapt2_bin}"))"
    return 0
}

if [[ ${#MANIFESTS[@]} -eq 0 ]]; then
    while IFS= read -r m; do MANIFESTS+=("$m"); done < <(
        find "${APP_DIR}/build/intermediates" \
            \( -path '*merged_manifest*' -o -path '*packaged_manifests*' \) \
            -name AndroidManifest.xml 2>/dev/null | sort
    )
fi

AAPT2="$(find_aapt2 || true)"
APK_MANIFEST_AUDITED=0
if [[ -n "${APK}" ]]; then
    if [[ ! -f "${APK}" ]]; then
        fail "APK not found: ${APK}"
    elif [[ -n "${AAPT2}" ]]; then
        audit_apk_manifest "${APK}" "${AAPT2}" || true
        APK_MANIFEST_AUDITED=1
    else
        warn "aapt2 not found; APK manifest permissions skipped (pass --manifest or install Android build-tools)"
    fi
fi

MANIFEST_MODE="merged"
if [[ ${#MANIFESTS[@]} -eq 0 ]]; then
    if [[ ${APK_MANIFEST_AUDITED} -eq 1 ]]; then
        :
    elif [[ ${ALLOW_SOURCE_MANIFEST} -eq 1 ]]; then
        warn "No merged manifest found; auditing SOURCE manifest only."
        MANIFESTS+=("${APP_DIR}/src/main/AndroidManifest.xml")
        MANIFEST_MODE="source"
    else
        fail "No merged manifest found under ${APP_DIR}/build/intermediates. Run 'cd DeX && sh ./gradlew :app:assembleDebug' or ':app:processReleaseMainManifest' (or pass --manifest <path>)."
    fi
fi

for m in "${MANIFESTS[@]}"; do
    if [[ ! -f "$m" ]]; then fail "Manifest not found: $m"; continue; fi
    if out="$(audit_manifest "$m" "${MANIFEST_MODE}" 2>&1)"; then
        echo "${out}"; ok "no banned permissions in ${m#${REPO_ROOT}/}"
    else
        echo "${out}" >&2; fail "banned permission(s)/services in ${m#${REPO_ROOT}/}"
    fi
done

# ---------------------------------------------------------------------------------------------
# 2. 16 KB ELF alignment
# ---------------------------------------------------------------------------------------------
echo "==> [2/3] 16 KB (0x4000) ELF page alignment of Android .so artifacts"

find_readelf() {
    local sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}" cand
    if command -v llvm-readelf >/dev/null 2>&1; then command -v llvm-readelf; return; fi
    if [[ -n "${sdk}" && -d "${sdk}/ndk" ]]; then
        cand="$(ls -1 "${sdk}"/ndk/*/toolchains/llvm/prebuilt/*/bin/llvm-readelf 2>/dev/null | sort -V | tail -n 1)"
        if [[ -n "${cand}" ]]; then echo "${cand}"; return; fi
    fi
    if command -v readelf >/dev/null 2>&1; then command -v readelf; return; fi
}
READELF="$(find_readelf || true)"

check_so() {
    local so="$1" label="${2:-$1}" elf_hdr align count=0 bad=""
    elf_hdr="$("${READELF}" -h "${so}" 2>/dev/null || true)"
    if [[ -z "${elf_hdr}" ]]; then
        fail "${label}: unreadable ELF header (not a valid .so?)"
        return
    fi
    if grep -qE "Class:[[:space:]]*ELF32" <<<"${elf_hdr}"; then
        ok "${label}: 32-bit ELF (exempt from 16 KB alignment requirement)"
        return
    fi
    # `readelf -lW` prints "LOAD <offset> <vaddr> <paddr> <filesz> <memsz> <flags...> <align>"; p_align is last.
    while IFS= read -r align; do
        if [[ ! "${align}" =~ ^(0x[0-9a-fA-F]+|[0-9]+)$ ]]; then
            fail "${label}: unexpected PT_LOAD alignment token '${align}'"
            return
        fi
        count=$((count + 1))
        if (( align < 16384 )); then bad+="${align} "; fi
    done < <("${READELF}" -lW "${so}" 2>/dev/null | awk '$1 == "LOAD" { print $NF }')
    if (( count == 0 )); then fail "${label}: no PT_LOAD segments readable (not an ELF?)"; return; fi
    if [[ -n "${bad}" ]]; then fail "${label}: PT_LOAD p_align below 0x4000: ${bad}"; else ok "${label}: ${count} PT_LOAD segments >= 0x4000"; fi
}

if [[ -z "${READELF}" ]]; then
    fail "Neither llvm-readelf nor readelf available; cannot verify ELF alignment."
else
    echo "     using ${READELF}"
    if [[ ${#SO_DIRS[@]} -eq 0 ]]; then
        SO_DIRS=("${APP_DIR}/src/main/jniLibs" "${APP_DIR}/build/intermediates/merged_native_libs" "${APP_DIR}/build/intermediates/stripped_native_libs")
    fi
    SO_FILES=()
    for d in "${SO_DIRS[@]}"; do
        [[ -d "$d" ]] || continue
        while IFS= read -r f; do SO_FILES+=("$f"); done < <(find "$d" -name '*.so' -type f | sort)
    done
    if [[ -n "${APK}" && -f "${APK}" ]]; then
        TMP_APK="$(mktemp -d)"
        if unzip -q -o "${APK}" 'lib/*' -d "${TMP_APK}" 2>/dev/null; then
            while IFS= read -r f; do SO_FILES+=("$f"); done < <(find "${TMP_APK}/lib" -name '*.so' -type f | sort)
        fi
    fi
    # Only audit 64-bit ABIs (arm64-v8a / x86_64); 32-bit ABIs are exempt from the 16 KB requirement.
    AUDITED=0
    for so in "${SO_FILES[@]}"; do
        case "$so" in */armeabi/*|*/armeabi-v7a/*|*/x86/*) continue ;; esac
        check_so "$so" "${so#${REPO_ROOT}/}"
        AUDITED=$((AUDITED + 1))
    done
    if (( AUDITED == 0 )); then
        if [[ ${ALLOW_MISSING_NATIVE} -eq 1 ]]; then
            warn "No Android .so artifacts found (Android NDK not built locally; skipped via --allow-missing-native)."
        else
            fail "No Android .so artifacts found (expected libdex_quic.so; run scripts/build-android-quic.sh)."
        fi
    else
        REQUIRED_LIBS=(libdex_quic.so)
        if [[ ${REQUIRE_ALL_NATIVE} -eq 1 ]]; then REQUIRED_LIBS=(libdex_quic.so libdex_media.so libdex_store.so); fi
        for lib in "${REQUIRED_LIBS[@]}"; do
            found=0
            for so in "${SO_FILES[@]}"; do [[ "$(basename "$so")" == "$lib" ]] && found=1; done
            if (( found )); then
                ok "${lib} present"
            elif [[ ${ALLOW_MISSING_NATIVE} -eq 1 ]]; then
                warn "${lib} missing from audited artifacts (skipped via --allow-missing-native)"
            else
                fail "${lib} missing from audited artifacts"
            fi
        done
        if [[ ${REQUIRE_ALL_NATIVE} -eq 0 ]]; then
            for lib in libdex_media.so libdex_store.so; do
                found=0
                for so in "${SO_FILES[@]}"; do [[ "$(basename "$so")" == "$lib" ]] && found=1; done
                (( found )) || warn "${lib} not packaged for Android (audited only when present; use --require-all-native to enforce)"
            done
        fi
    fi
fi

# ---------------------------------------------------------------------------------------------
# 3. Prominent disclosures
# ---------------------------------------------------------------------------------------------
echo "==> [3/3] Prominent disclosure strings (Notification Access + Photo/Video)"
STRINGS="${APP_DIR}/src/main/res/values/strings.xml"
if [[ ! -f "${STRINGS}" ]]; then
    fail "strings.xml not found at ${STRINGS}"
else
    string_value() {
        python3 - "${STRINGS}" "$1" <<'PY'
import sys
import xml.etree.ElementTree as ET
for el in ET.parse(sys.argv[1]).getroot().iter("string"):
    if el.get("name") == sys.argv[2]:
        print("".join(el.itertext()).strip())
        break
PY
    }
    for key in notif_disclosure_title notif_disclosure_body notif_disclosure_continue notif_disclosure_cancel; do
        val="$(string_value "$key")"
        if [[ -z "${val}" ]]; then fail "missing string resource: ${key}"; else ok "${key} present"; fi
    done
    body="$(string_value notif_disclosure_body)"
    for needle in "notification" ; do
        if [[ -n "${body}" ]] && ! grep -qi "${needle}" <<<"${body}"; then fail "notif_disclosure_body does not mention '${needle}'"; fi
    done
    if [[ -n "${body}" ]] && ! grep -qiE "reply|dismiss" <<<"${body}"; then fail "notif_disclosure_body must state what is done with notifications (reply/dismiss)"; fi

    media="$(string_value onboarding_step_media_desc)"
    if [[ -z "${media}" ]]; then
        fail "missing string resource: onboarding_step_media_desc"
    else
        grep -qi "camera roll" <<<"${media}" && ok "onboarding_step_media_desc mentions PC Camera Roll" || fail "onboarding_step_media_desc must mention PC Camera Roll browsing"
        grep -qi "backup" <<<"${media}" && ok "onboarding_step_media_desc mentions Auto Photo Backup" || fail "onboarding_step_media_desc must mention Auto Photo Backup"
    fi

    # The disclosure must actually be shown: strings referenced from app code.
    CODE_DIRS=()
    [[ -d "${APP_DIR}/src/main/java" ]] && CODE_DIRS+=("${APP_DIR}/src/main/java")
    [[ -d "${APP_DIR}/src/main/kotlin" ]] && CODE_DIRS+=("${APP_DIR}/src/main/kotlin")

    if [[ ${#CODE_DIRS[@]} -gt 0 ]] && grep -rqE "notif_disclosure_(title|body)" "${CODE_DIRS[@]}" 2>/dev/null; then
        ok "notification disclosure strings are referenced from app code"
    else
        fail "notif_disclosure_* strings are not referenced from any app source (disclosure screen not wired)"
    fi
    if [[ ${#CODE_DIRS[@]} -gt 0 ]] && grep -rqE "onboarding_step_media_desc|photo_disclosure|media_disclosure" "${CODE_DIRS[@]}" 2>/dev/null; then
        ok "photo/video disclosure string is referenced from app code"
    else
        fail "photo/video disclosure string is not referenced from any app source"
    fi
fi

echo
if (( FAILURES > 0 )); then
    echo "PLAY PRE-FLIGHT FAILED: ${FAILURES} problem(s)." >&2
    exit 1
fi
echo "PLAY PRE-FLIGHT PASSED."
