# negative + positive wake corpus (synthetic piper voices, same voices as CI)
import wave, io, os, numpy as np
from piper import PiperVoice
from scipy.signal import resample_poly
R=16000; OUT="/workspace/work/wakeneg/clips"; os.makedirs(OUT,exist_ok=True)
V={n:PiperVoice.load(f"/tmp/piper/fa_IR-{n}-medium.onnx") for n in ["amir","gyro","ganji"]}
def tts(v,t):
    b=io.BytesIO()
    with wave.open(b,"wb") as w: V[v].synthesize_wav(t,w)
    b.seek(0)
    with wave.open(b) as w: sr=w.getframerate(); x=np.frombuffer(w.readframes(w.getnframes()),np.int16).astype(np.float32)/32768
    x=resample_poly(x,R//1000,sr//1000) if sr%1000==0 else resample_poly(x,160,int(sr/100))
    return x/(np.abs(x).max()+1e-9)*0.6
def sil(s): return np.zeros(int(R*s),np.float32)
def save(n,x):
    x=np.clip(x,-1,1)
    with wave.open(f"{OUT}/{n}.wav","wb") as w: w.setnchannels(1); w.setsampwidth(2); w.setframerate(R); w.writeframes((x*32767).astype(np.int16).tobytes())
TV=["سلام و وقت بخیر خدمت شما بینندگان عزیز، در ادامه‌ی برنامه به اخبار ورزشی می‌پردازیم",
"تیم ملی فوتبال امشب در ورزشگاه آزادی به مصاف حریف قدرتمند خود می‌رود و مربی تیم از آمادگی کامل بازیکنان خبر داد",
"به گزارش خبرنگار ما، قیمت طلا و سکه امروز در بازار تهران با کاهش جزئی روبه‌رو شد",
"هواشناسی برای فردا در بیشتر نقاط کشور آسمانی صاف تا کمی ابری پیش‌بینی کرده است",
"خب بچه‌ها امروز می‌خوایم یه غذای خوشمزه درست کنیم، اول پیاز رو خرد می‌کنیم و توی روغن تفت می‌دیم",
"ببین من بهت گفتم که دیروز رفتم بازار ولی هیچی پیدا نکردم، تو چی کار کردی",
"این سریال واقعاً قشنگه، قسمت آخرش رو دیدی؟ ولی آخرش خیلی ناراحت کننده بود",
"مجری برنامه گفت که مهمان امشب ما یکی از بازیگران مشهور سینمای ایران است",
"لطفاً کمربندهای خود را ببندید، تا چند دقیقه‌ی دیگر در فرودگاه مهرآباد به زمین می‌نشینیم",
"او را دیدم که داشت از خیابان رد می‌شد، ولی اون منو ندید"]
SIM=["لورا امروز دیر اومد سر کار","فلورا گل خیلی قشنگیه","ولی او را ندیدم","ول کن دیگه حوصله ندارم","بلور شکست","دلارا کجاست","ولو شدم روی مبل","ولرم بخور سرده","اورا هم بیاد","ولوله‌ای به پا شد","و لورا رفت","والا نمی‌دونم","ویولا بزن","کولر رو روشن کن","ولایت","ولور","ولوی","سلام لیلا","ولادیمیر اومد","ورا"]
k=0
for i,t in enumerate(TV):
    for v in ["amir","gyro","ganji"]:
        save(f"neg_tv_{i}_{v}", np.concatenate([sil(0.5),tts(v,t),sil(0.6)])); k+=1
for i,t in enumerate(SIM):
    for v in ["amir","gyro","ganji"]:
        save(f"neg_sim_{i}_{v}", np.concatenate([sil(0.5),tts(v,t),sil(0.8)])); k+=1
POS=[("ولورا",None),("ولورا","ساعت چنده؟"),("ولورا","آهنگ بذار"),("ولورا","هوای فردا چطوره؟")]
for i,(n,c) in enumerate(POS):
    for v in ["amir","gyro","ganji"]:
        x=[sil(0.6),tts(v,n)]
        if c: x+= [sil(0.25),tts(v,c)]
        save(f"pos_{i}_{v}", np.concatenate(x+[sil(1.5)])); k+=1
print(k,"clips")
