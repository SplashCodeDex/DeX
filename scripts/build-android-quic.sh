#!/usr/bin/env bash
# Builds the unified Rust `dex_quic` HTTP/3 client library for Android (`arm64-v8a` + `x86_64`),
# places the stripped `.so` files in `DeX/app/src/main/jniLibs/`, and verifies:
#   1. Every ELF PT_LOAD segment is 16 KB (`0x4000`) aligned for Android 15+/Google Play compliance.
#   2. All required `NativeQuicBridge` client & pin JNI entry points are exported (and server symbols omitted).
set -euo pipefail

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
CRATE_DIR="${REPO_ROOT}/native/dex-quic"
OUT_DIR="${REPO_ROOT}/DeX/app/src/main/jniLibs"
MIN_SDK="${DEX_ANDROID_MIN_SDK:-33}"

# Locate an NDK r28+ installation (r28 aligns ELF LOAD segments to 16 KB by default).
if [[ -z "${ANDROID_NDK_HOME:-}" ]]; then
    SDK_ROOT="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
    if [[ -n "${SDK_ROOT}" && -d "${SDK_ROOT}/ndk" ]]; then
        LATEST_NDK="$(ls -1d "${SDK_ROOT}"/ndk/* 2>/dev/null | sort -V | tail -n 1 || true)"
        if [[ -n "${LATEST_NDK}" ]]; then
            export ANDROID_NDK_HOME="${LATEST_NDK}"
        fi
    fi
fi

if [[ -z "${ANDROID_NDK_HOME:-}" || ! -d "${ANDROID_NDK_HOME}" ]]; then
    echo "ERROR: ANDROID_NDK_HOME is not set and no NDK was found under ANDROID_HOME/ndk." >&2
    echo "Install Android NDK r28+ (e.g. ndk;28.2.13676358) and re-run." >&2
    exit 1
fi

echo "==> Using ANDROID_NDK_HOME=${ANDROID_NDK_HOME}"
echo "==> Building lean client-only libdex_quic.so (arm64-v8a, x86_64, API ${MIN_SDK})"

mkdir -p "${OUT_DIR}"
(
    cd "${CRATE_DIR}"
    cargo ndk \
        -t arm64-v8a \
        -t x86_64 \
        --platform "${MIN_SDK}" \
        -o "${OUT_DIR}" \
        build --release --no-default-features
)

# Verify 16 KB ELF page-size alignment and JNI exports on every built ABI.
for abi in arm64-v8a x86_64; do
    SO="${OUT_DIR}/${abi}/libdex_quic.so"
    if [[ ! -f "${SO}" ]]; then
        echo "ERROR: Expected ${SO} was not produced." >&2
        exit 1
    fi
    ls -lh "${SO}"

    if command -v readelf >/dev/null 2>&1; then
        LOAD_COUNT=0
        BAD_ALIGN=""
        while IFS= read -r align; do
            LOAD_COUNT=$((LOAD_COUNT + 1))
            if (( align < 16384 )); then
                BAD_ALIGN+="${align} "
            fi
        done < <(readelf -lW "${SO}" | awk '$1 == "LOAD" { print $NF }')
        if (( LOAD_COUNT == 0 )); then
            echo "ERROR: ${SO} contains no PT_LOAD segments." >&2
            exit 1
        fi
        if [[ -n "${BAD_ALIGN}" ]]; then
            echo "ERROR: ${SO} has LOAD segments below 16 KB (0x4000) alignment: ${BAD_ALIGN}" >&2
            exit 1
        fi
        echo "  [OK] ${abi}: all ${LOAD_COUNT} PT_LOAD segments >= 16 KB aligned"
    fi

    if command -v nm >/dev/null 2>&1; then
        for sym in \
            Java_com_dexstudios_dex_core_network_quic_NativeQuicBridge_nativePing \
            Java_com_dexstudios_dex_core_network_quic_NativeQuicBridge_nativeSetHostPin \
            Java_com_dexstudios_dex_core_network_quic_NativeQuicBridge_nativeGetHostPin \
            Java_com_dexstudios_dex_core_network_quic_NativeQuicBridge_nativeOpenUpload \
            Java_com_dexstudios_dex_core_network_quic_NativeQuicBridge_nativeOpenDownload; do
            if ! nm -D "${SO}" | grep -q " T ${sym}$"; then
                echo "ERROR: Missing required JNI symbol ${sym} in ${SO}" >&2
                exit 1
            fi
        done
        if nm -D "${SO}" | grep -q "nativeStartServer"; then
            echo "ERROR: Server symbol nativeStartServer unexpectedly linked into Android ${SO}" >&2
            exit 1
        fi
        echo "  [OK] ${abi}: client + pin JNI symbols verified (server code excluded)"
    fi
done

echo "==> Android libdex_quic.so build & 16 KB verification succeeded."
