#!/usr/bin/env bash
set -euo pipefail

# Verifies that built APKs include a complete lib/armeabi-v7a/ folder:
# 1) armeabi-v7a APK exists and contains lib/armeabi-v7a/*.so
# 2) All core required libraries exist (libsimple, libsqlite3x, libquickjs, libtermux, libworkspace)
# 3) Every native .so present in arm64-v8a or x86_64 (split or universal APK) also exists in armeabi-v7a
# 4) Every .so in lib/armeabi-v7a/ has a valid 32-bit ARM (ELF32, EM_ARM) header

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

armv7_apks = [p for p in all_apks if "armeabi-v7a" in os.path.basename(p)]
arm64_apks = [p for p in all_apks if "arm64-v8a" in os.path.basename(p)]
x86_64_apks = [p for p in all_apks if "x86_64" in os.path.basename(p)]
universal_apks = [p for p in all_apks if "universal" in os.path.basename(p)]

if not armv7_apks:
    print(f"::error::Missing armeabi-v7a APK in {apk_dir}. Found: {[os.path.basename(p) for p in all_apks]}", file=sys.stderr)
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

armv7_apk = armv7_apks[0]
armv7_all = read_abi_libs(armv7_apk)
armv7_libs = armv7_all.get("armeabi-v7a", {})

print(f"=== Inspecting {os.path.basename(armv7_apk)} ===")
if not armv7_libs:
    print(f"::error::{os.path.basename(armv7_apk)} has no lib/armeabi-v7a/ native libraries!", file=sys.stderr)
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

# Compare against every native library shipped for arm64-v8a / x86_64 in sibling APKs or universal APK.
reference_libs = {}  # lib_name -> set of ABIs that ship it
for sibling in arm64_apks + x86_64_apks + universal_apks:
    sib_map = read_abi_libs(sibling)
    for abi in ("arm64-v8a", "x86_64"):
        for lib_name in sib_map.get(abi, {}):
            reference_libs.setdefault(lib_name, set()).add(f"{abi} ({os.path.basename(sibling)})")

# Intentionally 64-bit-only PRoot binaries (local Linux workspaces are hidden on 32-bit via DeviceAbi).
ALLOWED_64BIT_ONLY = {
    "libproot_exec.so",
    "libproot_loader.so",
}

missing_parity = []
skipped_64bit_only = []
for lib_name, sources in sorted(reference_libs.items()):
    if lib_name not in armv7_libs:
        if lib_name in ALLOWED_64BIT_ONLY:
            skipped_64bit_only.append(lib_name)
        else:
            missing_parity.append(f"{lib_name} [present in: {', '.join(sorted(sources))}]")

if skipped_64bit_only:
    print(f"Note: Allowing documented 64-bit-only PRoot binaries absent on armeabi-v7a: {', '.join(skipped_64bit_only)}")

if missing_parity:
    print("::error::ABI parity failed! Native libraries missing from lib/armeabi-v7a/:", file=sys.stderr)
    for item in missing_parity:
        print(f"  - {item}", file=sys.stderr)
    sys.exit(1)

expected_parity = {name for name in reference_libs if name not in ALLOWED_64BIT_ONLY}

# Also verify universal APK itself includes lib/armeabi-v7a/ with full parity.
for uni_apk in universal_apks:
    uni_map = read_abi_libs(uni_apk)
    uni_armv7 = uni_map.get("armeabi-v7a", {})
    if not uni_armv7:
        print(f"::error::{os.path.basename(uni_apk)} has no lib/armeabi-v7a/ folder!", file=sys.stderr)
        sys.exit(1)
    uni_missing = sorted(set(armv7_libs.keys()) - set(uni_armv7.keys()))
    if uni_missing:
        print(f"::error::{os.path.basename(uni_apk)} is missing from lib/armeabi-v7a/: {', '.join(uni_missing)}", file=sys.stderr)
        sys.exit(1)
    uni_ref_missing = sorted(expected_parity - set(uni_armv7.keys()))
    if uni_ref_missing:
        print(f"::error::{os.path.basename(uni_apk)} has ABI parity gaps in lib/armeabi-v7a/: {', '.join(uni_ref_missing)}", file=sys.stderr)
        sys.exit(1)

print(
    f"OK: Verified {len(armv7_libs)} ELF32 ARM libraries in lib/armeabi-v7a/ "
    f"(full parity with {len(expected_parity)} non-PRoot native libs across arm64-v8a/x86_64/universal)."
)
PY
