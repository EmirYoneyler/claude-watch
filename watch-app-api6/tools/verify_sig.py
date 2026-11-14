#!/usr/bin/env python3
"""
Saat paketinin (.hap) içindeki .bin imzasını doğrular.

hmlwsdk'nin ECDSA imzası (jsrsasign) ara sıra geçersiz çıkıyor; saat o zaman kurulumda
"30. Failed to verify signature" diyor. Bu betik imzayı openssl ile kontrol eder:
  1. CMS imzası leaf sertifikayla doğrulanıyor mu
  2. İmzalanan özet, paketin 4096'lık dilimli SHA-256'sıyla aynı mı
Geçersizse 1 ile çıkar (iş akışı yeniden imzalar).
"""
import hashlib
import struct
import subprocess
import sys
import tempfile
import zipfile


def sliced_sha256(b):
    return hashlib.sha256(b"".join(hashlib.sha256(b[i:i + 4096]).digest() for i in range(0, len(b), 4096))).digest()


def main(path):
    z = zipfile.ZipFile(path)
    name = next(n for n in z.namelist() if n.endswith(".bin"))
    d = z.read(name)
    # unsigned bin: 0xBE | bundle | (name, path, u64 size, data)...
    i = 1
    l = struct.unpack(">I", d[i:i + 4])[0]
    i += 4 + l
    while True:
        l = struct.unpack(">I", d[i:i + 4])[0]
        if l > 300:
            break
        j = i + 4 + l
        m = struct.unpack(">I", d[j:j + 4])[0]
        j += 4 + m
        sz = struct.unpack(">Q", d[j:j + 8])[0]
        j += 8
        if sz > len(d):
            break
        i = j + sz
    p7len = struct.unpack(">H", d[i + 2:i + 4])[0]
    signed = d[:i + 16 + p7len]
    cms = d[i + 16 + p7len:-32]
    with tempfile.TemporaryDirectory() as t:
        open(f"{t}/s.cms", "wb").write(cms)
        r = subprocess.run(["openssl", "cms", "-verify", "-inform", "DER", "-in", f"{t}/s.cms",
                            "-noverify", "-binary", "-out", f"{t}/ec"], capture_output=True, text=True)
        if r.returncode != 0:
            print("İMZA GEÇERSİZ:", r.stderr.strip().splitlines()[-1] if r.stderr.strip() else r.returncode)
            return 1
        ec = open(f"{t}/ec", "rb").read()
    if ec[16:] != sliced_sha256(signed):
        print("İMZA GEÇERSİZ: özet paketle uyuşmuyor")
        return 1
    print(f"imza geçerli ({name}, {len(d)} bayt)")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1]))
