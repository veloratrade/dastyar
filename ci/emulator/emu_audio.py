#!/usr/bin/env python3
"""
Emulator microphone / speaker over the emulator's own gRPC audio forwarder (2.32.18).

Why not PulseAudio: in runs 50817615628 and 50823868427 the headless emulator logged «Could not init `pa' audio driver» /
«Failed to initialize PA context» on API 30/34/35 and every AudioRecord source in the app delivered digital silence
(«VOICE_RECOGNITION delivered only silence for 1s», «no microphone source delivered audio»). The gRPC
EmulatorController service needs no host audio stack:

  injectAudio(stream AudioPacket) → Empty     host → guest microphone
  streamAudio(AudioFormat) → stream AudioPacket  guest output → host

Rules learned from the emulator's behaviour (auto-mobile docs, emulator 37.x):
  * opening injectAudio while the guest has NO open AudioRecord can crash the emulator → `Mic.start()` is only called
    while the app is recording (after «[turn] capture start» / «[wake] listening»), and the stream is kept for the
    whole run (one injection per emulator process; a second concurrent one is FAILED_PRECONDITION);
  * MODE_UNSPECIFIED (blocking: the emulator takes packets at the rate the guest asks for frames; ≈ 300 ms internal buffer),
    still paced here at 20 ms per packet. MODE_REAL_TIME («experimental: incoming data may overwrite existing data if the client
    does not control timing properly», emulator_controller.proto) lost most of each clip on API 35 in run 50860978009 (guest HAL:
    «pcm_readi was late delivering frames, inserting 16000 us of silence»; 200 of ≈ 900 ms speech heard). The old reason for
    real-time mode (a backlog between captures) is gone: there is one stream per capture now (smoke.py mic_close / ensure_mic);
    EMU_AUDIO_MODE=realtime brings the old mode back for comparison;
  * 20 ms packets, only the first carries the AudioFormat; ≤ 48 kHz.

Messages are encoded by hand (three tiny protobuf messages), so only `grpcio` is needed (apt python3-grpcio).
Only synthetic clips are ever injected (ci/emulator/clips, piper voices); nothing is recorded except Velora's own output.
"""
import glob, os, queue, struct, threading, time, wave, random

import grpc

RATE = 16000
FRAME = 320  # 20 ms
# audio queued ahead of the guest when a stream re-arms (virtio-snd, unchanged since 2.32.20) / when a fresh stream opens (2.32.38). The
# fresh one is larger: API 30's zero runs repeat every ≈ 62 ms, so one guest tick can ask for ≈ 62 ms + one 20 ms packet of slack. Both stay
# below the emulator's ≈ 300 ms queue (MODE_UNSPECIFIED blocks, never overwrites).
CUSHION_S = 0.1
FRESH_CUSHION_S = 0.15
SVC = "/android.emulation.control.EmulatorController/"


# ───────────── protobuf (hand-written)

def _varint(n):
    out = b""
    while True:
        b = n & 0x7F
        n >>= 7
        if n:
            out += bytes([b | 0x80])
        else:
            return out + bytes([b])


def _fmt(rate=RATE, realtime=False):
    # samplingRate=1 (uint64), channels=2 (Mono=0 → omitted), format=3 (AUD_FMT_S16=1), mode=4 (MODE_REAL_TIME=1 for the mic)
    return b"\x08" + _varint(rate) + b"\x18\x01" + (b"\x20\x01" if realtime else b"")


REALTIME = os.environ.get("EMU_AUDIO_MODE", "") == "realtime"


def _packet(pcm, with_format):
    body = b""
    if with_format:
        f = _fmt(realtime=REALTIME)
        body += b"\x0a" + _varint(len(f)) + f
    body += b"\x10" + _varint(int(time.time() * 1e6))
    body += b"\x1a" + _varint(len(pcm)) + pcm
    return body


def _read_varint(b, i):
    n = s = 0
    while True:
        c = b[i]; i += 1
        n |= (c & 0x7F) << s; s += 7
        if not c & 0x80:
            return n, i


def _packet_audio(b):
    """AudioPacket → (timestamp_us, pcm bytes)"""
    i, ts, pcm = 0, 0, b""
    while i < len(b):
        key, i = _read_varint(b, i)
        f, wt = key >> 3, key & 7
        if wt == 0:
            v, i = _read_varint(b, i)
            if f == 2:
                ts = v
        elif wt == 2:
            ln, i = _read_varint(b, i)
            if f == 3:
                pcm = b[i:i + ln]
            i += ln
        else:
            break
    return ts, pcm


# ───────────── endpoint discovery

def endpoint():
    """(address, metadata) of the running emulator's gRPC endpoint, from its pid_*.ini (grpc.port / grpc.token)"""
    dirs = [os.environ.get("XDG_RUNTIME_DIR", ""), f"/tmp/android-{os.environ.get('USER', 'runner')}", "/tmp",
            os.path.expanduser("~/.android"), os.path.expanduser("~/Library/Caches/TemporaryItems")]
    files = []
    for d in dirs:
        if d:
            files += glob.glob(os.path.join(d, "avd", "running", "pid_*.ini"))
    port, token = os.environ.get("EMU_GRPC_PORT", ""), ""
    for p in sorted(files, key=os.path.getmtime, reverse=True):
        kv = {}
        for line in open(p, errors="replace"):
            if "=" in line:
                k, v = line.strip().split("=", 1)
                kv[k.strip()] = v.strip()
        if kv.get("grpc.port"):
            port = kv["grpc.port"]
            token = kv.get("grpc.token", "")
            break
    if not port:
        raise RuntimeError(f"no emulator gRPC endpoint (ini files: {files})")
    md = [("authorization", f"Bearer {token}")] if token else []
    return f"localhost:{port}", md, files


def _load(path):
    """mono 16 kHz s16 samples of a clip (sox converts flac → wav once)"""
    wav = path
    if not path.endswith(".wav"):
        wav = "/tmp/" + os.path.basename(path).rsplit(".", 1)[0] + ".16k.wav"
        if not os.path.exists(wav):
            import subprocess
            subprocess.run(["sox", path, "-r", str(RATE), "-c", "1", "-b", "16", wav], check=True, capture_output=True)
    with wave.open(wav) as w:
        assert w.getframerate() == RATE and w.getnchannels() == 1 and w.getsampwidth() == 2, wav
        return list(struct.unpack(f"<{w.getnframes()}h", w.readframes(w.getnframes())))


class Mic:
    """one long-lived injectAudio stream: a quiet room-noise bed, clips mixed on top, optional speaker→mic loopback"""

    def __init__(self, log=print, noise_sigma=30):
        self.log = log
        self.addr, self.md, self.ini = endpoint()
        self.ch = grpc.insecure_channel(self.addr)
        self.q = queue.Queue()
        self.cur = None           # [samples, pos, done_event, started_cb]
        self.loop = None          # Speaker providing loopback samples, or None
        self.loop_gain = 0.7
        self.rnd = random.Random(7)
        self.sigma = noise_sigma
        self.sent = 0
        self.resets = 0           # times the pacer fell > 200 ms behind (diagnostic only)
        self.err = None
        self.call = None
        self.alive = False
        # 2.32.20: a persistent stream (virtio-snd images, see smoke.py PERSIST) produces packets only while «armed» (the app is
        # capturing); disarmed it sends nothing, so no stale backlog piles up in the emulator's 300 ms queue / the HTTP/2 window
        self.armed = threading.Event()
        self.armed.set()
        self.arms = 0

    def arm(self):
        """start producing again (the app opened a capture): a 100 ms cushion first, then real time"""
        if not self.armed.is_set():
            self.arms += 1
            self.armed.set()

    def disarm(self):
        """stop producing (the capture ended): the queued clip and the loopback are dropped, the stream stays open"""
        self.armed.clear()
        cur, self.cur = self.cur, None
        if cur is not None:
            cur[2].set()
        self.loop = None
        while True:
            try:
                self.q.get_nowait()[2].set()
            except queue.Empty:
                break

    def _gen(self):
        first = True
        # 2.32.38: a fresh stream starts with a cushion too. Hypothesis (emulator source audio/audio_forwarder.c fwd_run_in: each guest tick
        # takes min(elapsed, queued) and drops the rest of the elapsed time): API 30 records ≈ 24 % zero runs of ≈ 15 ms (wake STT dumps,
        # 63–65 runs / 0.91–0.95 s in 3.9–4.0 s; API 34: 1) and long clips arrive ≈ 1.35× stretched. REFUTED by run 51375181717: with this
        # cushion the API 30 wake dump still had 64 zero runs / 0.94 s. Kept (harmless, < the ≈ 300 ms queue); the API 30 damage is open
        # (next suspects: 4 emulator cores on the 4-vCPU runner starving the host audio threads — API 34 runs 3 cores — or the Intel HDA
        # forwarder's tick pattern).
        t_next = time.monotonic() - FRESH_CUSHION_S
        while self.alive:
            if not self.armed.is_set():
                self.armed.wait(0.05)
                if self.armed.is_set():
                    t_next = time.monotonic() - CUSHION_S  # cushion: the emulator takes min(elapsed, queued) per tick
                continue
            t_next += FRAME / RATE
            d = t_next - time.monotonic()
            if d > 0:
                time.sleep(d)
            elif d < -0.2:
                t_next = time.monotonic()  # fell behind (loaded runner): do not burst
                self.resets += 1
            if self.cur is None:
                try:
                    self.cur = self.q.get_nowait()
                except queue.Empty:
                    pass
            frame = [int(self.rnd.gauss(0, self.sigma)) for _ in range(FRAME)]
            cur = self.cur  # local copy: disarm() may clear self.cur from another thread
            if cur is not None:
                s, pos, ev, cb = cur
                if pos == 0 and cb:
                    cb()
                chunk = s[pos:pos + FRAME]
                for i, v in enumerate(chunk):
                    frame[i] += v
                pos += FRAME
                if pos >= len(s):
                    ev.set()
                    self.cur = None
                else:
                    cur[1] = pos
            loop = self.loop
            if loop is not None:
                lb = loop.take(FRAME, t_next)
                for i, v in enumerate(lb):
                    frame[i] += int(v * self.loop_gain)
            pcm = struct.pack(f"<{FRAME}h", *[max(-32768, min(32767, v)) for v in frame])
            yield _packet(pcm, first)
            first = False
            self.sent += 1

    def start(self):
        """call ONLY while the guest has an AudioRecord open (the app is capturing)"""
        if self.alive:
            return
        self.alive = True
        fn = self.ch.stream_unary(SVC + "injectAudio", request_serializer=lambda b: b, response_deserializer=lambda b: b)
        self.call = fn.future(self._gen(), metadata=self.md)

        def watch(f):
            try:
                f.result()
            except Exception as e:  # CANCELLED at stop is normal
                self.err = f"{type(e).__name__}: {getattr(e, 'code', lambda: '')()} {getattr(e, 'details', lambda: '')()}"
            self.alive = False
        self.call.add_done_callback(watch)
        time.sleep(0.25)
        if self.err:
            raise RuntimeError(f"injectAudio refused: {self.err}")
        self.log(f"emulator mic: injectAudio open on {self.addr} (token={'yes' if self.md else 'no'}, mode={'REAL_TIME' if REALTIME else 'UNSPECIFIED'}), {self.sent} packets so far")

    def play(self, path, block=True, on_start=None):
        """queues a clip; returns a threading.Event set when its last packet was handed to the emulator"""
        ev = threading.Event()
        self.q.put([_load(path), 0, ev, on_start])
        if block:
            s = len(_load(path)) / RATE
            ev.wait(s + 15)
        return ev

    def stop(self):
        self.alive = False
        if self.call:
            self.call.cancel()


# 2.32.38: the speaker→mic loopback is a CONSTANT echo path, like a phone's. Until 2.32.37 it was a FIFO capped at 150 ms («newest wins»):
# it was full before the mic stream opened and every streamAudio burst over the cap dropped samples, so the echo delay jumped during each
# reply (runs 51325102015 API 30 «resyncs=3, delay=0.0ms», 51342840628 API 34 «AEC delay locked at 205.2 ms … filter shifted», both
# loopback_max_backlog 150 ms) and Velora's own NLMS echo canceller never converged (ERLE 0.0 dB) before her barge-in VAD fired.
# Now every speaker sample gets an absolute index from its arrival time (a gap in streamAudio = zeros, a burst = contiguous), and the
# mic reads the sample that played LOOP_DELAY_S earlier, contiguously; only a consumer jump > LOOP_RESYNC_S (pacer reset) re-aligns it.
LOOP_DELAY_S = 0.05
LOOP_RESYNC_S = 0.04
LOOP_GAP_S = 0.05   # a chunk later than this behind the previous one's end is a pause in Velora's output (filled with zeros)
LOOP_MAX_S = 0.15  # kept for older callers (no longer a drop cap)


class Speaker:
    """streamAudio: what the emulator plays (Velora's voice, earcons), with host arrival times, for «never silent» checks and loopback"""

    def __init__(self, log=print):
        self.log = log
        self.addr, self.md, _ = endpoint()
        self.ch = grpc.insecure_channel(self.addr)
        self.chunks = []     # (host_time_s_at_arrival, samples)
        self.lock = threading.Lock()
        self.call = None
        self.err = None
        self.loop_on = False
        self._loop_reset()

    def _loop_reset(self):
        self.lb = []            # loopback samples; lb[0] has absolute index lb_base
        self.lb_base = 0
        self.lb_anchor = None   # monotonic time of absolute index 0
        self.lb_read = None     # next absolute index the mic takes
        self.loop_max_backlog = 0
        self.loop_stats = {"underrun_samples": 0, "gap_zeros": 0, "resyncs": 0, "taken": 0}

    def start(self):
        fn = self.ch.unary_stream(SVC + "streamAudio", request_serializer=lambda b: b, response_deserializer=lambda b: b)
        self.call = fn(_fmt(), metadata=self.md)

        def run():
            try:
                for b in self.call:
                    _, pcm = _packet_audio(b)
                    n = len(pcm) // 2
                    if not n:
                        continue
                    s = struct.unpack(f"<{n}h", pcm[:n * 2])
                    t_mono = time.monotonic()
                    with self.lock:
                        self.chunks.append((time.time() - n / RATE, s))
                        if self.loop_on:
                            self._loop_put(t_mono - n / RATE, s)
            except Exception as e:
                self.err = f"{type(e).__name__}: {getattr(e, 'details', lambda: '')()}"
        threading.Thread(target=run, daemon=True).start()
        return self

    def loop(self, on):
        """starts/stops the loopback with an empty buffer (no stale output is ever looped)"""
        with self.lock:
            self._loop_reset()
            self.loop_on = on

    def _loop_put(self, t_start, s):
        """(lock held) places a streamAudio chunk at the absolute index of its play time: a gap becomes zeros, a burst stays contiguous"""
        if self.lb_anchor is None:
            self.lb_anchor = t_start
        end = self.lb_base + len(self.lb)
        idx = int(round((t_start - self.lb_anchor) * RATE))
        if idx - end > LOOP_GAP_S * RATE:
            self.lb.extend([0] * (idx - end))
            self.loop_stats["gap_zeros"] += idx - end
        self.lb.extend(s)
        # keep ≤ 2 s behind the reader (or behind the end before the mic opened)
        keep_from = (self.lb_read if self.lb_read is not None else self.lb_base + len(self.lb)) - 2 * RATE
        if keep_from > self.lb_base:
            del self.lb[:keep_from - self.lb_base]
            self.lb_base = keep_from

    def take(self, n, t=None):
        """n loopback samples for the mic frame scheduled at monotonic time [t] (default now): what played LOOP_DELAY_S before it,
        contiguous with the previous frame"""
        if t is None:
            t = time.monotonic()
        with self.lock:
            if self.lb_anchor is None:
                return []
            want = int(round((t - LOOP_DELAY_S - self.lb_anchor) * RATE))
            if self.lb_read is None or abs(want - self.lb_read) > LOOP_RESYNC_S * RATE:
                if self.lb_read is not None:
                    self.loop_stats["resyncs"] += 1
                self.lb_read = want
            r0 = self.lb_read
            self.lb_read += n
            end = self.lb_base + len(self.lb)
            self.loop_max_backlog = max(self.loop_max_backlog, end - r0)
            out = []
            for i in range(r0, r0 + n):
                j = i - self.lb_base
                out.append(self.lb[j] if 0 <= j < len(self.lb) else 0)
            miss = max(0, (r0 + n) - max(end, r0))
            self.loop_stats["underrun_samples"] += min(n, miss)
            self.loop_stats["taken"] += n
            return out

    def loudness_spans(self, since_host, thr=400):
        """[(start, end)] host seconds where the output RMS (100 ms) exceeds thr"""
        with self.lock:
            ch = [c for c in self.chunks if c[0] + len(c[1]) / RATE >= since_host]
        spans, cur = [], None
        for t0, s in ch:
            for i in range(0, len(s), 1600):
                w = s[i:i + 1600]
                if not w:
                    continue
                e = (sum(v * v for v in w[::4]) / max(1, len(w[::4]))) ** 0.5
                t = t0 + i / RATE
                if e > thr:
                    cur = [t, t + len(w) / RATE] if cur is None else [cur[0], t + len(w) / RATE]
                elif cur:
                    spans.append(cur); cur = None
        if cur:
            spans.append(cur)
        return spans

    def stop(self):
        if self.call:
            self.call.cancel()
