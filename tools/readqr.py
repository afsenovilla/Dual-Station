# SPDX-License-Identifier: GPL-3.0-or-later
# Reads a Dual-Station crash-report QR (screenshot or photo of the TV). Needs: pip install opencv-python-headless
# Decode a Dual-Station crash QR from an image (photo or screenshot): python3 readqr.py image
import sys, base64, zlib, cv2, numpy as np
def decode_payload(p):
    assert p.startswith("DS1:"), "not a Dual-Station QR: %r" % p[:20]
    return zlib.decompress(base64.b64decode(p[4:]), -15).decode("utf-8")
def read(path):
    img = cv2.imread(path)
    if img is None: raise SystemExit("cannot read image")
    det = cv2.QRCodeDetector()
    tries = [img]
    g = cv2.cvtColor(img, cv2.COLOR_BGR2GRAY); tries += [g, cv2.adaptiveThreshold(g,255,cv2.ADAPTIVE_THRESH_GAUSSIAN_C,cv2.THRESH_BINARY,51,5)]
    for s in (0.5, 0.75, 1.5):
        tries.append(cv2.resize(g, None, fx=s, fy=s, interpolation=cv2.INTER_AREA))
    for t in tries:
        data, pts, _ = det.detectAndDecode(t)
        if data: return data
    try:
        a = cv2.QRCodeDetectorAruco()
        for t in tries:
            data, pts, _ = a.detectAndDecode(t)
            if data: return data
    except Exception: pass
    raise SystemExit("no QR found")
if __name__ == "__main__":
    print(decode_payload(read(sys.argv[1])))
