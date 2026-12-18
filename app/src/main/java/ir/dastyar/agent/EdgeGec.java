package ir.dastyar.agent;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;

/** Sec-MS-GEC v2 token for Microsoft Edge read-aloud TTS (port of edge-tts drm.py). */
public final class EdgeGec {
    private static final long M = 0xFFFFFFFFL;
    private static final String TOKEN = "6A5AA1D4EAFF4E9FB37E23D68491D6F4";
    private static final long[] INIT = {0x6A09E667L,0xBB67AE85L,0x3C6EF372L,0xA54FF53AL,0x510E527FL,0x9B05688CL,0x1F83D9ABL,0x5BE0CD19L};
    private static final long[] STATE = {0xFD9FBEA2L,0x91243CE7L,0xBE499094L,0xCD2E1E0AL,0x6C006F49L,0x04BD35ABL,0xFEB0A7E4L,0x03EFFBD2L};
    private static final long[] SCHED = {0xEB24BF9EL,0x1558691FL,0xA0C09EE2L,0x0CFA32BAL,0xA622EE8CL,0xD1DD9491L,0xC0DD25A0L,0xF9E70AB6L,0xF0C31573L,0x7058CE4EL,0x7188E606L,0x00E5AB33L,0xD258B060L,0x72766564L};
    private static final long[] K = {
        0x428A2F98L,0x71374491L,0xB5C0FBCFL,0xE9B5DBA5L,0x3956C25BL,0x59F111F1L,0x923F82A4L,0xAB1C5ED5L,
        0xD807AA98L,0x12835B01L,0x243185BEL,0x550C7DC3L,0x72BE5D74L,0x80DEB1FEL,0x9BDC06A7L,0xC19BF174L,
        0xE49B69C1L,0xEFBE4786L,0x0FC19DC6L,0x240CA1CCL,0x2DE92C6FL,0x4A7484AAL,0x5CB0A9DCL,0x76F988DAL,
        0x983E5152L,0xA831C66DL,0xB00327C8L,0xBF597FC7L,0xC6E00BF3L,0xD5A79147L,0x06CA6351L,0x14292967L,
        0x27B70A85L,0x2E1B2138L,0x4D2C6DFCL,0x53380D13L,0x650A7354L,0x766A0ABBL,0x81C2C92EL,0x92722C85L,
        0xA2BFE8A1L,0xA81A664BL,0xC24B8B70L,0xC76C51A3L,0xD192E819L,0xD6990624L,0xF40E3585L,0x106AA070L,
        0x19A4C116L,0x1E376C08L,0x2748774CL,0x34B0BCB5L,0x391C0CB3L,0x4ED8AA4AL,0x5B9CCA4FL,0x682E6FF3L,
        0x748F82EEL,0x78A5636FL,0x84C87814L,0x8CC70208L,0x90BEFFFAL,0xA4506CEBL,0xBEF9A3F7L,0xC67178F2L};
    private static final long ADJ = 0xC9DC06A7L;
    private static final long[] KB = new long[64];
    static { for (int i = 0; i < 64; i++) KB[i] = K[i]; KB[14] = ADJ; }
    private static final long S0ADJ = 0x059C0B80L, S1ADJ = 0x000B92C0L;
    private static final long[][] CS = {
        {0xE82E91B1L,0xB32700D0L},{0x44DE24C6L,0x88DFF51DL},{0x3BEB65BCL,0x29514038L},{0xC89C5933L,0xB328CBDFL},
        {0x8D1EC211L,0xD405B4D5L},{0x314EF5D5L,0x26E55F3CL},{0xE92491B1L,0x607801C6L},{0xF0A5B9D5L,0x82B2C1FBL},
        {0x06064CF3L,0xFA51A3DAL},{0xDA79FA60L,0x207CC464L},{0xBED20560L,0x3C3C74F3L},{0x89F9C9F8L,0xD2D14B61L},
        {0x35FA38C6L,0xBB04A2C1L},{0xCB49E3C6L,0xC5626167L}};
    private static final long CSF = 0x82893933L, CSA0 = 0xF2F90B1AL, CSA1 = 0x0B1A0000L;

    private static long rol16(long v) { v &= M; return ((v << 16) | (v >>> 16)) & M; }
    private static long sig0(long v) { return ((v >>> 7) ^ (v << 25) ^ (v >>> 18) ^ (v << 14) ^ (v >>> 3)) & M; }
    private static long sig1(long v) { return ((v >>> 17) ^ (v << 15) ^ (v >>> 19) ^ (v << 13) ^ (v >>> 10)) & M; }
    private static long rot(long x) { return (x & M) | ((x & M) << 32); }
    private static long bigS1(long e) { long r = rot(e); return (r >>> 6) ^ (r >>> 11) ^ (r >>> 25); }
    private static long bigS0(long a) { long r = rot(a); return (r >>> 2) ^ (r >>> 13) ^ (r >>> 22); }

    // plain round-by-round version (equivalent to the unrolled Python)
    private static long[] rounds(long[] st, long[] w, int first) {
        long a=st[0],b=st[1],c=st[2],d=st[3],e=st[4],f=st[5],g=st[6],h=st[7];
        long[] k = first == 14 ? KB : K;
        for (int i = first; i < 64; i++) {
            long t1 = h + bigS1(e) + (g ^ (e & (f ^ g))) + k[i] + w[i];
            long t2 = bigS0(a) + ((a & b) | (c & (a | b)));
            h = g; g = f; f = e; e = (d + t1) & M; d = c; c = b; b = a; a = (t1 + t2) & M;
        }
        return new long[]{a,b,c,d,e,f,g,h};
    }

    private static void expand(long[] w, int from) {
        for (int i = from; i < 64; i++) {
            long x = w[i-2], y = w[i-15];
            long s1 = (x >>> 17) ^ (x << 15) ^ (x >>> 19) ^ (x << 13) ^ (x >>> 10);
            long s0 = (y >>> 7) ^ (y << 25) ^ (y >>> 18) ^ (y << 14) ^ (y >>> 3);
            w[i] = (s1 + w[i-7] + s0 + w[i-16]) & M;
        }
    }

    private static long be(byte[] d, int off, int n) { long v = 0; for (int i = 0; i < n; i++) v = (v << 8) | (d[off+i] & 0xFF); return v; }

    private static long[] init(byte[] d7) {
        long[] w = new long[64];
        w[14] = be(d7, 0, 3); w[15] = be(d7, 3, 4);
        for (int i = 16; i < 30; i++) {
            long v = SCHED[i-16];
            if (i - 2 >= 14) v += (i == 16) ? (sig1(w[i-2]) ^ S1ADJ) : sig1(w[i-2]);
            if (i - 7 >= 14) v += w[i-7];
            if (i - 15 >= 14) v += (i == 29) ? (sig0(w[i-15]) ^ S0ADJ) : sig0(w[i-15]);
            w[i] = v & M;
        }
        w[30] = (sig1(w[28]) + w[23] + sig0(w[15]) + w[14] + ADJ - K[14]) & M;
        expand(w, 31);
        long[] r = rounds(STATE, w, 14);
        long[] out = new long[8];
        for (int i = 0; i < 8; i++) out[i] = (INIT[i] + r[i]) & M;
        return out;
    }

    private static byte[] sha(byte[] data) {
        int length = 57 + data.length;
        int zeros = Math.floorMod(55 - length, 64);
        int restLen = data.length - 7;
        byte[] p = new byte[restLen + 1 + zeros + 8];
        System.arraycopy(data, 7, p, 0, restLen);
        p[restLen] = (byte) 0x80;
        long bits = (long) length * 8;
        for (int i = 0; i < 8; i++) p[p.length - 1 - i] = (byte) (bits >>> (8 * i));
        byte[] d7 = new byte[7]; System.arraycopy(data, 0, d7, 0, 7);
        long[] st = init(d7);
        for (int off = 0; off < p.length; off += 64) {
            long[] w = new long[64];
            for (int i = 0; i < 16; i++) w[i] = be(p, off + 4*i, 4);
            expand(w, 16);
            long[] r = rounds(st, w, 0);
            for (int i = 0; i < 8; i++) st[i] = (st[i] + r[i]) & M;
        }
        byte[] out = new byte[32];
        for (int i = 0; i < 8; i++) for (int j = 0; j < 4; j++) out[4*i+j] = (byte) (st[i] >>> (24 - 8*j));
        return out;
    }

    private static long le(byte[] d, int off) { return (d[off]&0xFFL) | (d[off+1]&0xFFL)<<8 | (d[off+2]&0xFFL)<<16 | (d[off+3]&0xFFL)<<24; }

    private static long[] cs64(byte[] data, byte[] digest) {
        long ka = le(digest, 0) | 1, kb = le(digest, 4) | 1;
        long[] fac = {(ka * CSF) & M, (kb * CSF) & M};
        java.util.ArrayList<Long> terms = new java.util.ArrayList<>(), offs = new java.util.ArrayList<>();
        for (int i = 0; i < CS.length; i++) { terms.add((CS[i][0] * fac[i % 2]) & M); offs.add(CS[i][1]); }
        byte[] d = new byte[data.length + 1]; System.arraycopy(data, 0, d, 1, data.length);
        int padded = d.length + Math.floorMod(-d.length, 4);
        byte[] pd = new byte[padded]; System.arraycopy(d, 0, pd, 0, d.length);
        int nw = padded / 4; int nwe = nw % 2 == 1 ? nw + 1 : nw;
        for (int i = 0; i < nwe; i++) {
            long word = i < nw ? le(pd, 4*i) : 0;
            long term = word * (i % 2 == 0 ? ka : kb);
            long off = rol16(word) * (i % 2 == 0 ? 0xEF0569FBL : 0xC31713DBL);
            if (i == 0) { term += CSA0 * fac[0]; off += CSA1; }
            terms.add(term & M); offs.add(off & M);
        }
        long swapAcc = 0, swapLast = 0, state = 0, acc = 0;
        for (int i = 0; i < terms.size(); i += 2) {
            long x = terms.get(i), y = terms.get(i+1);
            long t = rol16((offs.get(i) + x) & M);
            long q = (t * 0x76F50F34L) & M;
            swapAcc += (rol16(q) * 0xC3EFEA97L + q) & M;
            t = rol16((offs.get(i+1) + y) & M);
            q = (t * 0x1881CE3CL) & M;
            swapLast = (rol16(q) * 0x35BD1EC9L + q) & M;
            swapAcc = (swapAcc + swapLast) & M;
            state = (state * ka + x) & M;
            state = (rol16(state) * 0xCF98B111L) & M;
            state = (rol16(state) * 0x87085B9FL) & M;
            state = (rol16(state) * 0x12CEB96DL) & M;
            state = (rol16(state) * 0x257E1D83L) & M;
            acc += state;
            t = (state * kb + y) & M;
            t = (rol16(t) * 0xA27416F5L) & M;
            t = (rol16(t) * 0xD38396FFL) & M;
            state = (rol16((rol16(t) * 0x7C932B89L) & M) * 0xBFA49F69L) & M;
            acc = (acc + state) & M;
        }
        return new long[]{swapLast ^ state, swapAcc ^ acc};
    }

    private static String hex(byte[] b) { StringBuilder s = new StringBuilder(); for (byte x : b) s.append(String.format(java.util.Locale.US, "%02X", x & 0xFF)); return s.toString(); }

    public static String token(double unixSeconds) {
        double t = unixSeconds + 11644473600.0;
        t -= t % 300;
        t *= 1e9 / 100;
        String ticks = new BigDecimal(t).setScale(0, java.math.RoundingMode.HALF_EVEN).toPlainString();
        byte[] data = (ticks + TOKEN).getBytes(StandardCharsets.US_ASCII);
        byte[] dg = sha(data);
        long[] c = cs64(data, dg);
        byte[] cb = new byte[8];
        for (int i = 0; i < 4; i++) { cb[i] = (byte) (c[0] >>> (8*i)); cb[4+i] = (byte) (c[1] >>> (8*i)); }
        return hex(cb) + "-" + hex(dg);
    }

    public static String token() { return token(System.currentTimeMillis() / 1000.0); }

    public static void main(String[] a) { System.out.println(token(Double.parseDouble(a[0]))); }
}
