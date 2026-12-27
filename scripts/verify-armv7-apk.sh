#!/usr/bin/env bash
set -euo pipefail

# Verifies that the build outputs exactly ONE armeabi-v7a APK with all required 32-bit ARM libraries:
# 1) Exactly one *.apk file exists in <apk-directory>
# 2) Its filename identifies armeabi-v7a and is not arm64-v8a, x86_64, or universal
# 3) lib/ contains ONLY armeabi-v7a (no other ABI directories)
# 4) Every .so in lib/armeabi-v7a/ has a valid 32-bit ARM little-endian (ELF32, EM_ARM) header
# 5) All core required libraries exist (libsimple, libsqlite3x, libquickjs, libtermux, libworkspace)

APK_DIR="${1:?Usage: verify-armv7-apk.sh <apk-directory>}"

python3 - "$APK_DIR" <<'PY'
import glob
import os
import struct
import sys
import zipfile

apk_dir = sys.argv[1]
all_apks = sorted(glob.glob(os.path.join(apk_dir, "*.apk")))
if not all_apks:
    print(f"::error::No APK files found in {apk_dir}", file=sys.stderr)
    sys.exit(1)

if len(all_apks) != 1:
    names = [os.path.basename(p) for p in all_apks]
    print(
        f"::error::Expected exactly 1 armeabi-v7a APK in {apk_dir}, found {len(all_apks)}: {names}",
        file=sys.stderr,
    )
    sys.exit(1)

armv7_apk = all_apks[0]
apk_name = os.path.basename(armv7_apk)
lower_name = apk_name.lower()

if "armeabi-v7a" not in lower_name:
    print(
        f"::error::Expected an armeabi-v7a APK, got: {apk_name}",
        file=sys.stderr,
    )
    sys.exit(1)

for forbidden in ("arm64-v8a", "x86_64", "x86", "universal"):
    if forbidden in lower_name:
        print(
            f"::error::Unexpected ABI/universal APK produced: {apk_name} (matched '{forbidden}')",
            file=sys.stderr,
        )
        sys.exit(1)

def read_abi_libs(apk_path):
    """Returns dict[abi] -> dict[filename, zip_info] for lib/<abi>/*.so entries."""
    result = {}
    with zipfile.ZipFile(apk_path, "r") as zf:
        for info in zf.infolist():
            if info.is_dir():
                continue
            parts = info.filename.split("/")
            if len(parts) == 3 and parts[0] == "lib" and parts[2].endswith(".so"):
                result.setdefault(parts[1], {})[parts[2]] = info
    return result

def verify_elf32_arm(apk_path, libs_map):
    bad = []
    with zipfile.ZipFile(apk_path, "r") as zf:
        for name, info in sorted(libs_map.items()):
            header = zf.read(info)[:20]
            if len(header) < 20 or header[:4] != b"\x7fELF":
                bad.append(f"{name}: not a valid ELF file")
                continue
            ei_class = header[4]  # 1 = ELF32, 2 = ELF64
            ei_data = header[5]   # 1 = little-endian
            if ei_class != 1 or ei_data != 1:
                bad.append(f"{name}: expected ELF32 little-endian, got class={ei_class} data={ei_data}")
                continue
            e_machine = struct.unpack_from("<H", header, 18)[0]
            if e_machine != 40:  # EM_ARM
                bad.append(f"{name}: expected EM_ARM (40), got e_machine={e_machine}")
    return bad

all_abis = read_abi_libs(armv7_apk)
unexpected_abis = sorted(set(all_abis.keys()) - {"armeabi-v7a"})
if unexpected_abis:
    print(
        f"::error::{apk_name} contains unexpected native ABI folder(s): {', '.join(unexpected_abis)}",
        file=sys.stderr,
    )
    sys.exit(1)

armv7_libs = all_abis.get("armeabi-v7a", {})
size_mb = os.path.getsize(armv7_apk) / (1024 * 1024)
print(f"=== Inspecting single APK: {apk_name} ({size_mb:.2f} MB) ===")
if not armv7_libs:
    print(f"::error::{apk_name} has no lib/armeabi-v7a/ native libraries!", file=sys.stderr)
    sys.exit(1)

for name, info in sorted(armv7_libs.items()):
    print(f"  lib/armeabi-v7a/{name}  ({info.file_size} bytes)")

bad_elf = verify_elf32_arm(armv7_apk, armv7_libs)
if bad_elf:
    for msg in bad_elf:
        print(f"::error::Invalid 32-bit ARM library in lib/armeabi-v7a/: {msg}", file=sys.stderr)
    sys.exit(1)

required_core = {
    "libsimple.so",
    "libsqlite3x.so",
    "libquickjs.so",
    "libtermux.so",
    "libworkspace.so",
}
missing_core = sorted(required_core - set(armv7_libs.keys()))
if missing_core:
    print(f"::error::Missing required core armeabi-v7a libraries: {', '.join(missing_core)}", file=sys.stderr)
    sys.exit(1)

print(
    f"OK: Verified single armeabi-v7a APK ({apk_name}) with {len(armv7_libs)} valid ELF32 ARM "
    f"libraries (all {len(required_core)} core libraries present, no other ABIs)."
)
PY
