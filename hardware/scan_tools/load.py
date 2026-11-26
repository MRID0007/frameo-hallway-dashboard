"""Shared loader for the scan raster (binary PPM written by ImageMagick). Run with python3 -I."""
import numpy as np

MM_PER_PX = 25.4 / 300.0          # embedded image is 2480 x 3508 px on an A4 page = 300 dpi


def load(path):
    with open(path, "rb") as f:
        data = f.read()
    # P6\n<w> <h>\n<max>\n
    parts = data.split(b"\n", 3)
    assert parts[0] == b"P6", parts[0]
    w, h = [int(v) for v in parts[1].split()]
    assert int(parts[2]) == 255
    img = np.frombuffer(parts[3], dtype=np.uint8, count=w * h * 3).reshape(h, w, 3)
    return img


def gray(img):
    return img.astype(np.float32).mean(axis=2)
