#!/usr/bin/env python3
"""Telefondaki güncelleme kurulamazsa yedek yol: en yeni APK'yı GitHub sürümünden indirip USB ile kurar.

Önkoşul: `gh` (giriş yapılmış) ve `adb` kurulu; telefonda USB hata ayıklama açık, kablo takılı.
Kullanım:  python laptop-runner/adb_kur.py            # en yeni sürümü kurar (-r: veri korunur)
           python laptop-runner/adb_kur.py --dry-run  # yalnızca komutları yazar
Kablolu kurulumun doğrulamadan muaf olup olmadığı KESİN DEĞİL: resmi Android Developer yardım sayfasından kontrol et.
"""
import subprocess, sys, tempfile, os

REPO = "EmirYoneyler/claude-watch"


def main() -> int:
    dry = "--dry-run" in sys.argv
    tmp = tempfile.mkdtemp(prefix="claude-watch-apk-")
    dl = ["gh", "release", "download", "--repo", REPO, "--pattern", "*.apk", "--dir", tmp]
    apk = os.path.join(tmp, "claude-watch.apk")
    inst = ["adb", "install", "-r", apk]
    print("Komutlar:", " ".join(dl), "&&", " ".join(inst))
    if dry:
        return 0
    for cmd in (dl, inst):
        r = subprocess.run(cmd)
        if r.returncode != 0:
            print("Hata:", " ".join(cmd))
            return r.returncode
    return 0


if __name__ == "__main__":
    sys.exit(main())
