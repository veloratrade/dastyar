#!/usr/bin/env python3
"""
Velora emulator smoke + audio test (CI job "Emulator smoke", .github/workflows/build.yml).

Drives the *signed release APK* on an x86_64 google_apis emulator with adb + uiautomator only (no test APK, so the
signature of the app under test is never touched). Phases (each check is PASS / FAIL / SKIP / INFO in results.json):

  clean    clean install, onboarding, main screen, no FATAL/ANR
  nokey    every main-screen button + chat send WITHOUT an API key (must not crash, must say why)
  ui       API key, chat (type + send), bubble buttons, ≡ drawer items, «گفت‌وگوی جدید», «گفت‌وگوهای قبلی»
           (rename, delete, search «می زنم» vs «می‌زنم», search open/close with back and ×, find bar), personalization
           controls, every settings row, settings + drawer scrolled to the end (version footer below the cards)
  audio    synthetic Persian clips (ci/emulator/clips, piper TTS; never a real person's voice) into the emulator mic via the
           emulator gRPC audio forwarder (emu_audio.py): wake word, end-of-speech timing, §83/§90 continuous speech vs music/مداحی (lock off and on
           with a synthetic enrolled voice), synthetic stranger, own-TTS echo (§91) with a speaker→mic loopback, never
           silent (§92), latencies. STT assertions need GEMINI_API_KEY (skipped, not failed, without it).
  upgrade  previous public release (same key) → data (chat, city, accent, key) → `adb install -r` new APK → data kept

Logs: the app mirrors its «عیب‌یابی صدا» lines to logcat tag VeloraDiag only when `setprop log.tag.VeloraDiag DEBUG`
(DiagLogcat, 2.32.18); this script sets it. Output: <out>/results.json, summary.md, shots/*.png, logcat.txt, audio/*.wav.
"""
import argparse, base64, json, os, re, subprocess, sys, threading, time, wave, random, struct, traceback
import xml.etree.ElementTree as ET

PKG = "ir.dastyar.agent"
MAIN = f"{PKG}/.MainActivity"
A11Y = f"{PKG}/{PKG}.AgentService"
IME = "com.android.adbkeyboard/.AdbIME"

ap = argparse.ArgumentParser()
ap.add_argument("--api", required=True)
ap.add_argument("--apk", required=True)
ap.add_argument("--old-apk", default="")
ap.add_argument("--adbkeyboard", default="")
ap.add_argument("--native-apk", default="", help="same APK + lib/x86_64 (build.yml «Emulator-only APK»), for the native-library checks only")
ap.add_argument("--out", required=True)
ap.add_argument("--clips", required=True)
# 2.32.22 (owner task 1): the wake clip rebuilt from the name render + the command render the cloud reads 30/30, with its cloud-STT
# pre-check verdict (ci/emulator/wake_clip.py, build.yml job «wake_fixture»): directory holding wake_cmd_owner.flac + wake_fixture.json
ap.add_argument("--wake-fixture", default="")
ap.add_argument("--phases", default="clean,nokey,ui,audio,upgrade")
ap.add_argument("--expect-version", default="")
args = ap.parse_args()

OUT = args.out
os.makedirs(f"{OUT}/shots", exist_ok=True)
os.makedirs(f"{OUT}/audio", exist_ok=True)
KEY = os.environ.get("GEMINI_API_KEY", "").strip()
# 2.32.22: the assistant's name comes from the app's config (WakeMatcher.DEFAULT_PHRASE), never a literal in CI (owner rule)
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import wake_clip  # noqa: E402
import turn_wait  # noqa: E402
STT_FORMULA = turn_wait.app_formula()  # SttPolicy.deadlineMs read from the app source (raises if its form changed)
WAKE_NAME = wake_clip.name_from_config(open(wake_clip.WAKE_KT, encoding="utf-8").read())
FAKE_KEY = "AIzaSyCI-no-key-fake-0000000000000000"
RESULTS = []
PHASE = ["setup"]
# 2.32.23 §109: the check name and its bound. Synthetic evidence (CAM++ on the clip, /workspace/work/ev/clipsim.py): the 3rd window without the
# owner ends 2.1 s after the owner's last word; + scoring time on the emulator (a 3 s window took 166–226 ms in run 51096775473) + margin.
OWNER_BG_CHECK = "§109 lock ON: owner command with another voice talking on — capture ends on the OWNER's end, STT gets the owner text"
OWNER_BG_MAX_MS = 4500
try:
    OWNER_END = {k: v["owner_end_s"] for k, v in json.load(open(os.path.join(args.clips, "manifest.json"), encoding="utf-8")).items()
                 if isinstance(v, dict) and "owner_end_s" in v}
except Exception:
    OWNER_END = {}
T0 = time.time()


def log(*a):
    print(f"[{time.time() - T0:7.1f}s] [{PHASE[0]}]", *a, flush=True)


def scrub(s):
    return s.replace(KEY, "***") if KEY else s

# ───────────────────────────── adb


def adb(*a, timeout=90, quiet=False, inp=None):
    if not quiet:
        log("adb", scrub(" ".join(a))[:200])
    try:
        r = subprocess.run(["adb", *a], capture_output=True, text=True, timeout=timeout, input=inp)
        return (r.stdout or "") + (r.stderr or "")
    except subprocess.TimeoutExpired:
        log("adb timeout:", scrub(" ".join(a))[:120])
        return ""


def sh(cmd, timeout=60, quiet=False):
    return adb("shell", cmd, timeout=timeout, quiet=quiet)


def dev_ms():
    """device epoch ms and host epoch ms at the same moment (midpoint of the adb round trip)"""
    h0 = time.time()
    o = sh("date +%s%3N", quiet=True).strip()
    h1 = time.time()
    try:
        return int(o.splitlines()[-1]), (h0 + h1) / 2 * 1000
    except Exception:
        return None, (h0 + h1) / 2 * 1000

# ───────────────────────────── logcat (epoch timestamps)


LOGCAT = f"{OUT}/logcat.txt"
_lc = {"p": None}


def logcat_start():
    adb("logcat", "-c")
    f = open(LOGCAT, "a", encoding="utf-8", errors="replace")
    _lc["p"] = subprocess.Popen(["adb", "logcat", "-v", "threadtime", "-v", "epoch"], stdout=f, stderr=subprocess.STDOUT)


def logcat_pos():
    try:
        return os.path.getsize(LOGCAT)
    except OSError:
        return 0


def logcat_since(pos):
    time.sleep(0.4)
    with open(LOGCAT, encoding="utf-8", errors="replace") as f:
        f.seek(pos)
        return f.read()


DIAG_RE = re.compile(r"^\s*(\d+\.\d+)\s+\d+\s+\d+\s+[VDIWEF]\s+VeloraDiag\s*:\s?(.*)$")


def diag(text):
    """[(device_epoch_s, line)] of VeloraDiag lines"""
    out = []
    for l in text.splitlines():
        m = DIAG_RE.match(l)
        if m:
            out.append((float(m.group(1)), m.group(2)))
    return out


def crashes(text):
    bad = []
    lines = text.splitlines()
    for i, l in enumerate(lines):
        if "FATAL EXCEPTION" in l and any(f"Process: {PKG}" in x for x in lines[i:i + 3]):
            bad.append("\n".join(lines[i:i + 25]))
        if f"ANR in {PKG}" in l:
            bad.append("\n".join(lines[i:i + 12]))
        if "VeloraDiag" in l and "[crash]" in l:
            bad.append(l)
        # native crash of the app process (run 50834188818 API 30: SIGILL in «vosk-load» under libndk_translation, the ARM→x86 translator)
        if "Fatal signal" in l and "r.dastyar.agent" in l:
            bad.append("\n".join([l] + [x for x in lines[i + 1:i + 40] if "DEBUG" in x and ("backtrace" in x or "#0" in x or ">>>" in x)][:8]))
    return bad

EMU = {"abi": "", "bridge": "", "native": False}


def translator_crash(c):
    """True for a native crash of the app inside ARM code run by the ARM→x86 translator of an x86_64 image (the APK ships only
    arm64/armv7 native libraries: Vosk, sherpa-onnx). Evidence: run 50848120630 + 50860978009 API 30/34 — SIGILL in «vosk-load»
    (wake word) and SIGSEGV «null pointer dereference» right after «ro.hardware.chipname» on System.loadLibrary("sherpa-onnx-jni")
    (voice enrolment), both with the top frame in translated code (<anonymous:…>). A real arm64 phone runs these natively.
    A Kotlin crash (FATAL EXCEPTION) or an ANR is never classified here."""
    if EMU["native"] or not (EMU["abi"].startswith("x86") and EMU["bridge"] not in ("", "0")):
        return False  # 2.32.18: with the x86_64 emulator APK installed nothing runs translated — every native crash is a FAIL
    return "Fatal signal" in c and ("vosk-load" in c or "<anonymous:" in c or "ndk_translation" in c)

# ───────────────────────────── results


class Skip(Exception):
    pass


class Info(Exception):
    pass


class TextMismatch(AssertionError):
    """a transcript did not match the clip's words (text-sensitive check)"""
    pass


class SilenceEndMismatch(AssertionError):
    """2.32.21: a capture ended by «silence» where the check expected it to go on / close as background (end-of-speech-sensitive check)"""
    pass


class WakeTextMismatch(TextMismatch):
    """2.32.21 owner decision B: the wake turn's transcript lacks the command — text fidelity of the wake turn is judged only on API 30"""
    pass


# 2.32.21 (owner): on API ≥ 33 the guest audio HAL pads the mic with silence when the emulator is late («pcm_readi was late delivering
# frames, inserting 16000 us of silence», android.hardware.audio@7.1-impl.ranchu) — the injected clip is CHANGED before the app sees it
# (API 30, Intel HDA: 0 such lines in every run). A text-sensitive check is judged only on API 30 when its own capture had at least
# DAMAGE_MIN_INSERTS inserts (≥ 160 ms of inserted silence); the count and the first HAL line are the evidence in the SKIP detail.
DAMAGE_MIN_INSERTS = 10


def level_end(reason):
    """2.32.24: the capture ends the app decides from the input's level: energy end-of-speech («silence») and §109 «owner finished» (its
    «gone» windows need the level ≥ 3 dB under the owner's). Inserted HAL silence lowers that level (run 51189718999 API 34 speech_flat_lock1:
    500 inserts in 18 s, the owner-only tail windows fell −12 → −17 dBFS and §109 ended it 0.5 s early; the same check PASSed on API 30)."""
    return reason == "silence" or reason.startswith("owner finished")
LATE_RE = "pcm_readi was late delivering frames"
# 2.32.21 (owner): API 35 only — kernel 6.6 ALSA wait_for_avail times out after max(100 ms, 1.1 × buffer) (commit 3ed2b549b39f) and the
# HAL read fails with EIO; an audio check that FAILS while the HAL logged EIO in that step is SKIPped with that evidence (no app verdict).
KERNEL_EIO_WHY = ("kernel 6.6 ALSA timeout max(100 ms, 1.1×buffer), commit 3ed2b549b39f «ALSA: pcm: fix wait_time calculations»; "
                  "API 34 kernel 6.1 waits 10 s")


def check(name, fn, required=True, known_crash=None):
    """known_crash(text) → True for a crash that the step itself classified (e.g. SKIP for an emulator-only limitation);
    every other crash/ANR in the step still turns it into FAIL"""
    pos = logcat_pos()
    t = time.time()
    status, detail = "PASS", ""
    needs_api30 = False  # SKIP judged only on API 30: the release job (api30_gate.py) requires this same check PASS on API 30
    try:
        detail = fn() or ""
    except Skip as e:
        status, detail = "SKIP", str(e)
    except Info as e:
        status, detail = "INFO", str(e)
    except AssertionError as e:
        status, detail = ("FAIL" if required else "WARN"), str(e) or "assertion failed"
        n_ins = LAST_TURN.get("hal_late_inserts", 0)
        if isinstance(e, SilenceEndMismatch) and args.api != "30" and n_ins >= DAMAGE_MIN_INSERTS and level_end(LAST_TURN.get("capture_end", "")):
            # 2.32.21 (judgement, owner to confirm): the HAL inserted ≥ 160 ms of silence INSIDE this capture and the capture then ended by
            # «silence» — the inserted silence is the end-of-speech the app saw (run 51021020729 API 34 lock ON: 36–78 inserts, «silence»).
            # Owner decision A (2.32.21): approved, provided the same check is green on API 30 (enforced by api30_gate.py in the release job).
            status, needs_api30 = "SKIP", True
            detail = (f"end-of-speech judged only on API 30: the HAL inserted silence {n_ins}× (16 ms each, «{LATE_RE}») inside this capture "
                      f"and it ended by «{LAST_TURN.get('capture_end', '')}» (a level-decided end) — {LAST_TURN.get('late_first', '')[:160]} — app result was: {detail}")
        elif isinstance(e, WakeTextMismatch) and args.api != "30":
            # Owner decision B (2.32.21): the A/B (stt_ab.py) did not implicate the name prompt; the CLEAN synthetic clip is misheard by the
            # cloud STT with and without it (evidence in the message) ⇒ wake text fidelity is judged only on API 30 (api30_gate.py).
            status, needs_api30 = "SKIP", True
            detail = f"wake text judged only on API 30 (owner decision B; wake HIT still required here): {detail}"
        elif isinstance(e, TextMismatch) and args.api != "30" and n_ins >= DAMAGE_MIN_INSERTS:
            status, needs_api30 = "SKIP", True
            detail = (f"text judged only on API 30: the emulator changed this capture's input — HAL inserted silence {n_ins}× (16 ms each, "
                      f"«{LATE_RE}»; API 30: 0) — {LAST_TURN.get('late_first', '')[:160]} — app result was: {detail}")
    except Exception as e:
        status, detail = ("FAIL" if required else "WARN"), f"{type(e).__name__}: {e}\n{traceback.format_exc()[-600:]}"
    raw_step = logcat_since(pos)
    if status == "FAIL" and PHASE[0] == "audio" and int(args.api) >= 35:
        hal = hal_io_errors(raw_step)
        if hal["read"] + hal["write"] > 0 and not crashes(raw_step):
            status = "SKIP"
            detail = (f"API 35 audio not judged: the guest audio HAL failed {hal['read']}× pcm_readi / {hal['write']}× pcm_writei with EIO in "
                      f"this step ({KERNEL_EIO_WHY}): {hal['first']} — app result was: {detail}")
    c = crashes(raw_step)
    if c and known_crash and status == "SKIP":
        c = [x for x in c if not known_crash(x)]
    if c:
        status = "FAIL"
        detail = (detail + "\nCRASH/ANR in this step:\n" + "\n---\n".join(c))[:4000]
    if status in ("FAIL", "WARN"):
        shot(f"FAIL_{len(RESULTS):03d}")
    RESULTS.append({"api": args.api, "phase": PHASE[0], "check": name, "status": status, "detail": scrub(str(detail))[:4000], "sec": round(time.time() - t, 1),
                    "needs_api30_pass": needs_api30 and status == "SKIP"})
    log(f"{status:4s} {name} — {scrub(str(detail))[:300]}")
    save_results()
    return status


def save_results():
    with open(f"{OUT}/results.json", "w", encoding="utf-8") as f:
        json.dump(RESULTS, f, ensure_ascii=False, indent=1)

# ───────────────────────────── UI


_shot_n = [0]


def shot(name):
    _shot_n[0] += 1
    p = f"{OUT}/shots/{_shot_n[0]:03d}_{PHASE[0]}_{re.sub(r'[^A-Za-z0-9_.-]', '_', name)}.png"
    try:
        with open(p, "wb") as f:
            subprocess.run(["adb", "exec-out", "screencap", "-p"], stdout=f, timeout=30)
    except Exception:
        pass
    return p


BOUNDS = re.compile(r"\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]")


def dump(tries=4):
    for i in range(tries):
        o = sh("uiautomator dump /sdcard/ui.xml", timeout=40, quiet=True)
        x = adb("exec-out", "cat", "/sdcard/ui.xml", quiet=True, timeout=30)
        if "<hierarchy" in x:
            try:
                root = ET.fromstring(x[x.index("<?xml") if "<?xml" in x else x.index("<hierarchy"):])
            except ET.ParseError:
                time.sleep(0.6)
                continue
            nodes = []
            for n in root.iter("node"):
                b = BOUNDS.match(n.get("bounds", ""))
                if not b:
                    continue
                x1, y1, x2, y2 = map(int, b.groups())
                nodes.append({"text": n.get("text", ""), "desc": n.get("content-desc", ""), "rid": n.get("resource-id", ""),
                              "cls": n.get("class", ""), "pkg": n.get("package", ""), "click": n.get("clickable") == "true",
                              "long": n.get("long-clickable") == "true", "b": (x1, y1, x2, y2)})
            if _system_anr(nodes):
                continue
            return nodes
        time.sleep(0.8)
    log("uiautomator dump failed:", o[:200])
    return []


def _system_anr(nodes):
    """«Pixel Launcher isn't responding» (run 50834188818, API 35) covers the screen on a loaded runner: press «Wait».
    Never for Velora itself — that is a real ANR and `crashes()` fails the step from logcat."""
    t = [label(n) for n in nodes if "isn't responding" in label(n) or "پاسخ نمی‌دهد" in label(n)]
    if not t or any(x in " ".join(t) for x in ("ولورا", "Velora", "دستیار", PKG)):
        return False
    w = next((n for n in nodes if label(n) in ("Wait", "صبر کنید", "منتظر بمانید")), None)
    if not w:
        return False
    log("system dialog:", t[0][:80], "→ Wait")
    tap(w, 1.0)
    return True


def label(n):
    return n["desc"] or n["text"]


def find(nodes, s, how="eq", pkg=PKG):
    for n in nodes:
        if pkg and n["pkg"] != pkg:
            continue
        for v in (n["desc"], n["text"]):
            if not v:
                continue
            if (how == "eq" and v == s) or (how == "pre" and v.startswith(s)) or (how == "in" and s in v):
                return n
    return None


def center(n):
    x1, y1, x2, y2 = n["b"]
    return (x1 + x2) // 2, (y1 + y2) // 2


def tap(n, wait=1.0):
    x, y = center(n)
    sh(f"input tap {x} {y}", quiet=True)
    log("tap", label(n)[:60], (x, y))
    time.sleep(wait)


def long_press(n, wait=1.2):
    x, y = center(n)
    sh(f"input swipe {x} {y} {x} {y} 900", quiet=True)
    time.sleep(wait)


def tap_text(s, how="eq", wait=1.0, nodes=None, pkg=PKG):
    nodes = nodes if nodes is not None else dump()
    n = find(nodes, s, how, pkg)
    assert n is not None, f"«{s}» not on screen (seen: {visible_labels(nodes)[:25]})"
    tap(n, wait)
    return n


def mem(where):
    """host + guest memory into the log (emulator deaths without any guest log line, run 50834188818 API 34)"""
    try:
        host = subprocess.run(["free", "-m"], capture_output=True, text=True, timeout=10).stdout.splitlines()
        hl = " ".join(host[1].split()[1:4]) if len(host) > 1 else "?"
        g = sh("cat /proc/meminfo | head -3", timeout=15, quiet=True) or ""
        gl = " ".join(x.split(":")[1].strip() for x in g.splitlines()[:3] if ":" in x)
        a = sh(f"dumpsys meminfo {PKG} | grep -m1 'TOTAL'", timeout=20, quiet=True) or ""
        log(f"memory [{where}]: host total/used/free MB {hl} | guest MemTotal/Free/Available {gl} | app {' '.join(a.split()[:4])}")
    except Exception as e:
        log(f"memory [{where}]: {e}")


def visible_labels(nodes):
    return [label(n) for n in nodes if label(n)]


def wait_for(pred, timeout=15, step=0.8):
    end = time.time() + timeout
    nodes = []
    while time.time() < end:
        nodes = dump()
        r = pred(nodes)
        if r:
            return r
        time.sleep(step)
    return None


def back(wait=0.9):
    sh("input keyevent 4", quiet=True)
    time.sleep(wait)


def ime_shown():
    """soft keyboard window visible? (the first back key only hides it — standard Android, same on a phone)"""
    o = sh("dumpsys input_method | grep -E 'mInputShown|mIsInputViewShown|isInputViewShown'", quiet=True)
    return "mInputShown=true" in o or "InputViewShown=true" in o


def top_activity():
    o = sh("dumpsys activity activities | grep -E 'topResumedActivity|mResumedActivity|ResumedActivity:'", quiet=True)
    m = re.search(r"\{[^}]*\s([\w.]+/[\w.$]+)", o)
    return m.group(1) if m else ""


def dialog_open(nodes):
    return any(n["rid"] in ("android:id/button1", "android:id/button2", "android:id/button3", "android:id/alertTitle", "android:id/message")
               for n in nodes)


def is_home(nodes):
    return find(nodes, "تنظیمات") is not None and find(nodes, "گفت‌وگوها") is not None and find(nodes, "منو") is None


def drawer_open(nodes):
    return find(nodes, "بستن منو") is not None


def is_chat(nodes):
    return find(nodes, "منو") is not None and find(nodes, "برگشت به خانه") is not None and not drawer_open(nodes)


def launch():
    sh(f"am start -W -n {MAIN}", timeout=60)
    time.sleep(2.5)


def go_home(max_back=5):
    for _ in range(max_back):
        nodes = dump()
        if is_home(nodes) and not drawer_open(nodes):
            return True
        if is_chat(nodes) and not dialog_open(nodes):
            tap(find(nodes, "برگشت به خانه"), 1.2)
            continue
        back()
    launch()
    nodes = dump()
    if is_chat(nodes):
        tap(find(nodes, "برگشت به خانه"), 1.2)
        nodes = dump()
    return is_home(nodes)


def go_chat():
    assert go_home(), "main screen not reachable"
    tap_text("گفت‌وگوها", wait=1.5)
    assert wait_for(is_chat, 8), "chat page did not open"


def type_text(s, secret=False):
    if IME not in sh("settings get secure default_input_method", quiet=True):
        sh(f"ime enable {IME}", quiet=True); sh(f"ime set {IME}", quiet=True)
    b = base64.b64encode(s.encode("utf-8")).decode()
    adb("shell", f"am broadcast -a ADB_INPUT_B64 --es msg {b}", quiet=secret)
    time.sleep(0.8)


def clear_text():
    adb("shell", "am broadcast -a ADB_CLEAR_TEXT", quiet=True)
    time.sleep(0.5)


def edit_fields(nodes):
    return [n for n in nodes if n["cls"].endswith("EditText") and n["pkg"] == PKG]


def onboarding():
    """walks OnboardingActivity with the neutral answers (later / not now) until the main screen"""
    for _ in range(14):
        nodes = dump()
        if is_home(nodes) or is_chat(nodes):
            return True
        for s in ("شروع سریع", "بزن بریم", "ادامه", "فعلاً نه", "بعداً"):
            n = find(nodes, s)
            if n:
                tap(n, 1.4)
                break
        else:
            if find(nodes, "Allow", "in", pkg="") or find(nodes, "اجازه", "in", pkg=""):
                tap(find(nodes, "Allow", "in", pkg="") or find(nodes, "اجازه", "in", pkg=""))
            else:
                time.sleep(1.5)
    return is_home(dump())


def grant_all():
    for p in ["RECORD_AUDIO", "POST_NOTIFICATIONS", "READ_CONTACTS", "CALL_PHONE", "READ_PHONE_STATE", "READ_MEDIA_AUDIO",
              "READ_MEDIA_IMAGES", "READ_MEDIA_VIDEO", "READ_EXTERNAL_STORAGE", "SEND_SMS"]:
        sh(f"pm grant {PKG} android.permission.{p}", quiet=True)
    sh(f"appops set {PKG} SYSTEM_ALERT_WINDOW allow", quiet=True)


def enable_a11y():
    sh(f"settings put secure enabled_accessibility_services {A11Y}")
    sh("settings put secure accessibility_enabled 1")
    time.sleep(3)


def install(apk, flags=("-r", "-g")):
    extra = ["--bypass-low-target-sdk-block"] if int(args.api) >= 34 and "adbkeyboard" in apk.lower() else []
    o = adb("install", *flags, *extra, apk, timeout=240)
    return o


def version_name():
    o = sh(f"dumpsys package {PKG} | grep -E 'versionName|versionCode'", quiet=True)
    m = re.search(r"versionName=([\w.]+)", o)
    return m.group(1) if m else ""


def open_settings_home():
    assert go_home(), "main screen not reachable"
    tap_text("تنظیمات", wait=2)
    assert wait_for(lambda ns: "SettingsActivity" in top_activity() and find(ns, "حساب و هوش مصنوعی", "pre"), 10), "settings did not open"


def open_section(title):
    nodes = wait_for(lambda ns: ns if find(ns, title, "pre") else None, 8)
    assert nodes, f"section «{title}» not on settings home"
    tap(find(nodes, title, "pre"), 1.5)


def find_row(title, max_swipes=6):
    """settings row by its title (row label = «title: value»); scrolls down if needed"""
    for i in range(max_swipes + 1):
        nodes = dump()
        n = find(nodes, title + ":", "pre") or find(nodes, title, "pre")
        if n and n["b"][3] > n["b"][1] + 10:
            return n
        swipe_up()
    return None


def screen_size():
    o = sh("wm size", quiet=True)
    m = re.findall(r"(\d+)x(\d+)", o)
    return tuple(map(int, m[-1])) if m else (1080, 2400)


def swipe_up(frac=0.45):
    w, h = screen_size()
    sh(f"input swipe {w // 2} {int(h * 0.78)} {w // 2} {int(h * (0.78 - frac))} 350", quiet=True)
    time.sleep(0.8)


def swipe_down(frac=0.45):
    w, h = screen_size()
    sh(f"input swipe {w // 2} {int(h * 0.3)} {w // 2} {int(h * (0.3 + frac))} 350", quiet=True)
    time.sleep(0.8)


def set_edit_dialog(row_title, value, secret=False):
    n = find_row(row_title)
    assert n, f"row «{row_title}» not found"
    tap(n, 1.2)
    nodes = dump()
    ed = [x for x in nodes if x["cls"].endswith("EditText")]
    assert ed, f"«{row_title}» dialog has no text field"
    tap(ed[0], 0.6)
    clear_text()
    type_text(value, secret=secret)
    got = [x for x in dump() if x["cls"].endswith("EditText")]
    t = got[0]["text"] if got else ""
    if secret:
        log(f"secret field shows {len(t)} chars (masked fields may report 0; «تست اتصال» proves the key)")
    else:
        assert value in t, f"«{row_title}»: typed «{value}», field shows «{t}»"
    tap_text("ذخیره", nodes=dump(), wait=1.2)


def footer_check(nodes, where, ignore=frozenset(), ignore_b=frozenset()):
    """footer node (ولورا x.y.z… / N مورد) below every row and inside the screen"""
    w, h = screen_size()
    foot = [n for n in nodes if n["pkg"] == PKG and not n["click"] and (n["text"] or n["desc"]) and
            (label(n).startswith("ولورا ") or re.search(r"مورد$|نمونه‌اند$", label(n) or ""))]
    assert foot, f"{where}: version footer node not found (labels: {visible_labels(nodes)[-12:]})"
    f = foot[-1]
    # the footer is centred in its container (page or ≡ drawer): a row whose centre lies right of 2× the footer centre is outside
    # that container — run 50834188818 API 30/34: the chat composer beside the open drawer (bottom 2253/2316) was counted as a drawer row
    span = (f["b"][0] + f["b"][2])
    rows = [n for n in nodes if n["pkg"] == PKG and n["click"] and n is not f and (n["b"][3] - n["b"][1]) < h * 0.4 and n["b"][3] <= h
            and label(n) not in ignore and n["b"] not in ignore_b and (n["b"][0] + n["b"][2]) / 2 <= span]
    rb = max((n["b"][3] for n in rows), default=0)
    fy1, fy2 = f["b"][1], f["b"][3]
    over = [f"«{label(n)[:30]}» {n['b']}" for n in rows if n["b"][3] > fy1 + 2]
    assert fy1 >= rb - 2, f"{where}: footer top {fy1} overlaps the cards (last row bottom {rb}; rows below the footer top: {over[:4]})"
    assert 0 <= fy1 and fy2 <= h, f"{where}: footer {fy1}..{fy2} outside the screen 0..{h}"
    return f"footer «{label(f)}» y={fy1}..{fy2}, last row bottom {rb}, gap {fy1 - rb}px"


def scroll_to_end_and_check_footer(where, max_swipes=8, ignore=frozenset(), ignore_b=frozenset()):
    last = None
    for _ in range(max_swipes):
        nodes = dump()
        sig = tuple(sorted(n["b"] for n in nodes if n["pkg"] == PKG))
        if sig == last:
            break
        last = sig
        swipe_up(0.5)
    nodes = dump()
    shot(where)
    return footer_check(nodes, where, ignore, ignore_b)

# ───────────────────────────── settings catalog (titles from the source, so the test follows the app)


def catalog():
    src = open(os.path.join(os.path.dirname(__file__), "..", "..", "app/src/main/java/ir/dastyar/agent/SettingsModel.kt"), encoding="utf-8").read()
    secs = []
    for m in re.finditer(r'Section\("(\w+)", "\w+", "([^"]+)", "[^"]*", listOf\((.*?)\), listOf\(Group', src, re.S):
        items = re.findall(r'i\("([\w.]+)", "([^"]+)"', m.group(3))
        secs.append((m.group(1), m.group(2), items))
    return secs

# ───────────────────────────── audio (emulator gRPC audio forwarder: ci/emulator/emu_audio.py — mic = injectAudio, speaker = streamAudio)

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
AUD = {"mic": None, "spk": None, "off_ms": 0.0}


def clip_path(name):
    if name == "wake_cmd_owner" and args.wake_fixture:
        return os.path.join(args.wake_fixture, "wake_cmd_owner.flac")  # 2.32.22: the pre-checked fixture, never the old clip
    return os.path.join(args.clips, name + ".flac")


def wake_fixture():
    """(usable, verdict, why) of the wake fixture's cloud-STT pre-check (wake_clip.py check); the app is judged only on a usable clip"""
    p = os.path.join(args.wake_fixture, "wake_fixture.json") if args.wake_fixture else ""
    if not p or not os.path.exists(p) or not os.path.exists(clip_path("wake_cmd_owner")):
        return False, "MISSING", f"no wake fixture (job wake_fixture did not deliver {p or '--wake-fixture'})"
    c = (json.load(open(p, encoding="utf-8")).get("check") or {})
    return c.get("verdict") == "PASS", c.get("verdict", "NOT CHECKED"), c.get("why", "")


# 2.32.22 (owner task 2): stt_ab.py shares the GEMINI key with the app under test (run 51045586795: API 34's 36 A/B calls ran in the same
# minutes as API 30's wake turn, whose §102 second opinion then got no answer for 10 s). It now runs only on API 30, only after a wake-text
# miss, and only after the LAST app turn of the audio phase (end of phase_audio), paced (stt_ab.PACE_S).
PENDING_AB = []


def speech_end_s(name):
    """seconds from the clip start to the end of its last loud frame"""
    p = f"{OUT}/audio/_{name}.wav"
    if not os.path.exists(p):
        subprocess.run(["sox", clip_path(name), "-r", "16000", "-c", "1", "-b", "16", p], capture_output=True)
    w = wave.open(p)
    n = w.getnframes()
    data = w.readframes(n)
    s = struct.unpack(f"<{n}h", data)
    fr = 320
    last = 0
    for i in range(0, n - fr, fr):
        e = sum(v * v for v in s[i:i + fr:4]) / (fr / 4)
        if e > 300 ** 2:
            last = i + fr
    return last / 16000, n / 16000


# 2.32.20: on images whose sound card is virtio-snd (API 34/35; API 30 = Intel HDA) ONE injectAudio stream is kept for the whole run and
# only armed/disarmed per capture. Root cause (emulator 37.x source, external/qemu audio/audio_forwarder.c + hw/audio/virtio-snd.c):
# injectAudio swaps the guest's CURRENT capture voice for a forwarder voice (audio_forwarder_enable) and on close restores the voice it
# saved (audio_forwarder_disable). virtio-snd opens/closes a host voice per guest PCM prepare/release, so a stream closed AFTER the app's
# AudioRecord ended re-activates a voice of a released stream (its callback writes uninitialised scratch into the next capture →
# «loud non-speech», or exact zeros; freed memory → emulator death), and a stream spanning a reopen closes the guest's live voice
# («fwd: Warning! Unexpected active device!» — runs 50896822417/50900944673/50910691295/50911991676 API 34, 3–4× each, never on API 30;
# run 50882550865 API 34 lost the emulator during lock ON). Opening while no capture exists dereferences a NULL voice (g_prev_sw).
# With one stream nothing is ever disabled mid-run, and every later guest voice opens on the forwarder driver.
PERSIST = int(args.api) >= 33


def mic_close():
    """ends the current injectAudio stream (run 50848120630: a stream kept open across captures fed every later AudioRecord
    loud non-speech — onset at 100 ms, rms 4–15k before any clip, 30 s «max», empty transcript — on API 30 and 34; the only
    capture that heard the clip correctly was the first, whose stream was opened while that AudioRecord was already open)"""
    m = AUD["mic"]
    if PERSIST and m is not None and m.alive:
        m.disarm()
        log(f"mic stream disarmed (kept open, virtio-snd): packets={m.sent} pacer resets={m.resets} arms={m.arms} err={m.err}")
        return
    AUD["mic"] = None
    if m is not None:
        log(f"mic stream closed: packets={m.sent} pacer resets={m.resets} err={m.err}")
        m.stop()
        time.sleep(0.5)


def ensure_mic(fresh=True):
    """opens an injectAudio stream — only while the app holds an AudioRecord (the emulator can crash otherwise).
    fresh=True (default): one stream per capture — the previous stream is closed first (see mic_close)."""
    m = AUD["mic"]
    if m is not None and m.alive and (PERSIST or not fresh):
        m.loop = AUD["spk"] if AUD.get("loop") else None
        m.arm()
        return m
    if PERSIST and m is not None:
        log(f"persistent mic stream died ({m.err}); opening a new one")
        AUD["mic"] = None
    mic_close()
    import emu_audio
    err = None
    for i in range(4):
        try:
            m = emu_audio.Mic(log=log)
            if AUD.get("loop"):
                m.loop = AUD["spk"]
            m.start()
            AUD["mic"] = m
            return m
        except Exception as e:  # FAILED_PRECONDITION while the emulator still releases the previous stream
            err = e
            time.sleep(0.8)
    raise AssertionError(f"emulator mic stream could not be opened: {err}")


def play(name, block=True, fresh=True):
    """plays a clip into the emulator mic on a NEW stream (opened now, while the app is capturing) — or, fresh=False, on the stream
    already open for the same AudioRecord (the wake listener keeps one AudioRecord for its whole life);
    returns the device epoch ms at which its first packet went out"""
    m = ensure_mic(fresh=fresh)
    st = {}
    ev = m.play(clip_path(name), block=False, on_start=lambda: st.setdefault("host", time.time()))
    if block:
        _, dur = speech_end_s(name)
        ev.wait(dur + 15)
    else:
        t_end = time.time() + 3
        while "host" not in st and time.time() < t_end:
            time.sleep(0.02)
    h = st.get("host", time.time())
    return h * 1000 + AUD["off_ms"]


class Recorder:
    """what Velora played (emulator streamAudio) from now on, to tell whether she was silent"""
    def __init__(self, path):
        self.path = path
        self.start_host = time.time()

    def stop(self):
        time.sleep(0.3)

    def loud_spans(self, thr=400):
        spk = AUD["spk"]
        return spk.loudness_spans(self.start_host, thr) if spk else []


def audio_setup():
    """speaker tap (streamAudio) + host/device clock offset; the mic stream opens at the first capture (ensure_mic)"""
    o = adb("emu", "avd", "hostmicon")
    log("hostmicon:", o.strip()[:100])
    d, h = dev_ms()
    AUD["off_ms"] = (d - h) if d else 0.0
    import emu_audio
    try:
        AUD["spk"] = emu_audio.Speaker(log=log).start()
        log("emulator speaker tap: streamAudio on", AUD["spk"].addr)
    except Exception as e:
        log("streamAudio unavailable:", e)


HAL_READ_EIO = re.compile(r"android\.hardware\.audio@[\d.]+-impl\.ranchu: pcmRead:\d+ pcm_readi failed with 'cannot read/write stream data: I/O error'")
HAL_WRITE_EIO = re.compile(r"android\.hardware\.audio@[\d.]+-impl\.ranchu: pcmWrite:\d+ pcm_writei failed with 'cannot read/write stream data: I/O error'")


def hal_io_errors(raw):
    """guest audio HAL EIO lines (the emulator's virtual sound card failing), counted from raw logcat"""
    r = [l for l in raw.splitlines() if HAL_READ_EIO.search(l)]
    w = [l for l in raw.splitlines() if HAL_WRITE_EIO.search(l)]
    return {"read": len(r), "write": len(w), "first": (r or w or [""])[0].strip()[:200]}


def diag_between(pos):
    return diag(logcat_since(pos))


def first(lines, pat, after=0.0):
    r = re.compile(pat)
    for t, l in lines:
        if t >= after and r.search(l):
            return t, l
    return None


def all_of(lines, pat):
    r = re.compile(pat)
    return [(t, l) for t, l in lines if r.search(l)]


def wait_diag(pos, pat, timeout, after=0.0):
    end = time.time() + timeout
    while time.time() < end:
        h = first(diag(logcat_since(pos)), pat, after)
        if h:
            return h
        time.sleep(0.7)
    return None


def stop_session():
    """ends any voice session/task: home screen + stop button if visible"""
    nodes = dump()
    n = find(nodes, "توقف کار")
    if n:
        tap(n, 1.0)
    go_home()
    time.sleep(1.5)


def start_listening():
    """mic button on the main screen → voice session (same path as a user tap)"""
    assert go_home(), "main screen not reachable"
    n = find(dump(), "صحبت با ولورا")
    assert n, "mic button «صحبت با ولورا» not on the main screen"
    time.sleep(3)  # every uiautomator dump unbinds accessibility services for a moment (UiAutomation); let AgentService reconnect
    pos = logcat_pos()
    tap(n, 0.0)
    h = fast_wait(pos, r"\[turn\] capture start", 12)
    assert h, "mic tap did not start a capture (no «[turn] capture start»)"
    return pos, h[0]


def fast_wait(pos, pat, timeout):
    """like wait_diag, polled every 50 ms with no settle delay: the mic stream must open within ≈ 300 ms of the capture, or the app
    sees > 1 s of digital silence, marks the source dead and reopens another AudioRecord (run 50860978009 API 30 «VOICE_RECOGNITION
    delivered only silence for 1s → trying next source»), and a stream that spans two AudioRecords feeds garbage"""
    r = re.compile(pat)
    end = time.time() + timeout
    while time.time() < end:
        try:
            with open(LOGCAT, encoding="utf-8", errors="replace") as f:
                f.seek(pos)
                txt = f.read()
        except OSError:
            txt = ""
        for t, l in diag(txt):
            if r.search(l):
                return t, l
        time.sleep(0.05)
    return None

# ═════════════════════════════ phases


def phase_setup():
    PHASE[0] = "setup"
    logcat_start()
    sh("settings put global window_animation_scale 0"); sh("settings put global transition_animation_scale 0")
    sh("settings put global animator_duration_scale 0")
    sh("svc power stayon true"); sh("input keyevent 82"); sh("wm dismiss-keyguard")
    sh("setprop log.tag.VeloraDiag DEBUG")
    # run 50848120630 API 35: «Pixel Launcher isn't responding» came over the app every ~8 s and every tap missed. System crash/ANR
    # dialogs are hidden; Velora's own ANRs and crashes are still read from logcat (crashes()) and fail the step.
    sh("settings put global hide_error_dialogs 1")
    EMU["abi"] = sh("getprop ro.product.cpu.abi", quiet=True).strip()
    EMU["bridge"] = sh("getprop ro.dalvik.vm.native.bridge", quiet=True).strip()
    log(f"device abi {EMU['abi']}, native bridge «{EMU['bridge']}»")
    sh("settings put system screen_off_timeout 1800000")
    if args.adbkeyboard:
        o = install(args.adbkeyboard, ("-r", "-g"))
        log("adbkeyboard:", o.strip()[-120:])
        ok = False
        for i in range(20):
            if IME in sh("ime list -a -s", quiet=True):
                sh(f"ime enable {IME}"); sh(f"ime set {IME}")
                if IME in sh("settings get secure default_input_method", quiet=True):
                    ok = True
                    break
            time.sleep(2)
        log("ADBKeyBoard active:", ok)
        if not ok:
            raise SystemExit("ADBKeyBoard could not be made the input method (Persian typing impossible)")


def phase_clean():
    PHASE[0] = "clean"
    adb("uninstall", PKG)

    def inst():
        o = install(args.apk)
        assert "Success" in o, f"install failed: {o.strip()[-300:]}"
        v = version_name()
        if args.expect_version:
            assert v == args.expect_version, f"installed versionName {v}, expected {args.expect_version}"
        return f"installed {v}"
    if check("clean install of the signed APK", inst) != "PASS":
        raise SystemExit("cannot continue without the app")

    def first_launch():
        pos = logcat_pos()
        launch()
        shot("first_launch")
        assert "OnboardingActivity" in top_activity() or is_home(dump()), f"first screen is {top_activity()}"
        ok = onboarding()
        shot("main_after_onboarding")
        assert ok, f"onboarding did not reach the main screen (top {top_activity()})"
        return "onboarding → main screen"
    check("first launch + onboarding → main screen, no crash", first_launch)

    def relaunch():
        sh(f"am force-stop {PKG}")
        launch()
        nodes = dump()
        assert is_home(nodes), f"relaunch did not open the main screen ({top_activity()})"
        return "cold relaunch OK"
    check("cold relaunch opens the main screen directly", relaunch)


def main_buttons(tag):
    """taps every clickable node of the main screen once, restores, records what each did"""
    assert go_home(), "main screen not reachable"
    nodes = dump()
    shot(f"{tag}_main")
    btns = []
    for n in nodes:
        if n["pkg"] != PKG or not n["click"] or n["cls"].endswith("EditText"):
            continue
        l = label(n)
        if not l or l in [label(b) for b in btns]:
            continue
        btns.append(n)
    assert len(btns) >= 6, f"only {len(btns)} buttons on the main screen: {[label(b) for b in btns]}"
    did = []
    for b in btns:
        l = label(b)
        go_home()
        nodes = dump()
        n = find(nodes, l) or b
        pos = logcat_pos()
        tap(n, 1.8)
        act = top_activity()
        after = dump()
        what = ("dialog" if dialog_open(after) else "chat" if is_chat(after) else "home" if is_home(after) else "") + " " + act.split("/")[-1]
        shot(f"{tag}_btn_{l[:20]}")
        c = crashes(logcat_since(pos))
        assert not c, f"button «{l}» crashed:\n{c[0]}"
        did.append(f"«{l}» → {what.strip()}")
        stop_session()
    return "; ".join(did)


def phase_nokey():
    PHASE[0] = "nokey"
    check("every main-screen button responds without an API key (no crash)", lambda: main_buttons("nokey"))

    def send_nokey():
        go_chat()
        nodes = dump()
        ed = edit_fields(nodes)
        assert ed, "chat input not found"
        tap(ed[-1], 0.6)
        type_text("سلام بدون کلید")
        tap_text("ارسال", wait=2.0)
        act = top_activity()
        assert "SettingsActivity" in act, f"send without a key should open settings with a message, top is {act}"
        back()
        nodes = dump()
        kept = any("بدون کلید" in (n["text"] or "") for n in nodes)
        return f"settings opened (key missing); typed text kept={kept}"
    check("chat send without a key opens settings (no crash, text kept)", send_nokey)


def set_key():
    open_settings_home()
    open_section("حساب و هوش مصنوعی")
    set_edit_dialog("کلید Gemini", KEY or FAKE_KEY, secret=True)
    go_home()
    return "real key from GEMINI_API_KEY" if KEY else "placeholder key (no GEMINI_API_KEY secret) — STT/model assertions skipped"


MSG1 = "این یک پیام آزمایشی است؛ فردا دوباره بهت سر می‌زنم."


_retry = {}


def send_chat(text, want_reply):
    go_chat()
    nodes = dump()
    ed = edit_fields(nodes)
    assert ed, "chat input not found"
    tap(ed[-1], 0.6)
    clear_text()
    type_text(text)
    probe = text[:14]
    send = find(dump(), "ارسال")
    assert send, "«ارسال» not on screen"
    pos = logcat_pos()
    tap(send, 0.3)
    rep = None
    if want_reply:
        # no uiautomator dumps while Velora works: every dump registers a UiAutomation, which unbinds accessibility services
        # (logcat: «[a11y] state=ENABLED_NOT_RUNNING» → «service connected» after each dump) and Velora's task runner is one.
        # Run 50834188818 API 34: the reply never came while the test polled the screen every 2 s.
        rep = wait_diag(pos, r"\[turn\] reply «", 90)
    ok = wait_for(lambda ns: any(probe in (n["text"] or "") and not n["cls"].endswith("EditText") for n in ns), 12)
    shot("chat_sent")
    assert ok, f"sent message «{probe}…» not shown in the chat (top {top_activity()})"
    if not want_reply:
        return "user message stored and listed"
    assert rep, f"no «[turn] reply» from Velora within 90 s after «{probe}…» (real key set)"
    if "success=true" not in rep[1]:
        # run 50860978009 API 35: every model answered http 503 (Gemini outage) and Velora said so honestly (§18). That is not an app
        # failure; the models cool down 5 min, so wait that out and send once more before judging.
        tried = all_of(diag_between(pos), r"\[app\] model: .* skipped .*\(http (\d+)")
        outage = tried and all("http 503" in l or "http 500" in l or "http 502" in l for _, l in tried)
        if outage and not _retry.get(text):
            _retry[text] = True
            log(f"Gemini outage ({len(tried)} models http 5xx) → honest failure reply; resending once after the 5-min cooldown")
            time.sleep(320)
            return send_chat(text, want_reply)
        if outage:
            raise Info(f"external Gemini outage twice (http 5xx on every model); Velora's honest failure reply was shown: {rep[1][:160]}")
    assert "success=true" in rep[1], f"Velora answered with a failure: {rep[1][:200]}"
    nodes = wait_for(lambda ns: ns if any(n["pkg"] == PKG and n["desc"] == "کپی متن" and n["b"][1] > ok_y(ns, probe) for n in ns) else None, 15)
    shot("chat_reply")
    assert nodes, f"Velora replied ({rep[1][:120]}) but no reply bubble below the message"
    return "user message stored; assistant reply shown: " + rep[1][:120]


def ok_y(nodes, probe):
    """top y of the user's bubble with this text (a reply bubble below it is the answer)"""
    ys = [n["b"][1] for n in nodes if probe in (n["text"] or "") and not n["cls"].endswith("EditText")]
    return max(ys) if ys else 10 ** 6


def drawer_labels():
    nodes = dump()
    base = set(visible_labels(nodes))
    tap_text("منو", wait=1.2)
    nodes = dump()
    return [label(n) for n in nodes if n["pkg"] == PKG and n["click"] and label(n) and label(n) not in base], nodes


def phase_ui():
    PHASE[0] = "ui"
    check("API key saved through Settings → کلید Gemini", set_key)
    check("accessibility service bound (Velora's task runner)", lambda: (enable_a11y(), "bound" if PKG in sh("dumpsys accessibility | grep -i 'Bound services' -A3", quiet=True) else (_ for _ in ()).throw(AssertionError("AgentService not bound")))[1])
    check("chat: type + send → message stored and listed", lambda: send_chat(MSG1, want_reply=bool(KEY)))

    def bubble_buttons():
        go_chat()
        nodes = wait_for(lambda ns: ns if find(ns, "کپی متن") else None, 30) or dump()
        done = []
        for l in ("کپی متن", "خواندن با صدا"):
            n = find(nodes, l)
            if n:
                tap(n, 1.2)
                done.append(l)
        sh(f"am start -n {MAIN}", quiet=True)
        assert done, "no bubble buttons (کپی/خواندن) found"
        return "tapped " + ", ".join(done)
    check("chat bubble buttons (copy, read aloud)", bubble_buttons)

    def chat_buttons():
        go_chat()
        out = []
        tap_text("دیکته (نگه دارید: گفت‌وگوی صوتی)", "pre", wait=1.5)
        tap_text("دیکته (نگه دارید: گفت‌وگوی صوتی)", "pre", wait=1.0)  # second tap cancels the dictation
        out.append("dictation start/cancel")
        go_chat()
        nodes = dump()
        tap(find(nodes, "ارسال"), 1.0)  # empty input → focus + keyboard, no send
        out.append("empty send focuses the input")
        go_chat()
        tap_text("برگشت به خانه", wait=1.2)
        assert is_home(dump()), "«برگشت به خانه» did not return to the main screen"
        out.append("home")
        return ", ".join(out)
    check("chat header/composer buttons (dictation, send, home)", chat_buttons)

    def drawer_all():
        go_chat()
        labels, nodes = drawer_labels()
        shot("drawer_open")
        assert len(labels) >= 8, f"drawer has only {labels}"
        did = []
        for l in labels:
            go_chat()
            tap_text("منو", wait=1.0)
            n = find(dump(), l)
            if not n:
                did.append(f"«{l}» not found")
                continue
            pos = logcat_pos()
            tap(n, 1.8)
            after = dump()
            what = "dialog" if dialog_open(after) else top_activity().split("/")[-1]
            shot(f"drawer_{l[:16]}")
            c = crashes(logcat_since(pos))
            assert not c, f"drawer item «{l}» crashed:\n{c[0]}"
            if dialog_open(after):
                n2 = find(after, "نه") or find(after, "بستن") or find(after, "لغو")
                tap(n2, 0.8) if n2 else back()
            did.append(f"«{l}» → {what}")
            go_chat()
        return "; ".join(did)
    check("every ≡ drawer item responds", drawer_all)

    def drawer_footer():
        go_chat()
        nodes0 = dump()
        under = frozenset(visible_labels(nodes0))  # the chat stays in the tree under the drawer (composer, mic…): not drawer rows
        # unlabelled chat containers too, by their bounds (run 50848120630 API 30/34: the composer box «» (29,2024,1052,2253) under the
        # drawer was counted as a drawer row; the screenshot shows the footer below the last card)
        under_b = frozenset(n["b"] for n in nodes0 if n["pkg"] == PKG and not label(n))
        tap_text("منو", wait=1.0)
        r = scroll_to_end_and_check_footer("drawer_end", ignore=under - {"منو"}, ignore_b=under_b)
        back()
        return r
    check("≡ drawer scrolled to the end: version footer visible, not over the rows", drawer_footer)

    def new_chat_archive():
        go_chat()
        tap_text("منو", wait=1.0)
        tap_text("گفت‌وگوی جدید", "pre", wait=1.2)
        nodes = dump()
        assert dialog_open(nodes), "«گفت‌وگوی جدید» with messages should ask first"
        tap_text("شروع کن", nodes=nodes, wait=1.2)
        nodes = dump()
        assert not any(MSG1[:14] in (n["text"] or "") for n in nodes), "old message still in the new chat"
        return "archived; chat is empty"
    check("«گفت‌وگوی جدید» archives the chat after one question", new_chat_archive)

    def open_history():
        go_chat()
        tap_text("منو", wait=1.0)
        tap_text("گفت‌وگوهای قبلی", "pre", wait=1.8)
        assert "ChatHistoryActivity" in top_activity(), f"history did not open ({top_activity()})"
        return dump()

    def rename():
        nodes = open_history()
        shot("history_list")
        cards = [n for n in nodes if n["pkg"] == PKG and n["long"]]
        assert cards, f"no chat in «گفت‌وگوهای قبلی» (labels {visible_labels(nodes)})"
        long_press(cards[0])
        tap_text("تغییر نام", nodes=dump(), wait=1.0, pkg="")
        ed = [n for n in dump() if n["cls"].endswith("EditText")]
        assert ed, "rename field missing"
        tap(ed[0], 0.5)
        clear_text()
        type_text("گفت‌وگوی آزمون CI")
        tap_text("ذخیره", nodes=dump(), wait=1.2, pkg="")
        ok = wait_for(lambda ns: find(ns, "گفت‌وگوی آزمون CI"), 6)
        shot("history_renamed")
        assert ok, "new title not in the list"
        return "renamed"
    check("history: rename (long press → تغییر نام)", rename)

    def search():
        open_history()
        tap_text("جست‌وجو در گفت‌وگوها", wait=1.0)
        res = {}
        for q in ("می زنم", "می‌زنم"):
            nodes = dump()
            tap(edit_fields(nodes)[0], 0.4)
            clear_text()
            type_text(q)
            nodes = wait_for(lambda ns: ns if any("سر می" in label(n) for n in ns if n["pkg"] == PKG) or find(ns, "چیزی پیدا نشد.") else None, 8) or dump()
            shot(f"search_{'space' if ' ' in q else 'zwnj'}")
            hit = any("سر می" in label(n) for n in nodes if n["pkg"] == PKG)
            res[q] = hit
        tap_text("پاک کردن", wait=0.8)
        assert not (edit_fields(dump())[0]["text"] or "").strip() or edit_fields(dump())[0]["text"] == "جست‌وجو", "× did not clear the field"
        tap_text("بستن جست‌وجو", wait=0.8)
        assert find(dump(), "گفت‌وگوهای قبلی"), "→ did not close the search bar"
        tap_text("جست‌وجو در گفت‌وگوها", wait=0.8)
        if ime_shown():
            back()  # first back hides the keyboard (Android), the next one is the app's
        back()
        nodes = dump()
        assert find(nodes, "گفت‌وگوهای قبلی") and "ChatHistoryActivity" in top_activity(), "back key should close the search, not the page"
        assert all(res.values()), "search results: " + ", ".join(f"«{k}»={'found' if v else 'NOT found'}" for k, v in res.items())
        return "«می زنم» and «می‌زنم» both find «سر می‌زنم»; × clears; → and back close the search"
    check("history search «می زنم» vs «می‌زنم», × / → / back", search)

    def delete():
        nodes = open_history()
        n = find(nodes, "گفت‌وگوی آزمون CI") or ([c for c in nodes if c["long"]] or [None])[0]
        assert n, "nothing to delete"
        card = min((c for c in nodes if c["long"] and c["b"][1] <= n["b"][1] <= c["b"][3]), key=lambda c: c["b"][3] - c["b"][1], default=n)
        long_press(card)
        tap_text("حذف", nodes=dump(), wait=1.0, pkg="")
        tap_text("حذف", nodes=dump(), wait=1.2, pkg="")
        ok = wait_for(lambda ns: not find(ns, "گفت‌وگوی آزمون CI"), 6)
        shot("history_deleted")
        assert ok, "chat still listed after delete"
        back()
        return "deleted"
    check("history: delete (long press → حذف → حذف)", delete)

    def find_bar():
        send_chat("پیام دوم؛ بعداً بهت زنگ می‌زنم.", want_reply=False)
        open_history()
        tap_text("جست‌وجو در گفت‌وگوها", wait=0.8)
        tap(edit_fields(dump())[0], 0.4)
        type_text("زنگ می‌زنم")
        n = wait_for(lambda ns: next((x for x in ns if x["pkg"] == PKG and x["click"] and "شما" in label(x)), None) or
                     next((x for x in ns if x["pkg"] == PKG and "زنگ" in label(x)), None), 8)
        assert n, "message result not listed"
        tap(n, 2.0)
        nodes = dump()
        shot("find_bar")
        bar = [l for l in ("نتیجه‌ی قبلی", "نتیجه‌ی بعدی", "بستن جست‌وجو") if find(nodes, l)]
        assert is_chat(nodes) or bar, f"result did not open the chat ({top_activity()})"
        for l in bar:
            tap(find(dump(), l), 0.6)
        return f"opened in chat, find bar buttons {bar}"
    check("search result opens the chat with ↑ ↓ × find bar", find_bar)

    def personalize():
        go_chat()
        tap_text("منو", wait=1.0)
        tap_text("شخصی‌سازی", "pre", wait=2.0)
        assert "PersonalizeActivity" in top_activity(), f"personalize did not open ({top_activity()})"
        nodes = dump()
        shot("personalize")
        ctr = [n for n in nodes if n["pkg"] == PKG and n["click"] and label(n) and label(n) != "بازگشت"]
        assert len(ctr) >= 10, f"only {len(ctr)} personalization controls"
        did, missing = [], []
        for c in ctr:
            l = label(c)
            key = re.sub(r"\s*[۰-۹0-9]+\s*[٪%]?$", "", l.split(" (")[0])  # a slider's label carries its value
            cur = find(dump(), key, "pre")
            if not cur:  # never tap stale coordinates (a page change would send the tap to another app)
                missing.append(l)
                continue
            tap(cur, 1.2)
            act = top_activity()
            if "PersonalizeActivity" not in act:
                # «عکس من» opens the system photo picker: it must open, and back must return to the page
                did.append(f"{key} → {act.split('/')[-1] or act}")
                back(1.5)
                ok = wait_for(lambda ns: "PersonalizeActivity" in top_activity() and find(ns, "بازگشت"), 8)
                assert ok, f"after «{key}» opened {act}, back did not return to personalization (top {top_activity()})"
            else:
                did.append(key)
        shot("personalize_after")
        assert not missing, f"controls gone after other taps: {missing}"
        # back to defaults (the next phases and the owner's look must not inherit the test's accent)
        r = find(dump(), "بازگشت به پیش‌فرض", "pre")
        assert r, "«بازگشت به پیش‌فرض» missing"
        tap(r, 5.0)  # «برگردان» undo is offered for 4 s; wait it out
        nodes = dump()
        assert find(nodes, "رنگ اصلی: طلایی (انتخاب‌شده)", "pre"), "reset did not restore the gold accent"
        tap_text("بازگشت", nodes=nodes, wait=1.2)
        return f"{len(did)} controls tapped, reset to default ({'; '.join(did)[:400]})"
    check("personalization controls respond", personalize)

    def orb_gallery_quick(n, title):
        """«همه‌ی گوی‌ها» opens the orb gallery (a page inside SettingsActivity, so the activity does not change).
        Run 50834188818: the old loop took it for an in-place toggle and tapped «گوی ولورا» on the gallery to «restore» it; API 34's emulator
        died silently ~50 s later, API 30 stayed on the gallery and the next row («جواب صوتی») was «not found». Now: open, check, shot,
        memory, back at once — no tile is tapped (owner's look unchanged)."""
        mem("before orb gallery")
        pos = logcat_pos()
        before = set(visible_labels(dump()))
        tap(n, 1.2)
        nodes = dump()
        shot("settings_orb_gallery")
        c = crashes(logcat_since(pos))
        assert not c, f"orb gallery crashed:\n{c[0]}"
        changed = len(set(visible_labels(nodes)) - before)
        mem("orb gallery open")
        back(1.0)
        open_settings_home(); open_section(title)
        mem("after orb gallery")
        assert changed >= 3, f"«همه‌ی گوی‌ها» did not open a page ({changed} new labels)"
        return f"gallery opened ({changed} new labels), closed"

    def settings_all():
        report, missing = [], []
        for sid, title, items in catalog():
            open_settings_home()
            open_section(title)
            shot(f"settings_{sid}")
            for iid, it in items:
                if iid in ("voice.wake", "ai.test"):
                    continue
                # the «گوی ولورا» row is a strip of orb tiles; its page opens from «همه‌ی گوی‌ها» (VeloraSettings.orbBlock)
                n = find_row("همه‌ی گوی‌ها" if iid == "voice.orb" else it)
                if not n:
                    missing.append(f"{sid}/{iid} «{it}»")
                    open_settings_home(); open_section(title)
                    continue
                before_act = top_activity()
                pos = logcat_pos()
                if iid == "voice.orb":
                    report.append("voice.orb:" + orb_gallery_quick(n, title))
                    continue
                tap(n, 1.4)
                after = dump()
                act = top_activity()
                c = crashes(logcat_since(pos))
                assert not c, f"row {iid} crashed:\n{c[0]}"
                if dialog_open(after) or act != before_act:
                    what = "dialog" if dialog_open(after) else act.split("/")[-1]
                    back()
                    for _ in range(3):
                        if top_activity() == before_act and not dialog_open(dump()):
                            break
                        back()
                    if top_activity() != before_act:
                        open_settings_home(); open_section(title)
                else:
                    what = "in place"
                    if iid not in ("info.version", "info.copy", "info.crash", "look.reset", "perm.restricted"):
                        n2 = find_row(it)
                        if n2:
                            tap(n2, 1.2)  # toggle back
                            what = "toggled+restored"
                report.append(f"{iid}:{what}")
            report.append(f"[{sid} end] " + scroll_to_end_and_check_footer(f"settings_{sid}_end"))
        open_settings_home()
        report.append("[home end] " + scroll_to_end_and_check_footer("settings_home_end"))
        assert not missing, "rows not found: " + ", ".join(missing) + " | " + "; ".join(report)[:1500]
        return "; ".join(report)
    check("every settings row responds; every page scrolled to the end has its footer below the cards", settings_all)

    def settings_search():
        open_settings_home()
        swipe_down(0.8)
        nodes = dump()
        ed = edit_fields(nodes)
        assert ed, "settings search field missing"
        tap(ed[0], 0.5)
        type_text("صدا")
        nodes = dump()
        shot("settings_search")
        assert find(nodes, "، در ", "in"), "no search result rows («…، در …»)"
        clear_text()
        back(); back()
        return "results listed"
    check("settings search", settings_search)

    def test_connection():
        if not KEY:
            raise Skip("no GEMINI_API_KEY")
        open_settings_home()
        open_section("حساب و هوش مصنوعی")
        tap(find_row("تست اتصال"), 1.0)
        n = wait_for(lambda ns: find(ns, "اتصال برقرار است", "pre", pkg="") or find(ns, "خطا", "pre", pkg=""), 30)
        shot("ai_test")
        assert n and label(n).startswith("اتصال برقرار است"), f"connection test: {label(n) if n else 'no dialog'}"
        back()
        return label(n).replace("\n", " ")
    check("Settings → تست اتصال with the real key", test_connection)

# ───────────────────────────── audio


LAST_TURN = {}


def _ts(line):
    m = re.match(r"^\s*(\d+\.\d+)\s", line)
    return float(m.group(1)) if m else None


def clip_speech_ms(name):
    """ms of the clip above the speech level (20 ms frames, rms > 300)"""
    p = f"{OUT}/audio/_{name}.wav"
    if not os.path.exists(p):
        speech_end_s(name)
    w = wave.open(p)
    n = w.getnframes()
    smp = struct.unpack(f"<{n}h", w.readframes(n))
    return 20 * sum(1 for i in range(0, n - 320, 320) if (sum(v * v for v in smp[i:i + 320:4]) / 80) ** 0.5 > 300)


def emulator_dropped_clip(t):
    """the emulator, not the app, lost the clip: the HAL padded the capture with silence many times AND the app heard < half of the clip's
    speech. Evidence-based, used only to repeat a turn ONCE; the repeat is judged normally and both attempts are reported."""
    v, c = t.get("voiced_ms"), t.get("clip_speech_ms")
    return bool(v is not None and c and t.get("hal_late_inserts", 0) >= 50 and v < 0.5 * c)


def emulator_mic_silent(t):
    """the emulator, not the app, delivered nothing: no capture ended, the app logged «no microphone source delivered audio» (every source
    exact digital zeros for 1 s) while the injectAudio stream was open and had sent ≥ 100 packets (2 s). A phone mic is never exact zeros.
    Evidence-based, used only to repeat a turn ONCE; the repeat is judged normally and both attempts are reported."""
    return bool(not t.get("capture_end_seen") and t.get("all_sources_zero", 0) >= 1 and t.get("mic_packets", 0) >= 100)


def audio_turn(name, clip, expect_close, timeout=40, stt_expect=None, lock=False, after_end=None):
    """starts a voice session with the mic button, plays one clip, checks how the capture ended and that Velora was not silent"""
    rec = Recorder(f"{OUT}/audio/{args.api}_{name}")
    end_s, dur = speech_end_s(clip)
    pos, t_cap = start_listening()
    # 2.32.22: the clip is NOT played to its end when the app closes its capture earlier: the stream is closed/disarmed at «capture end».
    # Root cause (runs 51033414792 + 51065926601 API 34): play() blocked until the whole 18.6 s مداحی clip was injected although the lock-ON
    # capture had closed after 3.4 s; on virtio-snd (one persistent stream) the emulator kept the un-read remainder queued and delivered it to
    # the NEXT AudioRecord — the wake listener ~50 s later heard «یا حسین یا حسین» and the wake clip arrived 17 s late.
    d0 = play(clip, block=False)
    speech_end_dev = d0 / 1000 + end_s
    h = wait_diag(pos, r"\[turn\] capture end:", timeout + dur)
    m = AUD["mic"]
    sent = m.sent if m is not None else 0
    if m is not None:  # diagnostic only (run 50834188818: every capture after the first heard 30 s of loud non-speech)
        log(f"mic stream: alive={m.alive} packets={m.sent} pacer resets={m.resets} queued={m.q.qsize()} playing={m.cur is not None} err={m.err}")
    mic_close()  # never let a stream outlive its capture (the app opens a follow-up AudioRecord after the reply)
    if after_end and h:
        after_end(pos, h[0])
    # 2.32.22: wait for the app to finish the turn («[app] speak:» / «[turn] reply «» / error) instead of a fixed 9 s. Run 51079657034 API 30
    # speech_flat_lock0: the first STT request got no answer in 3250 ms, the second went out 3.77 s after capture end and the harness read
    # the log at 9 s, inside the app's own deadline SttPolicy.deadlineMs(25620 ms) = 15 s. Cap = the app's worst case (turn_wait.py).
    if h:
        am = re.search(r"(\d+)ms audio", h[1])
        cap_s = turn_wait.reply_wait_cap_s(int(am.group(1)) if am else 0, STT_FORMULA)
        t_w = time.time()
        done = wait_diag(pos, turn_wait.TURN_DONE_RE, cap_s, after=h[0])
        log(f"{name}: turn {'finished' if done else 'NOT finished'} {time.time() - t_w:.1f}s after capture end (cap {cap_s:.0f}s)"
            + (f": {done[1][:100]}" if done else ""))
        time.sleep(3)  # her spoken answer reaches the speaker tap (never-silent evidence)
    else:
        time.sleep(9)
    rec.stop()
    mic_close()
    lines = diag_between(pos)
    with open(f"{OUT}/audio/{args.api}_{name}.diag.txt", "w", encoding="utf-8") as f:
        f.write("\n".join(f"{t:.3f} {l}" for t, l in lines))
    stop_session()
    # 2.32.43: what the app heard in this turn (SttDump, emulator only), next to its diag file
    try:
        dump_v = turn_dump_pull(name, clip)
    except Exception as e:
        dump_v = {"verdict": [f"pull failed: {e}"]}
    # 2.32.19: evidence for emulator_mic_silent() (run 50896822417 API 34 eos: stream open 45 s, 2274 packets, the app got exact zeros
    # from all three sources three times — a phone mic is never digital zero)
    LAST_TURN.clear()
    LAST_TURN.update({"mic_packets": sent, "all_sources_zero": len(all_of(lines, r"no microphone source delivered audio")), "capture_end_seen": bool(h)})
    assert h, f"{name}: no «capture end» line"
    reason = re.search(r"capture end: ([^,(]+)", h[1]).group(1).strip()
    out = {"capture_end": reason, "line": h[1][:200], "dump": dump_v.get("verdict")}
    # 2.32.18: how often the guest audio HAL padded the mic with silence during this capture (run 50882550865 API 34 eos: 116 lines and
    # voiced=260ms of a clip with 720ms of speech, vs 8–13 lines in the captures that heard it whole)
    raw = logcat_since(pos)
    late = [l for l in raw.splitlines() if LATE_RE in l and _ts(l) and t_cap - 0.1 <= _ts(l) <= h[0]]
    out["hal_late_inserts"] = len(late)
    vm = re.search(r"voiced=(\d+)ms", h[1])
    out["voiced_ms"] = int(vm.group(1)) if vm else None
    out["clip_speech_ms"] = clip_speech_ms(clip)
    LAST_TURN.clear(); LAST_TURN.update(out)
    LAST_TURN["late_first"] = late[0].strip()[:200] if late else ""
    on = first(lines, r"\[turn\] speech onset")
    if on:
        # «speech» heard before the clip's first packet went out = the mic delivered something else (run 50848120630 signature)
        out["onset_before_clip_ms"] = int((d0 / 1000 - on[0]) * 1000) if on[0] < d0 / 1000 - 0.15 else 0
    if expect_close == "background":
        if not reason.startswith("background audio"):
            raise (SilenceEndMismatch if reason == "silence" else AssertionError)(f"{name}: expected the capture to close as background audio, got «{reason}» (diag: {h[1][:200]})")
    man = OWNER_END.get(clip)
    if man is not None:
        out["capture_end_after_owner_ms"] = int((h[0] - (d0 / 1000 + man)) * 1000)
    elif expect_close == "not-background":
        assert not reason.startswith("background audio"), f"{name}: continuous speech was closed as background audio (§90 regression): {h[1][:200]}"
        eos = h[0] - speech_end_dev
        out["end_of_speech_ms"] = int(eos * 1000)
        if eos <= -0.3:
            raise (SilenceEndMismatch if level_end(reason) else AssertionError)(f"{name}: capture ended {-eos:.1f}s BEFORE the speech ended")
    stt = first(lines, r"\[stt\]")
    if stt:
        out["stt"] = stt[1][:200]
        out["stt_after_capture_ms"] = int((stt[0] - h[0]) * 1000)
    if stt_expect:
        if not KEY:
            out["stt_check"] = "SKIPPED (no GEMINI_API_KEY)"
        else:
            # the text is on «[stt] path=… text=«…»» (the first [stt] line is often «hedge after …», which never carries it — run 50834188818)
            # 2.32.19 §102: a second opinion that replaced the text logs «[stt] final text=«…»»; that is the turn's text
            tx = first(lines, r"\[stt\] final text=«") or first(lines, r"\[stt\] path=.*text=«")
            out["transcript"] = tx[1][:200] if tx else None
            pre = f" (speech onset {out['onset_before_clip_ms']} ms BEFORE the clip started: the mic delivered something else)" if out.get("onset_before_clip_ms") else ""
            if not (tx and re.search(stt_expect, tx[1])):
                raise TextMismatch(f"{name}: transcript does not match /{stt_expect}/{pre}: {tx[1] if tx else 'no «[stt] path=… text=» line'}")
            out["stt_check"] = "ok"
    spans = rec.loud_spans()
    dev, host = dev_ms()
    off = (host - dev) / 1000 if dev else 0.0
    after_end = [s for s in spans if s[0] > h[0] + off - 0.2]
    out["velora_audio_after_capture_s"] = round(after_end[0][0] - (h[0] + off), 2) if after_end else None
    shown = all_of(lines, r"\[app\] (reply|say|speak|«)") + all_of(lines, r"§92|background line|صدای پس‌زمینه")
    out["never_silent"] = bool(after_end) or bool(shown)
    return out


def turn_dump_pull(name, clip=None):
    """2.32.43 (owner 2026-12-24 12:06, §109 on API 30): pulls EVERY file the app's SttDump saved since the last pull (the whole capture
    `*_turn_all.wav`, the part that went on `*_turn_kept.wav`, each cloud-STT request `*_stt_sent.wav`, every CAM++ input with its vector
    `*_cam.wav/.txt`, enrolment samples, the enrolled profile) into audio/stt-dump/<name>/ and clears the app's folder. The wake turn's
    `*_wake_*` files are left for stt_dump_pull. With a clip: turn_dump_check.py compares the capture with what was injected."""
    d = f"/data/data/{PKG}/files/stt-dump"
    try:
        names = [x.strip() for x in sh(f"su 0 ls {d}", quiet=True).split() if x.strip().endswith((".wav", ".txt")) and "_wake" not in x]
    except Exception as e:
        return {"verdict": [f"ls failed: {e}"]}
    if not names:
        return {"verdict": ["no dump files"]}
    dst = f"{OUT}/audio/stt-dump/{name}"
    os.makedirs(dst, exist_ok=True)
    for n in names:
        try:
            r = subprocess.run(["adb", "exec-out", "su", "0", "cat", f"{d}/{n}"], capture_output=True, timeout=60)
            open(f"{dst}/{n}", "wb").write(r.stdout)
            sh(f"su 0 rm -f {d}/{n}", quiet=True)
        except Exception as e:
            log(f"turn dump {name}: {n} not pulled: {e}")
    v = {"files": len(names)}
    alls = sorted(n for n in names if n.endswith("_turn_all.wav"))
    if clip and alls:
        src = f"{OUT}/audio/_{clip}.wav"
        if not os.path.exists(src):
            speech_end_s(clip)
        sent = sorted(n for n in names if n.endswith("_stt_sent.wav"))
        try:
            cmd = [sys.executable, os.path.join(os.path.dirname(os.path.abspath(__file__)), "turn_dump_check.py"), src, f"{dst}/{alls[-1]}"]
            if sent:
                cmd.append(f"{dst}/{sent[0]}")
            o = subprocess.run(cmd, capture_output=True, text=True, timeout=180)
            open(f"{dst}/check.json", "w", encoding="utf-8").write(o.stdout or o.stderr)
            j = json.loads(o.stdout)
            v["all"] = {k: j["all"].get(k) for k in ("capture_ms", "zero_runs", "zero_share", "run_ms_median", "period_ms_median", "corr_median",
                                                      "inner_median", "gain_median", "splice_step_samples_median", "clip_from_s", "clip_to_s")}
            v["verdict"] = j["all"]["verdict"] + (["stt: " + "; ".join(j["stt"]["verdict"])] if "stt" in j else [])
        except Exception as e:
            v["verdict"] = [f"turn_dump_check failed: {e}"]
    log(f"turn dump {name}:", json.dumps(v, ensure_ascii=False)[:500])
    return v


def stt_dump_pull(clip):
    """2.32.21: pulls the wake turn's cloud-STT WAV the app saved (SttDump, emulator kernel + debug.velora.sttdump=1 only) and compares
    it with the injected clip (stt_dump_check.py): proves or refutes the WakeLead pre-roll truncation hypothesis."""
    d = f"/data/data/{PKG}/files/stt-dump"
    names = [x.strip() for x in sh(f"su 0 ls {d}", quiet=True).split() if x.strip().endswith((".wav", ".txt"))]
    if not names:
        return {"verdict": [f"no dump saved (su ls: {sh(f'su 0 ls {d}', quiet=True).strip()[:120]})"]}
    os.makedirs(f"{OUT}/audio/stt-dump", exist_ok=True)
    for n in names:
        r = subprocess.run(["adb", "exec-out", "su", "0", "cat", f"{d}/{n}"], capture_output=True, timeout=60)
        open(f"{OUT}/audio/stt-dump/{n}", "wb").write(r.stdout)
    sh(f"su 0 rm -f {d}/*", quiet=True)
    base = sorted(n[:-len("_raw.wav")] for n in names if n.endswith("_raw.wav"))[-1]
    src = f"{OUT}/audio/_{clip}.wav"
    if not os.path.exists(src):
        speech_end_s(clip)
    try:
        o = subprocess.run([sys.executable, os.path.join(os.path.dirname(os.path.abspath(__file__)), "stt_dump_check.py"), src,
                            f"{OUT}/audio/stt-dump/{base}_raw.wav", f"{OUT}/audio/stt-dump/{base}_stt.wav"], capture_output=True, text=True, timeout=120)
        open(f"{OUT}/audio/stt-dump/{base}.check.json", "w", encoding="utf-8").write(o.stdout or o.stderr)
        j = json.loads(o.stdout)
        v = {"file": base, "raw": {k: j["raw"][k] for k in ("dump_ms", "dump_starts_at_clip_s", "pre_roll_margin_before_name_ms", "verdict")},
             "stt": {k: j["stt"][k] for k in ("dump_ms", "dump_starts_at_clip_s", "pre_roll_margin_before_name_ms", "verdict")}}
        v["envelope"] = j.get("envelope")
        v["verdict"] = ["raw: " + "; ".join(j["raw"]["verdict"]), "stt: " + "; ".join(j["stt"]["verdict"]),
                        "envelope: " + "; ".join((j.get("envelope") or {}).get("verdict", []))]
        log("stt dump:", json.dumps(v, ensure_ascii=False)[:600])
        v["ab_args"] = [f"dump_stt={OUT}/audio/stt-dump/{base}_stt.wav", f"clip_wake={src}", f"clip_cmd_no_name={OUT}/audio/_cmd_clock_owner.wav"]
        v["ab_out"] = f"{OUT}/audio/stt-dump/{base}.stt_ab.json"
        return v
    except Exception as e:
        return {"verdict": [f"dump check failed: {e}"], "file": base}


def phase_audio():
    PHASE[0] = "audio"
    audio_setup()
    # 2.32.21 (owner): the app saves the wake turn's cloud-STT WAV only on an emulator kernel AND with this debug property (SttDump)
    sh("setprop debug.velora.sttdump 1")
    log("debug.velora.sttdump =", sh("getprop debug.velora.sttdump", quiet=True).strip())
    if int(args.api) >= 35:
        # 2.32.21 (owner rule: one new approach, then SKIP with the kernel evidence and stop). Kernel 6.6 ALSA wait_for_avail times out after
        # max(100 ms, 1.1 × buffer) (commit 3ed2b549b39f); the guest virtio_snd driver caps the buffer at pcm_buffer_ms=160 when it probes
        # (sound/virtio/virtio_pcm.c virtsnd_pcm_build_hw), so the HAL multiplier 8 (applied, run 51005222657) left 150 pcm_readi EIO lines.
        # The one further approach (pcm_buffer_ms 1000 + device rebind, run 51021020729) removed every EIO (0/0) but the guest then got exact
        # digital zeros from every source while 1507 injectAudio packets were sent. API 35 audio is not judged; API 30 judges the app.
        why = ("API 35 audio not judged (owner rule 2.32.21): " + KERNEL_EIO_WHY + "; HAL multiplier 8 → 150 pcm_readi EIO (run 51005222657); "
               "virtio_snd pcm_buffer_ms 1000 + rebind → 0 EIO but exact digital zeros on every source (run 51021020729)")
        for n in ("emulator mic (gRPC injectAudio) delivers the clip into the app", "end-of-speech timing + STT «ساعت چنده؟» + reply (not silent)",
                  "§90 lock OFF: level-flat continuous speech is NOT closed as background", "§83/§90 lock OFF: music keeps listening (no voice check), never silent",
                  "§91 own-TTS echo (speaker→mic loopback): no self-interrupt, not «other voice»", "owner voice enrolled with a SYNTHETIC voice (8 sentences)",
                  "§90 lock ON: owner's level-flat continuous speech is NOT closed", "§83/§90 lock ON: music closes the capture with the background line (never silent)",
                  "§83/§90 lock ON: مداحی closes the capture with the background line", OWNER_BG_CHECK, f"wake word «{WAKE_NAME}» (synthetic voice) + command",
                  "owner lock: a different synthetic voice is not run as the owner"):
            check(n, lambda: (_ for _ in ()).throw(Skip(why)))
        return
    res = {}

    def mic_alive():
        pos, _ = start_listening()
        play("cmd_clock_owner")
        h = wait_diag(pos, r"\[turn\] capture end:", 25)
        mic_close()
        raw = logcat_since(pos)
        stop_session()
        if not h:
            hal = hal_io_errors(raw)
            if hal["read"] >= 3 and all_of(diag(raw), r"no microphone source delivered audio"):
                # run 50871764923 API 35 (and 45 such lines in 50860978009): the emulator's audio HAL (android.hardware.audio@7.1-impl.ranchu)
                # failed pcm_readi/pcm_writei with EIO before and during the injection, on every source, while API 30/34 on the same runner,
                # emulator 37.3.10 and harness had 0 — the guest sound device delivered nothing, so no app audio path can be judged here.
                AUD["hal_broken"] = hal
                raise Skip(f"untestable on this emulator image: the guest audio HAL failed {hal['read']}× pcm_readi and {hal['write']}× pcm_writei "
                           f"with «I/O error» during this capture (API 30/34: 0 in runs 50871764923, 50882550865); the app got digital silence from every source: {hal['first']}")
        assert h, "no capture end — the emulator mic did not deliver the clip"
        m = re.search(r"voiced=(\d+)ms", h[1])
        assert m and int(m.group(1)) > 300, f"capture heard no speech (gRPC injectAudio → app mic not working?): {h[1][:200]}"
        return h[1][:200]
    ms = check("emulator mic (gRPC injectAudio) delivers the clip into the app", mic_alive)
    if ms != "PASS":
        why = "emulator audio HAL failing (see the first audio check)" if ms == "SKIP" else "emulator mic (gRPC injectAudio) not working — see the first audio check"
        exc = Skip if ms == "SKIP" else AssertionError
        for n in ("wake", "eos", "§90 speech", "music", "مداحی", "§91 echo", "§92", "owner lock"):
            check(f"audio: {n}", lambda: (_ for _ in ()).throw(exc(why)))
        return

    def eos():
        try:
            r = audio_turn("eos_cmd", "cmd_clock_owner", "not-background", stt_expect=r"ساعت")
        except AssertionError as e:
            if not (emulator_dropped_clip(LAST_TURN) or emulator_mic_silent(LAST_TURN)):
                raise
            first_try = dict(LAST_TURN)
            log(f"eos: emulator lost the clip ({json.dumps(first_try, ensure_ascii=False)[:300]}) → one repeat: {e}")
            r = audio_turn("eos_cmd_repeat", "cmd_clock_owner", "not-background", stt_expect=r"ساعت")
            r["first_attempt_emulator_drop"] = first_try
        res["eos"] = r
        if r["end_of_speech_ms"] >= 2500:
            # 2.32.21 owner decision A: a late end-of-speech of a capture that ended by «silence» is end-of-speech-sensitive (check() decides)
            raise (SilenceEndMismatch if r.get("capture_end") == "silence" else AssertionError)(
                f"end of speech → capture end {r['end_of_speech_ms']}ms (> 2500)")
        assert r["never_silent"], "Velora stayed silent after the turn (§92)"
        return json.dumps(r, ensure_ascii=False)
    check("end-of-speech timing + STT «ساعت چنده؟» + reply (not silent)", eos)

    def cont(lock):
        def f():
            r = audio_turn(f"speech_flat_lock{int(lock)}", "speech_flat_owner", "not-background", timeout=45, stt_expect=r"سفر|قطار|هتل")
            res[f"speech_lock{int(lock)}"] = r
            return json.dumps(r, ensure_ascii=False)
        return f

    def music(lock, clip):
        def f():
            r = audio_turn(f"{clip}_lock{int(lock)}", clip, "background" if lock else "any", timeout=45)
            res[f"{clip}_lock{int(lock)}"] = r
            assert r["never_silent"], f"{clip}: Velora stayed silent"
            if not lock:
                assert not r["capture_end"].startswith("background audio"), "lock off: §90 has no voice check, the capture must not close on level alone (owner decision pending)"
            return json.dumps(r, ensure_ascii=False)
        return f

    def owner_bg():
        """2.32.23 §109 (phone 2026-12-22 20:16: people talking around the owner kept the capture open 16 s; 20:17 §90 threw the owner's turn
        away as background): owner command + another synthetic voice from the same moment (−9 dB) going on 8 s after the owner stopped.
        The capture must end on the OWNER's end (not the room's), keep only the owner part, and the STT must get the owner's text."""
        man = json.load(open(os.path.join(args.clips, "manifest.json"), encoding="utf-8"))["cmd_bg_other_owner"]
        r = audio_turn("owner_bg_lock1", "cmd_bg_other_owner", "any", timeout=45, stt_expect=r"ساعت")
        res["owner_bg"] = r
        lines = open(f"{OUT}/audio/{args.api}_owner_bg_lock1.diag.txt", encoding="utf-8").read()
        r["owner_track"] = (re.findall(r"owner track windows: [^\n]*", lines) or [""])[-1][:1200]
        r["owner_part"] = (re.findall(r"owner part only \(§109\): [^\n]*", lines) or [""])[-1][:160]
        r["owner_end_in_clip_s"] = man["owner_end_s"]
        if r["capture_end"] == "silence":
            # only an energy end-of-speech can end it by «silence» before the other voice stops: on API 34 that is the HAL's inserted silence
            raise SilenceEndMismatch(f"capture ended by «silence», not by the owner's end (§109): {r['line'][:200]}")
        assert r["capture_end"].startswith("owner finished"), f"capture did not end on the owner's end (§109): «{r['capture_end']}» — {r['line'][:200]} — {r['owner_track']}"
        late = r.get("capture_end_after_owner_ms")
        assert late is not None and late <= OWNER_BG_MAX_MS, f"capture ended {late} ms after the owner's last word (> {OWNER_BG_MAX_MS}; the other voice went on to the clip end)"
        assert r["owner_part"], "no «owner part only» line: the whole capture went to STT"
        assert r["never_silent"], "Velora stayed silent after the turn (§92)"
        return json.dumps(r, ensure_ascii=False)

    check("§90 lock OFF: level-flat continuous speech is NOT closed as background", cont(False))
    check("§83/§90 lock OFF: music keeps listening (no voice check), never silent", music(False, "music"))

    def wake():
        abi, bridge = EMU["abi"], EMU["bridge"]
        fx_ok, fx_v, fx_why = wake_fixture()
        log("wake fixture:", fx_v, fx_why)
        if fx_v == "MISSING":
            raise Skip(f"wake not judged: {fx_why}")
        open_settings_home()
        open_section("صدا و گوی")
        n = find_row("گوش دادن به کلمه‌ی بیدارباش")
        assert n, "wake row missing"
        pos = logcat_pos()
        if "روشن" not in label(n):
            tap(n, 1.5)
        # diag() only sees VeloraDiag lines, so a native crash is looked for in the raw logcat (run 50848120630 waited 300 s for it)
        h, nat = None, []
        end = time.time() + 240
        seen_active = 0
        while time.time() < end and not h and not nat:
            raw = logcat_since(pos)
            dl = diag(raw)
            h = first(dl, r"\[wake\] listening")
            nat = [x for x in crashes(raw) if "Fatal signal" in x]
            # run 50882550865 API 30 (x86_64 APK, Vosk loaded natively): the wake loop opens a source and drops it after 1 s of digital
            # zeros («VOICE_RECOGNITION delivered only silence for 1s (peak rms 0.0) → next source», forever) — with no injection stream the
            # emulator mic is exact zeros, a phone mic never is. Open the room-noise stream each time the loop opens a source.
            act = all_of(dl, r"\[wake\] active mic:")
            if not h and len(act) > seen_active:
                seen_active = len(act)
                try:
                    ensure_mic(fresh=True)
                except AssertionError as e:
                    log("wake: noise-bed stream not opened:", e)
            time.sleep(0.05 if not h else 0)
        if nat and not h:
            c = nat[0]
            if translator_crash(c):
                # proven twice (runs 50834188818 API 30, 50848120630 API 30+34): the APK ships only arm64/armv7 Vosk; this x86_64 image runs it
                # through the ARM→x86 translator ({bridge}), which raises SIGILL on one of its instructions. A real arm64 phone runs it natively.
                raise Skip(f"untestable on this emulator: arm64 Vosk under {bridge} (abi {abi}) → native crash in translated code; "
                           "wake word needs an arm64 device: " + c.splitlines()[0][:200])
            raise AssertionError("wake listener crashed the app natively: " + c[:600])
        assert h, "wake listener did not start within 240 s (no «[wake] listening» and no native crash)"
        go_home()
        sh("input keyevent 3")  # launcher: wake works from outside the app too
        time.sleep(3)
        # if the listener reopened its AudioRecord meanwhile (screen change), give the new one its own stream (one stream per AudioRecord)
        dl = diag(logcat_since(pos))
        if len(all_of(dl, r"\[wake\] active mic:")) > seen_active:
            p2 = logcat_pos()
            ensure_mic(fresh=True)
            wait_diag(p2, r"\[wake\] listening", 5)
        # 2.32.22 drain barrier: play the clip only once the listener's input is quiet (its latest Vosk final is «no result»). Runs 51033414792
        # and 51065926601 API 34: the listener's first finals were «یا حسین یا حسین» / «یاس یاس میشه» — the مداحی clip of the lock-ON check
        # that ended ~50 s earlier, while the harness injected only the noise bed (packet counts) ⇒ audio injected into a capture that closed
        # early stays queued in the emulator (virtio-snd) and reaches the NEXT AudioRecord; the wake clip queued behind it and its HIT came
        # 13.5 s late (> the 10 s HIT window) although the app heard «ولورا ساعت چنده؟» right.
        t_d = time.time()
        while time.time() - t_d < 45:
            fin = all_of(diag(logcat_since(pos)), r"\[wake\] final:")
            if fin and "no result" in fin[-1][1]:
                break
            time.sleep(0.7)
        log(f"wake: input drained in {time.time() - t_d:.1f}s (latest listener final: {fin[-1][1][:120] if fin else 'none'})")
        # 2.32.22 (run 51079657034 API 30): the drain kept the listener's stream open 35.9 s before the clip and the name reached the listener
        # 12.3 s after the clip start (Vosk word time + «listening»), vs 4.4 s after a 12 s-old stream in run 51065926601 — on this image the
        # injection lag grows with the stream's age (≈ 1/3 of it in both runs). API 30 runs one stream per capture (PERSIST off), so the clip
        # gets a NEW stream on the listener's AudioRecord (the old one and its backlog are dropped). Virtio-snd images keep their one stream.
        if not PERSIST:
            ensure_mic(fresh=True)
        listen = [t for t, _ in all_of(diag(logcat_since(pos)), r"\[wake\] listening")]
        rec = Recorder(f"{OUT}/audio/{args.api}_wake")
        pos = logcat_pos()
        d0 = play("wake_cmd_owner", fresh=False)  # the stream just opened (API 30) / the persistent one (virtio-snd)
        # PASS rule unchanged: HIT ≤ 10 s after the clip start. A later HIT is still waited for (≤ 30 s) only to report where the time went.
        hit = wait_diag(pos, r"\[wake\] HIT", 30)
        cap = wait_diag(pos, r"\[turn\] capture end:|\[wake\] command capture done", 25)
        # 2.32.22: wait for the app to finish the turn instead of a fixed 10 s. Run 51045586795 API 30: the harness ended the session 9.9 s
        # after the cloud text while the §102 second opinion was still inside its own deadline ⇒ «ended without any reply: stage=after-stt»
        # was the harness, not the app. Cap = the app's worst case for the captured audio (turn_wait.reply_wait_cap_s).
        am = re.search(r"command capture done: (\d+)ms", cap[1]) if cap else None
        done = wait_diag(pos, turn_wait.TURN_DONE_RE, turn_wait.reply_wait_cap_s(int(am.group(1)) if am else 0, STT_FORMULA))
        time.sleep(6 if done else 0)
        rec.stop()
        lines = diag_between(pos)
        with open(f"{OUT}/audio/{args.api}_wake.diag.txt", "w", encoding="utf-8") as f:
            f.write("\n".join(f"{t:.3f} {l}" for t, l in lines))
        mic_close()
        stop_session()
        raw_w = logcat_since(pos)
        t_end = cap[0] if cap else time.time() + AUD["off_ms"] / 1000
        late = [l for l in raw_w.splitlines() if LATE_RE in l and _ts(l) and d0 / 1000 - 0.1 <= _ts(l) <= t_end]
        LAST_TURN.clear()
        LAST_TURN.update({"hal_late_inserts": len(late), "late_first": late[0].strip()[:200] if late else ""})
        assert hit, f"wake name «{WAKE_NAME}» (synthetic voice) not detected (waited 30 s)"
        r = {"hit_after_clip_start_ms": int((hit[0] - d0 / 1000) * 1000), "hit": hit[1][:160], "hal_late_inserts": len(late)}
        vs = re.search(r"vosk name start ([\d.]+)s", cap[1]) if cap else None
        if vs and listen:
            r["delivery"] = turn_wait.wake_delivery(d0 / 1000, wake_clip.LEAD_S, listen[-1], float(vs.group(1)), hit[0])
        log("wake timing:", json.dumps(r.get("delivery") or {"delivery": "no «vosk name start» / «listening» line"}, ensure_ascii=False))
        if r["hit_after_clip_start_ms"] > 10000:
            raise AssertionError(f"wake HIT {r['hit_after_clip_start_ms']} ms after the clip start (> 10 s): {json.dumps(r.get('delivery'), ensure_ascii=False)}")
        r["stt_dump"] = stt_dump_pull("wake_cmd_owner")
        ab_args = r["stt_dump"].pop("ab_args", None) if isinstance(r.get("stt_dump"), dict) else None
        ab_out = r["stt_dump"].pop("ab_out", None) if isinstance(r.get("stt_dump"), dict) else None
        stt = first(lines, r"\[stt\] final text=«") or first(lines, r"\[stt\] path=.*text=«|second-stage")
        r["stt"] = stt[1][:200] if stt else None
        r["fixture"] = {"verdict": fx_v, "why": fx_why}
        res["wake"] = r
        if KEY and not (stt and "ساعت" in stt[1]):
            if not fx_ok:
                raise Skip(f"wake text not judged: the wake FIXTURE failed its cloud-STT pre-check ({fx_v}: {fx_why}) — the clip, not the app "
                           f"(job wake_fixture is red); wake HIT {r['hit_after_clip_start_ms']} ms after the clip start; app text: {stt[1] if stt else 'none'}")
            if args.api == "30" and ab_args:
                PENDING_AB.append((ab_out, ab_args))
            raise WakeTextMismatch(f"wake+command transcript: {stt[1] if stt else 'none'} — WAV sent to the cloud: "
                                   f"{'; '.join(r['stt_dump'].get('verdict', [])) if isinstance(r.get('stt_dump'), dict) else r.get('stt_dump')}"
                                   f" — the same clip passed the cloud-STT pre-check ({fx_v}: {fx_why})")
        spans = rec.loud_spans()
        r["velora_audio_spans"] = len(spans)
        assert spans or all_of(lines, r"greeting|reply"), "no audible answer after the wake command"
        res["wake"] = r
        return json.dumps(r, ensure_ascii=False)

    def echo():
        # Velora's own speaker output looped back into her mic (like a phone speaker): she must not stop herself
        spk = AUD["spk"]
        assert spk is not None, "no speaker tap (streamAudio) for the loopback"
        spk.loop(True)  # empty buffer; 2.32.38: constant echo delay (emu_audio.LOOP_DELAY_S), never a dropping FIFO
        AUD["loop"] = True  # the per-capture stream (ensure_mic) mixes the loopback in
        try:
            def reopen(pos, t_end):
                # Velora's reply opens a new AudioRecord (duplex mic / follow-up capture): a fresh stream carrying only the
                # speaker→mic loopback is opened on it, so her own voice really reaches her mic while she speaks
                h2 = wait_diag(pos, r"\[duplex\] mic open|\[turn\] capture start", 8, after=t_end)
                if h2:
                    AUD["loop_used"] = True
                    ensure_mic(fresh=True)
                    log("loopback stream opened on:", h2[1][:80])
                else:
                    log("no duplex/follow-up capture within 8 s after the turn: loopback not exercised")
            r = audio_turn("echo_cmd", "cmd_clock_owner", "not-background", timeout=30, after_end=reopen)
            lines = open(f"{OUT}/audio/{args.api}_echo_cmd.diag.txt", encoding="utf-8").read()
            self_stop = re.findall(r"voice stopped at|barge-in.*STOP|stopped by the user", lines)
            other = re.findall(r"other voice", lines)
            r["loopback_exercised"] = bool(AUD.pop("loop_used", False))
            r["self_stops"] = len(self_stop)
            r["§91_lines"] = len(re.findall(r"§91", lines))
            # how late the loopback reached the mic (host FIFO) and what the app's echo canceller measured — a phone echo path is < 300 ms
            r["loopback_max_backlog_ms"] = int(getattr(spk, "loop_max_backlog", 0) * 1000 / 16000)
            r["loopback_stats"] = dict(getattr(spk, "loop_stats", {}) or {})
            dl = re.findall(r"AEC delay locked at ([\d.]+) ms", lines)
            r["app_aec_delay_ms"] = dl[:3]
            res["echo"] = r
            assert not self_stop, f"Velora's own voice (loopback) stopped her: {self_stop[:3]}"
            assert not other, f"a capture with Velora's own voice was scored as another speaker: {other[:2]}"
            assert r["never_silent"], "silent turn"
            if not r["loopback_exercised"]:
                raise Info("no duplex/follow-up capture opened while Velora spoke: own-voice loopback not exercised — " + json.dumps(r, ensure_ascii=False))
            return json.dumps(r, ensure_ascii=False)
        finally:
            AUD["loop"] = False
            spk.loop(False)
    check("§91 own-TTS echo (speaker→mic loopback): no self-interrupt, not «other voice»", echo)

    def native_apk():
        """2.32.18: Vosk (wake word) and sherpa-onnx (voiceprint) are arm64-only in the delivered APK and crash under the emulator's
        ARM→x86 translator (runs 50834188818, 50848120630, 50860978009). Every check above ran on the delivered APK; the checks below
        need those libraries, so the emulator APK (same code/dex/resources/key + lib/x86_64, proven by apk_same.py in the build job)
        is installed over it with `install -r` (data kept) and the libraries run natively."""
        if not EMU["abi"].startswith("x86"):
            raise Info(f"device abi {EMU['abi']}: the delivered APK runs natively here")
        assert args.native_apk and os.path.exists(args.native_apk), "emulator APK (+lib/x86_64) missing from the build artifact"
        o = adb("install", "-r", "-g", args.native_apk, timeout=240)
        assert "Success" in o, f"install -r of the emulator APK failed: {o.strip()[-300:]}"
        v = version_name()
        if args.expect_version:
            assert v == args.expect_version, f"emulator APK versionName {v}, expected {args.expect_version}"
        abi = sh(f"dumpsys package {PKG} | grep -m1 primaryCpuAbi", quiet=True).strip()
        assert "x86_64" in abi, f"package does not run x86_64 libraries ({abi})"
        EMU["native"] = True
        launch()
        enable_a11y()
        time.sleep(2)
        assert go_home(), "main screen not reachable after the emulator APK install"
        return f"{v}, {abi}"
    nst = check("emulator APK (+lib/x86_64, same code and key) installed over the tested APK for the native-library checks", native_apk)

    def enroll():
        open_settings_home()
        open_section("حریم خصوصی و امنیت")
        pos0 = logcat_pos()
        tap(find_row("ثبت یا آزمایش صدای من"), 2.0)
        assert "VoiceEnrollActivity" in top_activity(), f"enroll page did not open ({top_activity()})"
        done = 0
        for i in range(14):
            nodes = dump()
            # run 50882550865 API 30: «ضبط» "in" matched the status line «صدایی شنیده نشد؛ دوباره «ضبط» را بزنید…», so the harness tapped
            # text and played clips with no recording open. Only the buttons start with «ضبط» / «شروع ضبط».
            b = find(nodes, "شروع ضبط", "pre") or find(nodes, "ضبط", "pre")
            if not b:
                break
            downloading = any("دانلود مدل" in (n["text"] or "") for n in nodes)
            pos = logcat_pos()
            tap(b, 0.0)
            if downloading or not os.path.exists(f"{OUT}/.cam_ready"):
                # first sample: the CAM++ model (28 MB) downloads before the AudioRecord opens
                h = wait_diag(pos, r"CAM\+\+ speaker model downloaded|CAM\+\+ download failed|دانلود", 90)
                open(f"{OUT}/.cam_ready", "w").close()
            # run 50882550865 API 30 sample #2: the harness waited 3 s for «enroll capture» (logged only when a capture ENDS) + 1.2 s, so the
            # clip started ≈ 4 s into a 5 s window → «state=NO_SPEECH voiced=0ms». The AudioRecord opens right after the tap.
            time.sleep(0.6)
            # 2.32.22 (run 51079657034 API 34): the stream stays armed only until the recording ENDS. Before, it stayed armed until a result
            # line that a NO_SPEECH recording never logs (60 s timeout): 3239 packets (65 s) went into a closed recording on the persistent
            # virtio-snd stream, the pacer then fell behind 11× (backpressure) and every later recording heard stale audio — 12 × NO_SPEECH,
            # later turns flagged replay=DUPLICATE (0.93–0.97). Same rule as audio_turn: close at «capture end», never feed a closed capture.
            clip = f"enroll{(done % 8) + 1}_owner"
            play(clip, block=False)
            ce = wait_diag(pos, r"enroll capture .*state=", speech_end_s(clip)[1] + 15)
            mic_close()  # one stream per recording (see mic_close)
            h = None
            if ce and "state=NO_SPEECH" not in ce[1]:
                h = wait_diag(pos, r"enroll sample #\d+: |too short|inconsistent|profile|enrolled", 20)
            elif ce:
                log("enroll recording heard no speech:", ce[1][:160])
            if h and re.search(r"enroll sample #\d+: ", h[1]):
                done += 1
            time.sleep(1.5)
            if find(dump(), "آزمایش", "pre") and done >= 8:
                break
        shot("enrolled")
        back()
        if done < 8:
            nat = [x for x in crashes(logcat_since(pos0)) if translator_crash(x)]
            if nat:
                raise Skip(f"untestable on this emulator: the arm64 voiceprint engine (sherpa-onnx CAM++) crashed in translated code under "
                           f"{EMU['bridge']} ({done} samples before it); needs an arm64 device: " + nat[0].splitlines()[0][:200])
        assert done >= 8, f"only {done} enrollment samples accepted"
        return f"{done} samples (synthetic voice «ganji»)"
    st = check("owner voice enrolled with a SYNTHETIC voice (8 sentences)", enroll, known_crash=translator_crash)
    try:
        turn_dump_pull("enroll")  # 2.32.43: enrolment samples, their CAM++ inputs and the profile (emulator only)
    except Exception as e:
        log("enroll dump not pulled:", e)
    if st != "PASS":
        for n in ("§90 lock ON: owner's level-flat continuous speech is NOT closed", "§83/§90 lock ON: music closes the capture with the background line (never silent)",
                  "§83/§90 lock ON: مداحی closes the capture with the background line", OWNER_BG_CHECK):
            check(n, lambda: (_ for _ in ()).throw(Skip(f"needs an enrolled synthetic owner voice (enroll: {st})")))
    if st == "PASS":
        check("§90 lock ON: owner's level-flat continuous speech is NOT closed", cont(True))
        check("§83/§90 lock ON: music closes the capture with the background line (never silent)", music(True, "music"))
        check("§83/§90 lock ON: مداحی closes the capture with the background line", music(True, "madahi"))
        check(OWNER_BG_CHECK, owner_bg)

    # the wake word runs LAST in this phase: on x86_64 images the arm64 Vosk crash-loops the app (SIGILL under the ARM translator),
    # which made every later step «main screen not reachable» in run 50848120630; the upgrade phase starts with an uninstall
    ws = check(f"wake word «{WAKE_NAME}» (synthetic voice) + command", wake, known_crash=translator_crash)

    def stranger():
        pos = logcat_pos()
        sh("input keyevent 3")
        time.sleep(2)
        play("wake_cmd_other")
        time.sleep(14)
        lines = diag_between(pos)
        with open(f"{OUT}/audio/{args.api}_stranger.diag.txt", "w", encoding="utf-8") as f:
            f.write("\n".join(f"{t:.3f} {l}" for t, l in lines))
        stop_session()
        ran = all_of(lines, r"\[app\] owner-lock: OWNER")
        ign = all_of(lines, r"ignored by owner-lock|owner-lock: (GUEST|OTHER|STRANGER)|turn ignored")
        res["stranger"] = {"owner_decisions": len(ran), "ignored": len(ign), "first": (ign or ran or [(0, "")])[0][1][:160]}
        if not all_of(lines, r"\[wake\] HIT"):
            raise Info("stranger clip did not wake (nothing to gate)")
        assert not ran, f"a synthetic stranger was accepted as the owner: {ran[0][1][:200]}"
        return json.dumps(res["stranger"], ensure_ascii=False)

    # 2.32.21 decision B: a wake SKIPped only for its text still detected the name (res["wake"]["hit"]) ⇒ the owner-lock check runs
    if st == "PASS" and (ws == "PASS" or (ws == "SKIP" and (res.get("wake") or {}).get("hit"))):
        check("owner lock: a different synthetic voice is not run as the owner", stranger)
    else:
        check("owner lock: a different synthetic voice is not run as the owner",
              lambda: (_ for _ in ()).throw(Skip(f"needs the wake word (wake: {ws}) and an enrolled synthetic owner (enroll: {st})")),
              known_crash=translator_crash)
    def wake_negative():
        """2.32.43 §141 (owner 2026-12-24 12:21 «it turns on by itself»): ~60 s of TV speech, similar-sounding words («و لورا رفت», «ولی او
        را ندیدم», «فلورا», «دلارا» …) and music played at the home screen while the wake listener runs. Must NOT wake: no greeting, no
        reply, no trusted wake (beep/orb). Informational on the emulator (the deterministic gate is Policy23243Test on the recorded Vosk
        corpus); every stage-1 hit is listed with its «WAKE …» reason line."""
        pos = logcat_pos()
        sh("input keyevent 3")
        time.sleep(2)
        if not os.path.exists(clip_path("wake_negatives")):
            raise Info("clip wake_negatives missing")
        play("wake_negatives")
        _, dur = speech_end_s("wake_negatives")
        time.sleep(dur + 12)
        lines = diag_between(pos)
        with open(f"{OUT}/audio/{args.api}_wake_negatives.diag.txt", "w", encoding="utf-8") as f:
            f.write("\n".join(f"{t:.3f} {l}" for t, l in lines))
        mic_close()
        stop_session()
        hits = all_of(lines, r"\[wake\] HIT")
        why = [l[:220] for _, l in all_of(lines, r"\[wake\] WAKE ")]
        trusted = [w for w in why if "WAKE trusted" in w]
        spoke = all_of(lines, r"\[app\] speak:|greeting|\[turn\] reply «")
        res["wake_negatives"] = {"seconds": round(dur), "stage1_hits": len(hits), "trusted": len(trusted), "answered": len(spoke), "why": why[:8]}
        msg = json.dumps(res["wake_negatives"], ensure_ascii=False)
        if spoke or trusted:
            raise Info("NEGATIVE WOKE (informational, see why): " + msg)
        return msg

    if ws == "PASS":
        check("§141 wake negatives: TV speech, similar words and music do not wake (informational)", wake_negative)
    # 2.32.22 (owner task 2): the A/B diagnostic only now — after the last app turn of this phase, API 30 only
    for ab_out, ab_args in PENDING_AB:
        try:
            ab = subprocess.run([sys.executable, os.path.join(os.path.dirname(os.path.abspath(__file__)), "stt_ab.py"), ab_out, *ab_args],
                                capture_output=True, text=True, timeout=900)
            res.setdefault("wake", {})["stt_ab"] = json.loads(ab.stdout) if ab.stdout.strip().startswith("{") else (ab.stderr or ab.stdout)[-300:]
            log("stt A/B (after the last app turn):", scrub(json.dumps(res["wake"]["stt_ab"], ensure_ascii=False))[:900])
        except Exception as e:
            log("stt A/B failed:", type(e).__name__, e)
    with open(f"{OUT}/audio_results.json", "w", encoding="utf-8") as f:
        json.dump(res, f, ensure_ascii=False, indent=1)

# ───────────────────────────── upgrade


def phase_upgrade():
    PHASE[0] = "upgrade"
    if not args.old_apk or not os.path.exists(args.old_apk):
        check("upgrade from the previous public build", lambda: (_ for _ in ()).throw(AssertionError("previous APK missing")))
        return
    adb("uninstall", PKG)
    state = {}

    def old():
        o = install(args.old_apk)
        assert "Success" in o, f"old APK install failed: {o.strip()[-200:]}"
        state["old"] = version_name()
        launch()
        assert onboarding(), "old version onboarding did not finish"
        enable_a11y()
        open_settings_home()
        open_section("حساب و هوش مصنوعی")
        set_edit_dialog("کلید Gemini", KEY or FAKE_KEY, secret=True)
        open_settings_home()
        open_section("ظاهر و شخصی‌سازی")
        set_edit_dialog("شهر هوا", "تبریز")
        tap(find_row("رنگ اصلی"), 2.0)
        n = find(dump(), "رنگ اصلی: زمردی", "pre")
        assert n, "accent «زمردی» not offered in the old version"
        tap(n, 2.5)
        back()
        r = send_chat("پیام پیش از به‌روزرسانی برای آزمون داده", want_reply=False)
        shot("old_with_data")
        return f"old {state['old']}: key, city=تبریز, accent=زمردی, chat «پیام پیش از به‌روزرسانی…»"
    if check("previous public build installed + data created", old) != "PASS":
        return

    def upgrade():
        o = adb("install", "-r", args.apk, timeout=240)
        assert "Success" in o, f"`adb install -r` over {state['old']} failed: {o.strip()[-300:]}"
        v = version_name()
        launch()
        nodes = dump()
        shot("after_upgrade")
        assert is_home(nodes), f"after upgrade the app did not open the main screen ({top_activity()}) — onboarding again?"
        return f"{state['old']} → {v} (same signing key)"
    if check("`adb install -r` new APK over the old one, launches to the main screen", upgrade) != "PASS":
        return

    def kept():
        out = []
        go_chat()
        ok = wait_for(lambda ns: any("پیش از به‌روزرسانی" in (n["text"] or "") for n in ns), 6)
        assert ok, "chat message from the old version is gone"
        out.append("chat kept")
        open_settings_home()
        open_section("ظاهر و شخصی‌سازی")
        tap(find_row("شهر هوا"), 1.2)
        ed = [n for n in dump() if n["cls"].endswith("EditText")]
        city = ed[0]["text"] if ed else ""
        back()
        assert "تبریز" in city, f"weather city not kept (field shows «{city}»)"
        out.append("city kept")
        tap(find_row("رنگ اصلی"), 2.0)
        sel = find(dump(), "رنگ اصلی: زمردی (انتخاب‌شده)")
        back()
        assert sel, "accent «زمردی» not kept"
        out.append("accent kept")
        g = sh(f"dumpsys package {PKG} | grep 'android.permission.RECORD_AUDIO: granted=true'", quiet=True)
        assert "granted=true" in g, "microphone permission lost"
        out.append("mic permission kept")
        r = send_chat("پیام بعد از به‌روزرسانی", want_reply=bool(KEY))
        assert "SettingsActivity" not in top_activity(), "API key lost: send opened settings"
        out.append("key kept (" + r + ")")
        return ", ".join(out)
    check("data and settings survive the upgrade (chat, city, accent, key, permission)", kept)


def summary():
    rows = [f"| {r['phase']} | {r['check']} | {r['status']} | {r['detail'][:180].replace('|', '/').replace(chr(10), ' ')} |" for r in RESULTS]
    cnt = {s: sum(1 for r in RESULTS if r["status"] == s) for s in ("PASS", "FAIL", "WARN", "SKIP", "INFO")}
    try:
        lc = open(LOGCAT, encoding="utf-8", errors="replace").read()
        late_n = lc.count(LATE_RE)
        eio = hal_io_errors(lc)
    except OSError:
        late_n, eio = None, {"read": None, "write": None}
    md = [f"## Emulator smoke — API {args.api} — " + ", ".join(f"{k} {v}" for k, v in cnt.items() if v),
          "", f"emulator cores={os.environ.get('EMU_CORES', '?')} · HAL «late delivering» lines (whole job): {late_n} · "
          f"HAL EIO read/write: {eio['read']}/{eio['write']}",
          "", "| phase | check | result | detail |", "|---|---|---|---|", *rows, ""]
    s = scrub("\n".join(md))
    open(f"{OUT}/summary.md", "w", encoding="utf-8").write(s)
    if os.environ.get("GITHUB_STEP_SUMMARY"):
        open(os.environ["GITHUB_STEP_SUMMARY"], "a", encoding="utf-8").write(s + "\n")
    return cnt


def main():
    phases = args.phases.split(",")
    try:
        phase_setup()
        for p, f in (("clean", phase_clean), ("nokey", phase_nokey), ("ui", phase_ui), ("audio", phase_audio), ("upgrade", phase_upgrade)):
            if p in phases:
                try:
                    f()
                except SystemExit as e:
                    log("stop:", e)
                    break
                except Exception as e:
                    PHASE[0] = p
                    RESULTS.append({"api": args.api, "phase": p, "check": "phase aborted", "status": "FAIL", "detail": scrub(traceback.format_exc()[-1500:]), "sec": 0})
                    save_results()
    finally:
        for k in ("mic", "spk"):
            try:
                AUD[k] and AUD[k].stop()
            except Exception:
                pass
        if _lc["p"]:
            time.sleep(1)
            _lc["p"].terminate()
        cnt = summary()
        # never ship the key inside an artifact
        if KEY:
            for root, _, files in os.walk(OUT):
                for fn in files:
                    if fn.endswith((".txt", ".json", ".md", ".xml")):
                        p = os.path.join(root, fn)
                        try:
                            t = open(p, encoding="utf-8", errors="replace").read()
                            if KEY in t:
                                open(p, "w", encoding="utf-8").write(t.replace(KEY, "***"))
                        except OSError:
                            pass
    sys.exit(1 if cnt["FAIL"] else 0)


if __name__ == "__main__":
    main()
