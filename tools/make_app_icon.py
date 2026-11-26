"""The app's launcher icon: the poster's clay sun on its pink field.

    python3 tools/make_app_icon.py        (needs Pillow and numpy; reads ../assets, writes ../res/mipmap-*)
"""
import os, colorsys
import numpy as np
from PIL import Image, ImageDraw

HERE = os.path.dirname(os.path.abspath(__file__))
A = os.path.join(HERE, '..', 'assets')
FIELD, DISC = (0xF2, 0x56, 0x7C), (0xFF, 0xE9, 0x4A)

def shade(c, depth=0.30, shift=20.0):                 # the same shadow colour the app computes (Skin.shade) for a saturated colour
    h, s, v = colorsys.rgb_to_hsv(*[x / 255.0 for x in c]); hd = h * 360.0
    target = 18.0 if (hd < 90 or hd >= 300) else 236.0
    d = ((target - hd + 540) % 360) - 180
    hd = (hd + max(-shift, min(shift, d))) % 360
    return tuple(int(x * 255 + .5) for x in colorsys.hsv_to_rgb(hd / 360.0, min(1.0, s * 1.08 + 0.06), v * (1 - depth)))

def ramp(im, lit, sh, ls=0.50, lh=0.95):              # Skin.ramp: sprite shading ls -> shadow colour, lh -> lit colour
    a = np.asarray(im.convert('RGBA')).astype(np.float32) / 255.0
    out = np.empty_like(a); out[..., 3] = a[..., 3]
    for ch in range(3):
        g = (lit[ch] - sh[ch]) / (lh - ls)
        out[..., ch] = np.clip(a[..., 0] * g + sh[ch] - ls * g, 0, 255) / 255.0
    return Image.fromarray((out * 255 + 0.5).astype(np.uint8), 'RGBA')

S = 864                                               # drawn large, then reduced
icon = Image.new('RGBA', (S, S), (0, 0, 0, 0))
ImageDraw.Draw(icon).rounded_rectangle((0, 0, S - 1, S - 1), radius=int(S * 0.225), fill=FIELD + (255,))
ball = 0.235 * S                                      # the ball's radius
for name, half in (('ray0.png', 1.86), ('sun.png', 1.06)):
    w = int(round(2 * ball * half))
    spr = ramp(Image.open(os.path.join(A, name)), DISC, shade(DISC)).resize((w, w), Image.LANCZOS)
    icon.alpha_composite(spr, ((S - w) // 2, (S - w) // 2))
for dpi, px in (('mdpi', 48), ('hdpi', 72), ('xhdpi', 96), ('xxhdpi', 144), ('xxxhdpi', 192)):
    d = os.path.join(HERE, '..', 'res', 'mipmap-' + dpi); os.makedirs(d, exist_ok=True)
    icon.convert('RGBa').resize((px, px), Image.LANCZOS).convert('RGBA').save(os.path.join(d, 'ic_launcher.png'), optimize=True)
    print(dpi, px)
