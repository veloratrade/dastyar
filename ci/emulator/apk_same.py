#!/usr/bin/env python3
"""
2.32.18: proves that the emulator-only APK is the delivered APK plus lib/x86_64 and nothing else.

    python3 ci/emulator/apk_same.py Velora-<ver>.apk Velora-<ver>-emu-x86_64.apk

Every zip entry of the delivered APK (dex, resources, assets, arm64/armv7 libraries, manifest) must exist in the emulator APK
with the same CRC-32 and size; the only extra entries allowed are lib/x86_64/*. Signature files (META-INF/*) differ by
construction and are skipped (the signer itself is compared with apksigner in the workflow). Exit 1 on any other difference.

Why the second APK exists: the APK ships arm64/armv7 native libraries only; on an x86_64 emulator they run under the ARM→x86
translator, which crashes Vosk (SIGILL in «vosk-load») and sherpa-onnx (SIGSEGV after «ro.hardware.chipname») — runs
50834188818, 50848120630, 50860978009, 50871764923. With lib/x86_64 the same Kotlin code runs the same models natively.
"""
import sys, zipfile


def entries(p):
    with zipfile.ZipFile(p) as z:
        return {i.filename: (i.CRC, i.file_size) for i in z.infolist() if not i.filename.endswith("/")}


def main(rel, emu):
    a, b = entries(rel), entries(emu)
    skip = lambda n: n.startswith("META-INF/")
    bad = []
    for n, v in a.items():
        if skip(n):
            continue
        if n not in b:
            bad.append(f"missing in emulator APK: {n}")
        elif b[n] != v:
            bad.append(f"differs: {n} {v} vs {b[n]}")
    extra = sorted(n for n in b if n not in a and not skip(n))
    for n in extra:
        if not n.startswith("lib/x86_64/"):
            bad.append(f"unexpected extra entry: {n}")
    x86 = [n for n in extra if n.startswith("lib/x86_64/")]
    print(f"delivered APK entries compared: {sum(1 for n in a if not skip(n))}; extra in emulator APK: {', '.join(x86) or 'none'}")
    for need in ("lib/x86_64/libvosk.so", "lib/x86_64/libsherpa-onnx-jni.so"):
        if need not in b:
            bad.append(f"emulator APK lacks {need}")
    if bad:
        print("\n".join(bad))
        return 1
    print("OK: emulator APK = delivered APK + lib/x86_64 only")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1], sys.argv[2]))
