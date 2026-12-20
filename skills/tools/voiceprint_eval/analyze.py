import pickle, glob, sys, numpy as np, itertools
prefix = sys.argv[1]  # 'v_' (per speaker files) or a single file
if prefix.endswith('.pkl'):
    data = pickle.load(open(prefix, 'rb'))
else:
    data = {f[len(prefix):-4]: pickle.load(open(f, 'rb')) for f in glob.glob(prefix + '*.pkl')}
spks = sorted(data)
def n(v): return v / (np.linalg.norm(v) + 1e-9)
def cos(a, b): return float(np.dot(n(a), n(b)))

# ---- old method (2.27-2.31)
def old_profile(E): return E
def old_score(v, E):
    s = sorted([cos(v, e) for e in E], reverse=True); return (s[0] + s[1]) / 2
def old_thr(E):
    pw = [cos(a, b) for a, b in itertools.combinations(E, 2)]
    acc = min(max(np.mean(pw) - 0.12, 0.45), 0.62)
    rej = max(min(acc - 0.12, min(pw) - 0.15), 0.10)
    return acc, rej

# ---- new method (2.32)
W = 0.7
def new_score(v, E):
    c = n(np.mean([n(e) for e in E], axis=0))
    return W * cos(v, c) + (1 - W) * max(cos(v, e) for e in E)
def new_thr(E, k=1.0):
    g = []
    for i in range(len(E)):
        rest = E[:i] + E[i + 1:]; g.append(new_score(E[i], rest))
    g = np.array(g); mu, sd = g.mean(), max(g.std(), 0.04)
    acc = min(max(mu - 2.0 * sd, ACC_MIN), ACC_MAX)
    rej = max(acc - REJ_GAP, 0.05)
    return acc, rej, mu, sd
ACC_MIN, ACC_MAX, REJ_GAP = float(sys.argv[2]), float(sys.argv[3]), float(sys.argv[4])

def ok(x): return x[0] is not None
res = {}
lengths = [1.0, 1.5, 2.5, 4.0]
for method in ['old', 'new']:
    for L in lengths:
        for cond in ['clean', 'noisy']:
            gen = []; imp = []; acc_g = []; acc_i = []
            for s in spks:
                d = data[s]
                if method == 'old':
                    E = [d['enr'][0][0], d['enr_n'][0][0], d['enr'][1][0], d['enr_n'][1][0]]
                    if any(e is None for e in E): continue
                    acc, rej = old_thr(E); sc = old_score
                else:
                    E = [x[0] for x in d['enr'][:4] + d['enr_n'][:4] if x[0] is not None]
                    acc, rej, mu, sd = new_thr(E); sc = new_score
                for v, f in d['tests'][(L, cond)]:
                    if v is None: continue
                    x = sc(v, E); gen.append(x); acc_g.append((x >= acc, x < rej))
                for o in spks:
                    if o == s: continue
                    for v, f in data[o]['tests'][(L, cond)][:3]:
                        if v is None: continue
                        x = sc(v, E); imp.append(x); acc_i.append((x >= acc, x < rej))
            gen = np.array(gen); imp = np.array(imp)
            # EER
            ts = np.linspace(-0.2, 1, 600); best = (1, 0)
            for t in ts:
                frr = np.mean(gen < t); far = np.mean(imp >= t)
                if abs(frr - far) < best[0]: best = (abs(frr - far), (frr + far) / 2, t)
            frr_acc = 1 - np.mean([a for a, r in acc_g]); far_acc = np.mean([a for a, r in acc_i])
            gray_g = np.mean([(not a) and (not r) for a, r in acc_g]); gray_i = np.mean([(not a) and (not r) for a, r in acc_i])
            print(f"{method} L={L} {cond:5s} gen={gen.mean():.2f}±{gen.std():.2f} imp={imp.mean():.2f}±{imp.std():.2f} EER={best[1]*100:4.1f}%@{best[2]:.2f} | "
                  f"FRR(acc)={frr_acc*100:4.1f}% FAR(acc)={far_acc*100:4.1f}% grey g={gray_g*100:4.1f}% i={gray_i*100:4.1f}%")
# enrollment stats
pw_old = []; thr_new = []
for s in spks:
    d = data[s]
    E = [x[0] for x in d['enr'][:4] + d['enr_n'][:4] if x[0] is not None]
    a, r, mu, sd = new_thr(E); thr_new.append((a, mu, sd))
    E4 = [x for x in [d["enr"][0][0], d["enr_n"][0][0], d["enr"][1][0], d["enr_n"][1][0]] if x is not None]
    pw_old.append(np.mean([cos(a, b) for a, b in itertools.combinations(E4, 2)]))
print("old pairwise mean per owner: %.2f (min %.2f)" % (np.mean(pw_old), np.min(pw_old)))
t = np.array(thr_new); print("new acc thr mean %.2f [%.2f..%.2f], LOO genuine mu %.2f sd %.2f" % (t[:, 0].mean(), t[:, 0].min(), t[:, 0].max(), t[:, 1].mean(), t[:, 2].mean()))
