import sys, struct, hashlib
from cryptography import x509
def certs(path):
    d = open(path,'rb').read()
    eocd = d.rfind(b'PK\x05\x06')
    cd_off = struct.unpack('<I', d[eocd+16:eocd+20])[0]
    assert d[cd_off-16:cd_off] == b'APK Sig Block 42'
    size = struct.unpack('<Q', d[cd_off-24:cd_off-16])[0]
    start = cd_off - size - 8
    p = start + 8; end = cd_off - 24
    out = {}
    while p < end:
        ln = struct.unpack('<Q', d[p:p+8])[0]; bid = struct.unpack('<I', d[p+8:p+12])[0]
        val = d[p+12:p+8+ln]; p += 8 + ln
        if bid in (0x7109871a, 0xf05368c0):
            # signers seq -> signer -> signed data -> digests, certificates
            def lp(b, o): n = struct.unpack('<I', b[o:o+4])[0]; return b[o+4:o+4+n], o+4+n
            signers, _ = lp(val, 0); signer, _ = lp(signers, 0); sd, _ = lp(signer, 0)
            digs, o = lp(sd, 0); cs, o = lp(sd, o); c, _ = lp(cs, 0)
            out['v2' if bid == 0x7109871a else 'v3'] = c
    return out
for f in sys.argv[1:]:
    for k, c in certs(f).items():
        cert = x509.load_der_x509_certificate(c)
        print(f.split('/')[-1], k, cert.subject.rfc4514_string(), 'SHA-256', hashlib.sha256(c).hexdigest())
