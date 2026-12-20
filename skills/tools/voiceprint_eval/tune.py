import pickle, sys, numpy as np, itertools
data = pickle.load(open(sys.argv[1], 'rb')) if sys.argv[1].endswith('.pkl') and not sys.argv[1].startswith('v_') else None
if data is None:
    import glob
    data = {f[2:-4]: pickle.load(open(f, 'rb')) for f in glob.glob('v_*.pkl')}
spks = sorted(data)
def n(v): return v / (np.linalg.norm(v) + 1e-9)
def fused(v, E, W=0.7):
    c = n(np.mean([n(e) for e in E], axis=0)); return W * float(np.dot(n(v), c)) + (1 - W) * max(float(np.dot(n(v), n(e))) for e in E)
def loo(E): return np.array([fused(E[i], E[:i] + E[i + 1:]) for i in range(len(E))])
prof = {}
for s in spks:
    d = data[s]; E = [x[0] for x in d['enr'][:4] + d['enr_n'][:4] if x[0] is not None]
    g = loo(E); prof[s] = (E, g.mean(), max(g.std(), 0.04))
# precompute scores
sc = {}
for s in spks:
    E = prof[s][0]
    for L in [1.0, 1.5, 2.5, 4.0]:
        for cond in ['clean', 'noisy']:
            gen = [fused(v, E) for v, f in data[s]['tests'][(L, cond)] if v is not None]
            imp = [fused(v, E) for o in spks if o != s for v, f in data[o]['tests'][(L, cond)][:3] if v is not None]
            sc[(s, L, cond)] = (gen, imp)
def evaluate(amin, amax, K, margin, Ls=(1.5, 2.5, 4.0), conds=('clean', 'noisy')):
    out = {}
    for L in Ls:
        for cond in conds:
            fr = []; fa = []; grey_g = []; rej_i = []
            for s in spks:
                E, mu, sd = prof[s]; acc = min(max(mu - K * sd, amin), amax); rej = acc - margin
                gen, imp = sc[(s, L, cond)]
                fr += [x < acc for x in gen]; fa += [x >= acc for x in imp]
                grey_g += [rej <= x < acc for x in gen]; rej_i += [x >= rej for x in imp]
            out[(L, cond)] = (np.mean(fr), np.mean(fa), np.mean(grey_g), np.mean(rej_i))
    return out
for args in [tuple(map(float, a.split(','))) for a in sys.argv[2:]]:
    r = evaluate(*args)
    print(args, ' '.join(f"{L}{c[0]}:FRR{v[0]*100:.0f}/FAR{v[1]*100:.1f}/notRej_i{v[3]*100:.0f}" for (L, c), v in r.items()))
print("LOO mu mean %.2f sd mean %.2f" % (np.mean([p[1] for p in prof.values()]), np.mean([p[2] for p in prof.values()])))
