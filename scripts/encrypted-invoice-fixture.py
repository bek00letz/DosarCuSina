#!/usr/bin/env python3
# Writes android/app/src/androidTest/assets/encrypted-invoice.pdf for TypedPdfOnThePhoneTest:
#   python3 scripts/encrypted-invoice-fixture.py android/app/src/androidTest/assets/encrypted-invoice.pdf
"""Writes a one-page placeholder invoice encrypted with an owner password and no user password
(the PDF standard security handler, revision 2, RC4 40-bit), as many bills come."""
import hashlib, sys
PAD = bytes.fromhex("28BF4E5E4E758A4164004E56FFFA01082E2E00B6D0683E802F0CA9FE6453697A")
def rc4(key, data):
    s = list(range(256)); j = 0
    for i in range(256):
        j = (j + s[i] + key[i % len(key)]) % 256; s[i], s[j] = s[j], s[i]
    i = j = 0; out = bytearray()
    for b in data:
        i = (i + 1) % 256; j = (j + s[i]) % 256; s[i], s[j] = s[j], s[i]
        out.append(b ^ s[(s[i] + s[j]) % 256])
    return bytes(out)
owner = (b"owner-placeholder" + PAD)[:32]
user = PAD
O = rc4(hashlib.md5(owner).digest()[:5], user)
P = -44
ID = bytes.fromhex("0123456789abcdef0123456789abcdef")
key = hashlib.md5(user + O + P.to_bytes(4, "little", signed=True) + ID).digest()[:5]
U = rc4(key, PAD)
def objkey(n): return hashlib.md5(key + n.to_bytes(3, "little") + (0).to_bytes(2, "little")).digest()[:10]
lines = ["ENGIE Romania S.A.", "Factura seria AB nr. 123456", "Total de plata: 245,80 lei"]
stream = "BT\n/F1 12 Tf\n40 760 Td\n" + "".join(("0 -24 Td\n" if i else "") + f"({l}) Tj\n" for i, l in enumerate(lines)) + "ET"
enc = rc4(objkey(5), stream.encode())
objs = [
    b"<< /Type /Catalog /Pages 2 0 R >>",
    b"<< /Type /Pages /Kids [3 0 R] /Count 1 >>",
    b"<< /Type /Page /Parent 2 0 R /MediaBox [0 0 595 842] /Resources << /Font << /F1 4 0 R >> >> /Contents 5 0 R >>",
    b"<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding /WinAnsiEncoding >>",
    b"<< /Length %d >>\nstream\n" % len(enc) + enc + b"\nendstream",
    b"<< /Filter /Standard /V 1 /R 2 /O <" + O.hex().encode() + b"> /U <" + U.hex().encode() + b"> /P %d >>" % P,
]
out = bytearray(b"%PDF-1.4\n"); offs = []
for n, body in enumerate(objs, 1):
    offs.append(len(out)); out += b"%d 0 obj\n" % n + body + b"\nendobj\n"
x = len(out)
out += b"xref\n0 %d\n0000000000 65535 f \n" % (len(objs) + 1) + b"".join(b"%010d 00000 n \n" % o for o in offs)
out += b"trailer\n<< /Size %d /Root 1 0 R /Encrypt 6 0 R /ID [<%s><%s>] >>\nstartxref\n%d\n%%%%EOF\n" % (len(objs) + 1, ID.hex().encode(), ID.hex().encode(), x)
open(sys.argv[1], "wb").write(out)
