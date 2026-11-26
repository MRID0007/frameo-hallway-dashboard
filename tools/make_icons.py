"""Small versions of the clay sprites, for the weather icons in the forecast sheet.

    python3 tools/make_icons.py            (needs Pillow; reads and writes ../assets)

The big sprites take ~100 ms each to decode on the frame, far too slow to open a sheet with, so the icons get
their own small files: ic_cloud, ic_sun, ic_ray (the ring at 0 degrees), ic_moon, ic_bolt. Like their sources they
are white, tinted in the app.
"""
import os
from PIL import Image

A = os.path.join(os.path.dirname(os.path.abspath(__file__)), '..', 'assets')

def shrink(src, dst, width):
    im = Image.open(os.path.join(A, src)).convert('RGBA')
    box = im.getbbox()
    if box and src.startswith('cw'): im = im.crop(box)                 # clouds: trim the empty margin
    h = round(im.size[1] * width / im.size[0])
    # premultiply before resampling so transparent pixels do not bleed dark fringes into the edge
    pm = im.convert('RGBa').resize((width, h), Image.LANCZOS).convert('RGBA')
    pm.save(os.path.join(A, dst), optimize=True)
    print(dst, pm.size)

shrink('cw1.png', 'ic_cloud.png', 112)
shrink('sun.png', 'ic_sun.png', 72)
shrink('ray0.png', 'ic_ray.png', 126)
shrink('moon04.png', 'ic_moon.png', 64)
shrink('bolt.png', 'ic_bolt.png', 36)
