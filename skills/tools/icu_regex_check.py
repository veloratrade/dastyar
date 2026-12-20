#!/usr/bin/env python3
"""Compile every Velora regex with real ICU (the engine Android's java.util.regex uses) instead of the desktop JVM.

Why: 2.30.1 crashed on the phone because `\\{([^{}\\n]{1,70})}` (bare `}`) compiles on the JVM but ICU rejects it;
JVM unit tests could not see it. Run this before every release.

Usage:
  icu_regex_check.py src  app/src/main/java          # regex literals in Kotlin source (Regex("…"), Regex(\"\"\"…\"\"\"), "…".toRegex())
  icu_regex_check.py inv  app/build/regex-inventory.txt  # static Regex fields dumped by RegexInventoryTest (reflection)
  icu_regex_check.py all  <repo root>                  # both (inventory only if it exists)
Exit code 1 if any pattern fails to compile under ICU.
Needs libicui18n (Debian/Ubuntu: libicu76 or similar); the versioned symbol suffix is detected automatically.
"""
import ctypes, glob, os, re, sys


def _load_icu():
    libs = sorted(glob.glob('/usr/lib/*/libicui18n.so.*') + glob.glob('/usr/lib/libicui18n.so.*') + glob.glob('/usr/local/lib/libicui18n.so.*'))
    if not libs:
        sys.exit("libicui18n not found (apt-get install libicu-dev)")
    path = libs[-1]
    lib = ctypes.CDLL(path)
    ver = re.search(r'\.so\.(\d+)', path).group(1)
    for suffix in (f'_{ver}', ''):
        try:
            uo = getattr(lib, 'uregex_open' + suffix); uc = getattr(lib, 'uregex_close' + suffix)
            break
        except AttributeError:
            continue
    else:
        sys.exit(f"uregex_open not found in {path}")
    uo.restype = ctypes.c_void_p
    uo.argtypes = [ctypes.c_void_p, ctypes.c_int32, ctypes.c_uint32, ctypes.c_void_p, ctypes.POINTER(ctypes.c_int)]
    uc.argtypes = [ctypes.c_void_p]
    return uo, uc


_UO, _UC = _load_icu()


def icu_err(p, flags=0):
    """0 = compiles under ICU; >0 = ICU UErrorCode."""
    b = p.encode('utf-16-le'); buf = ctypes.create_string_buffer(b)
    err = ctypes.c_int(0); pe = ctypes.create_string_buffer(512)
    h = _UO(buf, len(b) // 2, flags, pe, ctypes.byref(err))
    if h:
        _UC(h)
    return err.value if err.value > 0 else 0


def kotlin_unescape(s):
    out = []; i = 0
    while i < len(s):
        c = s[i]
        if c == '\\' and i + 1 < len(s):
            n = s[i + 1]
            if n == 'u':
                out.append(chr(int(s[i + 2:i + 6], 16))); i += 6; continue
            out.append({'n': '\n', 't': '\t', 'r': '\r', 'b': '\b'}.get(n, n)); i += 2; continue
        out.append(c); i += 1
    return ''.join(out)


# Regex("a" + b) is skipped (only its first piece is visible here); the full pattern is covered by the `inv` mode.
LIT = re.compile(r'Regex\(\s*"""(.*?)"""(?=\s*[,)])|Regex\(\s*"((?:[^"\\\n]|\\.)*)"(?=\s*[,)])|"""(.*?)"""\.toRegex\(\)|"((?:[^"\\\n]|\\.)*)"\.toRegex\(\)', re.S)


def check_src(root):
    n = bad = 0
    for f in sorted(glob.glob(os.path.join(root, '**', '*.kt'), recursive=True)):
        src = open(f, encoding='utf-8').read()
        for m in LIT.finditer(src):
            raw = m.group(1) if m.group(1) is not None else m.group(3)
            if raw is not None:
                if '${' in raw:
                    continue
                pat = raw
            else:
                esc = m.group(2) if m.group(2) is not None else m.group(4)
                if re.search(r'(?<!\\)\$[{a-zA-Z_]', esc):
                    continue
                pat = kotlin_unescape(esc)
            n += 1
            e = icu_err(pat)
            if e:
                bad += 1
                print(f"ICU ERR {e} {f}:{src[:m.start()].count(chr(10)) + 1}: {pat[:150]!r}")
    print(f"source literals: checked {n}, bad {bad}")
    return bad


def check_inv(path):
    n = bad = 0
    for line in open(path, encoding='utf-8'):
        name, _, pat = line.rstrip('\n').partition('\t')
        out = []; i = 0
        while i < len(pat):   # undo the escaping RegexInventoryTest applied (\\ \n \t)
            if pat[i] == '\\' and i + 1 < len(pat):
                c = pat[i + 1]; out.append({'\\': '\\', 'n': '\n', 't': '\t'}.get(c, '\\' + c)); i += 2
            else:
                out.append(pat[i]); i += 1
        p = ''.join(out); n += 1
        e = icu_err(p)
        if e:
            bad += 1; print(f"ICU ERR {e} {name}: {p[:200]!r}")
    print(f"static inventory: checked {n}, bad {bad}")
    return bad


def main():
    if len(sys.argv) < 3:
        sys.exit(__doc__)
    mode, arg = sys.argv[1], sys.argv[2]
    if mode == 'src':
        bad = check_src(arg)
    elif mode == 'inv':
        bad = check_inv(arg)
    elif mode == 'all':
        bad = check_src(os.path.join(arg, 'app/src/main/java'))
        inv = os.path.join(arg, 'app/build/regex-inventory.txt')
        bad += check_inv(inv) if os.path.exists(inv) else 0
    else:
        sys.exit(__doc__)
    # self-test: the 2.30.1 crash pattern must fail, its fix must pass
    assert icu_err('\\{([^{}\\n]{1,70})}') > 0 and icu_err('\\{([^{}\\n]{1,70})\\}') == 0, "ICU self-test failed"
    sys.exit(1 if bad else 0)


if __name__ == '__main__':
    main()
