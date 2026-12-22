import wave, numpy as np, io, sys, os
from piper import PiperVoice
from scipy.signal import resample_poly, fftconvolve
OUT=sys.argv[1]; os.makedirs(OUT, exist_ok=True)
R=16000
OWN="ganji"; OTH="amir"
voices={n:PiperVoice.load(f"/tmp/piper/fa_IR-{n}-medium.onnx") for n in ["amir","gyro","ganji"]}
def tts(v,text):
    buf=io.BytesIO()
    with wave.open(buf,"wb") as w: voices[v].synthesize_wav(text,w)
    buf.seek(0)
    with wave.open(buf) as w: sr=w.getframerate(); x=np.frombuffer(w.readframes(w.getnframes()),np.int16).astype(np.float32)/32768
    from math import gcd
    g=gcd(R,sr); x=resample_poly(x,R//g,sr//g)
    # trim
    a=np.abs(x); idx=np.where(a>0.02)[0]; x=x[max(0,idx[0]-800):idx[-1]+800]
    return x/ (np.max(np.abs(x))+1e-9)*0.6
def sil(s): return np.zeros(int(R*s),np.float32)
def save(name,x):
    x=np.clip(x,-1,1); 
    with wave.open(f"{OUT}/{name}.wav","wb") as w:
        w.setnchannels(1); w.setsampwidth(2); w.setframerate(R); w.writeframes((x*32767).astype(np.int16).tobytes())
    print(name, round(len(x)/R,2),"s")
save("wake_owner", np.concatenate([sil(1.0),tts(OWN,"ولورا"),sil(2.0)]))
save("wake_cmd_owner", np.concatenate([sil(1.0),tts(OWN,"ولورا"),sil(0.25),tts(OWN,"ساعت چنده؟"),sil(3.0)]))
save("cmd_clock_owner", np.concatenate([sil(0.6),tts(OWN,"ساعت چنده؟"),sil(3.0)]))
save("yes_owner", np.concatenate([sil(0.4),tts(OWN,"آره"),sil(2.5)]))
# continuous fluent speech, ~14 s, no pauses > 120 ms
parts=["امروز می‌خواستم درباره‌ی برنامه‌ی سفر آخر هفته با تو صحبت کنم","اول باید بلیت قطار را بگیریم و بعد هتل را رزرو کنیم","بعد از آن فهرست خرید را کامل می‌کنیم و ساعت حرکت را به همه خبر می‌دهیم","اگر هوا خوب باشد شب دوم را هم کنار دریا می‌مانیم و برمی‌گردیم"]
x=np.concatenate(sum([[tts(OWN,p),sil(0.08)] for p in parts],[]))
save("speech_long_owner", np.concatenate([sil(0.6),x,sil(3.0)]))
# synthetic music: chords + bass + drums, 16 s, level-flat
t=np.arange(int(R*16))/R; m=np.zeros_like(t)
prog=[(220,277.2,329.6),(196,246.9,293.7),(174.6,220,261.6),(196,246.9,293.7)]
for i,ch in enumerate(prog*2):
    s=slice(int(i*2*R),int((i+1)*2*R)); tt=t[s]
    for f in ch: m[s]+=0.12*np.sin(2*np.pi*f*tt)+0.04*np.sin(4*np.pi*f*tt)
    m[s]+=0.2*np.sin(2*np.pi*ch[0]/2*tt)
beat=np.zeros_like(t)
for k in range(int(16*2)):
    i0=int(k*0.5*R); n=int(0.12*R); e=np.exp(-np.arange(n)/(0.03*R))
    beat[i0:i0+n]+=0.5*e*np.sin(2*np.pi*60*np.arange(n)/R)
    if k%2: beat[i0:i0+n]+=0.15*e*np.random.RandomState(k).randn(n)
mel=np.zeros_like(t)
notes=[440,494,523,587,523,494,440,392]
for k in range(32):
    i0=int(k*0.5*R); n=int(0.5*R); env=np.minimum(1,np.arange(n)/400)*np.exp(-np.arange(n)/(0.4*R))
    mel[i0:i0+n]+=0.18*env*np.sin(2*np.pi*notes[k%8]*np.arange(n)/R)
mus=m+beat+mel; mus=mus/np.max(np.abs(mus))*0.6
save("music", np.concatenate([sil(0.6),mus,sil(2.0)]))
# madahi-like: chanted voice (gyro, stretched by repetition) + steady chest-beat rhythm + reverb, level-flat
ch=np.concatenate([tts("gyro","یا حسین، یا حسین، ای شهید کربلا") for _ in range(4)])
rev=np.exp(-np.arange(int(0.6*R))/(0.15*R))*np.random.RandomState(1).randn(int(0.6*R))*0.08; rev[0]=1
ch=fftconvolve(ch,rev)[:len(ch)]
L=len(ch); bt=np.zeros(L)
for k in range(int(L/R/0.75)):
    i0=int(k*0.75*R); n=min(int(0.15*R),L-i0); e=np.exp(-np.arange(n)/(0.04*R))
    bt[i0:i0+n]+=0.7*e*np.sin(2*np.pi*80*np.arange(n)/R)
tt=np.arange(L)/R; drone=0.22*(np.sin(2*np.pi*110*tt)+0.5*np.sin(2*np.pi*165*tt)+0.3*np.sin(2*np.pi*220*tt))
mad=ch/np.max(np.abs(ch))*0.5+bt+drone; mad=mad/np.max(np.abs(mad))*0.6
save("madahi", np.concatenate([sil(0.6),mad[:R*16],sil(2.0)]))
# level-flat continuous speech (phone AGC / close mic): fluent speech whose level detector says "background-like" (§83) — §90 must keep listening
def flat(x):
    fr=160; n=len(x)//fr; e=np.sqrt(np.convolve((x[:n*fr].reshape(n,fr)**2).mean(1),np.ones(8)/8,'same'))+1e-3
    g=np.repeat(0.12/np.maximum(e,0.004),fr); y=x[:n*fr]*np.minimum(g,30); return np.clip(y,-0.7,0.7)
save("speech_flat_owner", np.concatenate([sil(0.6),flat(x),sil(3.0)]))
save("speech_flat_other", np.concatenate([sil(0.6),flat(np.concatenate(sum([[tts(OTH,p),sil(0.08)] for p in parts],[]))),sil(3.0)]))
save("wake_cmd_other", np.concatenate([sil(1.0),tts(OTH,"ولورا"),sil(0.25),tts(OTH,"ساعت چنده؟"),sil(3.0)]))
enr=["ولورا، امروز هوا چطوره و چی بپوشم؟","ولورا، یه آهنگ آروم و شاد برام پخش کن","ولورا، فردا ساعت هفت صبح بیدارم کن","ولورا، به مامان زنگ بزن و بگو دیرتر میام","ولورا، یه تایمر ده دقیقه‌ای برام بذار","ولورا، آخرین پیام‌هام رو برام بخون","ولورا، چراغ‌قوه‌ی گوشی رو روشن کن","ولورا، صدای آهنگ رو یه کم کمتر کن"]
for i,s in enumerate(enr): save(f"enroll{i+1}_owner", np.concatenate([sil(0.8),tts(OWN,s),sil(2.5)]))
# 2.32.23 §109: the owner's command with ANOTHER voice talking in the room from the same moment (−9 dB) and going on 8 s after the owner
# stopped (phone 2026-12-22 20:16: end-of-speech never fired while people around the owner kept talking). manifest.json records where the
# owner's speech ends, so the harness can time the capture end against it.
cmd_o=tts(OWN,"لطفاً ساعت رو بهم بگو، ساعت چنده؟")
oth_run=np.concatenate(sum([[tts(OTH,p),sil(0.08)] for p in parts],[]))
L=int(R*(0.6+len(cmd_o)/R+8.0)); mix=np.zeros(L,np.float32)
mix[int(0.6*R):int(0.6*R)+len(cmd_o)]+=cmd_o
o=oth_run[:L-int(0.6*R)]*0.35; mix[int(0.6*R):int(0.6*R)+len(o)]+=o
save("cmd_bg_other_owner", np.concatenate([mix,sil(1.0)]))
print("cmd_bg_other_owner owner_end_s", round(0.6+len(cmd_o)/R,2))
# room noise bed (≈ −55 dBFS), played under everything so the VAD has a real floor
save("noise_bed", np.random.RandomState(7).randn(R*60).astype(np.float32)*0.0018)
