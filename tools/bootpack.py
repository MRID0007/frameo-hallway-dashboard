"""The boot splash, part two: everything the frame shows between power-on and the dashboard.

    python3 -I tools/bootpack.py            (after tools/bootsplash.py, not in the public copy has made its renders in tools/boot/render/)

From power-on the frame shows, in order:
  1. the first-stage logo (U-Boot, then the kernel): the dark panel colour with four small pips, one lit
        -> tools/boot/out/logo.bmp   (800 x 1280, 8-bit run-length BMP, turned as the panel is mounted;
                                       written into the `resource` partition by tools/bootinstall.sh)
  2. the boot animation, played by Android while it starts: the pips give way to the station at night, a city
     train runs in and waits, and the pips, now riding above it, fill over and over
        -> tools/boot/out/bootanimation.zip   (goes to /data/local/bootanimation.zip; the frame's player prefers
                                                that to the maker's logo in /system, which is left alone)
  3. Android's own placeholder while the app starts: the same picture, the train waiting (the app's window background)
        -> res/drawable-nodpi/boot_window.jpg
  4. the app, which opens on the very same picture and lets the train leave for the city as the dashboard appears
        -> assets/boot_bg.jpg boot_train.png boot_front.png boot.json   (BootSplash.java)

How the frames are made: one render of the precinct without a train, one of the train alone, and a mask of what
stands in front of the track (roofs, the far viaduct), so the train can be slid along the line in two dimensions and
still pass behind things. The app does exactly the same with the three pictures, which is why the hand-over shows.

What the frame's boot player can do was measured on it (2026-11-25): JPEG frames are accepted and stretched to the
screen; it manages about 16 a second at 960 x 600 and 10 at full size; a part marked "play to the end" crawls at one
frame a second once Android has finished starting, so the ending cannot live in the boot animation: the app plays it.
"""
import sys, os, io, json, math, struct, zipfile, site
sys.path.append(site.getusersitepackages())
import numpy as np
from PIL import Image, ImageDraw

HERE = os.path.dirname(os.path.abspath(__file__))
REN = os.path.join(HERE, 'boot', 'render'); OUT = os.path.join(HERE, 'boot', 'out'); ASSETS = os.path.join(HERE, '..', 'assets')
os.makedirs(OUT, exist_ok=True)
INFO = json.load(open(os.path.join(REN, 'splash.json')))
W, H = INFO['size']; SS = INFO['ss']; PX, PY = INFO['per_m']
PANEL = (0x12, 0x12, 0x15); INK = (0xF2, 0xF2, 0xF4); GO = (0x35, 0xD0, 0x7F)          # the app's panel, ink and "go" green (Skin, StationView)
DIM = tuple(round(PANEL[i] + (INK[i] - PANEL[i]) * 0.20) for i in range(3))
FPS = 12
SCREEN = (1280, 800)

# ---------------------------------------------------------------- the three layers, at render size
def rgba(name): return np.asarray(Image.open(os.path.join(REN, name)).convert('RGBA'), dtype=np.float32) / 255.0
bg = rgba('bg.png'); hold = rgba('hold.png'); ghost = rgba('ghost.png'); train = rgba('train.png')
panel = np.array(PANEL, np.float32) / 255.0
BG = bg[..., :3] * bg[..., 3:] + panel * (1.0 - bg[..., 3:])                              # the precinct on the panel colour
S = ghost[..., 3]; V = np.clip(bg[..., 3] - hold[..., 3], 0.0, 1.0)                       # where a train could be; how much of it would show
OCC = np.where(S > 0.03, np.clip(1.0 - V / np.maximum(S, 1e-3), 0.0, 1.0), 0.0)          # how much of a train there is hidden
TP = train[..., :3] * train[..., 3:]; TA = train[..., 3]                                  # the train, premultiplied, standing at the platform
ys, xs = np.nonzero(TA > 0.004); TB = (max(0, xs.min() - 4), max(0, ys.min() - 4), min(W * SS, xs.max() + 5), min(H * SS, ys.max() + 5))

def shifted(arr, dx, dy):
    """The array moved by whole pixels, empty where nothing comes in."""
    out = np.zeros_like(arr); h, w = arr.shape[:2]
    x0, x1 = max(0, dx), min(w, w + dx); y0, y1 = max(0, dy), min(h, h + dy)
    if x1 > x0 and y1 > y0: out[y0:y1, x0:x1] = arr[y0 - dy:y1 - dy, x0 - dx:x1 - dx]
    return out

def scene(metres, blur=0.0):
    """The picture with the train `metres` short of its stopping place (positive: still out toward the suburbs).
    `blur` is how far it moves while the shutter is open, in metres, smeared along the line."""
    n = max(1, min(9, int(abs(blur) * math.hypot(PX, PY) * SS / 3.0) + 1))
    tp = np.zeros_like(TP); ta = np.zeros_like(TA)
    for k in range(n):
        m = metres + (blur * (k / (n - 1) - 0.5) if n > 1 else 0.0)
        dx, dy = int(round(m * PX * SS)), int(round(m * PY * SS))
        tp += shifted(TP, dx, dy); ta += shifted(TA, dx, dy)
    tp /= n; ta /= n
    vis = (1.0 - OCC)
    return BG * (1.0 - (ta * vis)[..., None]) + tp * vis[..., None]

def small(arr):
    im = Image.fromarray((np.clip(arr, 0, 1) * 255.0 + 0.5).astype(np.uint8), 'RGB')
    return im.resize((W, H), Image.LANCZOS)

# ---------------------------------------------------------------- the pips (the app's load meter, used here as "still loading")
PIP_W, PIP_H, PIP_GAP = 9.0, 19.5, 5.25                 # in picture pixels: 12 x 26 with 7 between on the screen
def pips(im, cx, cy, lit, alpha=1.0, pill=0.0):
    """Four pips centred on (cx, cy), `lit` of them green; `pill` > 0 draws the dark pill behind them at that opacity."""
    k = 4; big = Image.new('RGBA', (im.width * k, im.height * k), (0, 0, 0, 0)); d = ImageDraw.Draw(big)
    tw = 4 * PIP_W + 3 * PIP_GAP
    if pill > 0:
        pw, ph = tw + 26.0, PIP_H + 15.0
        d.rounded_rectangle([(cx - pw / 2) * k, (cy - ph / 2) * k, (cx + pw / 2) * k, (cy + ph / 2) * k], radius=ph / 2 * k, fill=PANEL + (int(255 * 0.94 * pill),))
    for i in range(4):
        x0 = cx - tw / 2 + i * (PIP_W + PIP_GAP)
        d.rounded_rectangle([x0 * k, (cy - PIP_H / 2) * k, (x0 + PIP_W) * k, (cy + PIP_H / 2) * k], radius=PIP_W * 0.4 * k,
                            fill=(GO if i < lit else DIM) + (int(255 * alpha),))
    out = im.convert('RGBA'); out.alpha_composite(big.resize(im.size, Image.LANCZOS)); return out.convert('RGB')

PILL_AT = (INFO['tail_roof'][0] - 46.0, INFO['tail_roof'][1] - 54.0)       # above the last carriages, clear of the roof line
def mix(a, b, t): return Image.blend(a, b, max(0.0, min(1.0, t)))
blank = Image.new('RGB', (W, H), PANEL)
first = pips(blank, W / 2, H / 2, 1)                                       # what the first-stage logo shows, so the two meet

# ---------------------------------------------------------------- the frames
T_HOLD, T_FADE, T_ARRIVE, T_PILL = 5, 10, 86, 6                            # frames: logo held; scene fades up; train runs in; pill appears
RUN = 80.0 + (max((W + 26 - (INFO['nose'][0] + 80.0 * PX)) / PX, 0.0))      # metres to run: from nose just off the picture to standing
def away(t): return RUN * (1.0 - t) ** 2                                   # braking evenly to a stand
empty = small(scene(RUN + 400.0))
intro = []
for f in range(T_HOLD): intro.append(first)
for f in range(T_FADE): intro.append(mix(first, empty, ((f + 1) / T_FADE) ** 1.6))
for f in range(T_ARRIVE):
    t0, t1 = f / T_ARRIVE, (f + 1) / T_ARRIVE
    intro.append(small(scene(away(t1), blur=(away(t0) - away(t1)) * 0.6)))
stand_big = scene(0.0); stand = small(stand_big)
for f in range(T_PILL):
    t = (f + 1) / T_PILL; e = 1.0 - (1.0 - t) ** 3
    intro.append(pips(stand, PILL_AT[0], PILL_AT[1] + 7.0 * (1.0 - e), 0, alpha=e, pill=e))
LOOP_STEP = 4                                                              # frames each pip count is held (a third of a second)
# what Android shows between the boot animation ending and the app's first frame (res/values/styles.xml): the train
# waiting, the pill with no pip lit, as if the count were about to start again
os.makedirs(os.path.join(HERE, '..', 'res', 'drawable-nodpi'), exist_ok=True)
pips(stand, PILL_AT[0], PILL_AT[1], 0, pill=1.0).save(os.path.join(HERE, '..', 'res', 'drawable-nodpi', 'boot_window.jpg'), 'JPEG', quality=92, optimize=True)
loop = [pips(stand, PILL_AT[0], PILL_AT[1], 1 + f // LOOP_STEP, pill=1.0) for f in range(4 * LOOP_STEP)]

def jpg(im, q=90):
    b = io.BytesIO(); im.save(b, 'JPEG', quality=q, optimize=True); return b.getvalue()
zpath = os.path.join(OUT, 'bootanimation.zip')
z = zipfile.ZipFile(zpath, 'w', zipfile.ZIP_STORED)                        # the player reads stored entries only
z.writestr('desc.txt', '%d %d %d\np 1 0 part0 #%02X%02X%02X\np 0 0 part1 #%02X%02X%02X\n' % (SCREEN + (FPS,) + PANEL + PANEL))
for k, im in enumerate(intro): z.writestr('part0/%04d.jpg' % k, jpg(im))
for k, im in enumerate(loop): z.writestr('part1/%04d.jpg' % k, jpg(im))
z.close()
print('bootanimation.zip: %d + %d frames at %d a second (%.1f s, then a %.2f s loop), %.1f MB; the loop holds %.0f MB of pictures in memory' % (
    len(intro), len(loop), FPS, len(intro) / FPS, len(loop) / FPS, os.path.getsize(zpath) / 1e6, len(loop) * W * H * 4 / 1e6))

# ---------------------------------------------------------------- the app's three pictures, and where they go
def crop_small(arr4, box):
    """An RGBA array at render size, cut to `box` (render pixels, grown to whole picture pixels) and brought down to picture size."""
    x0, y0, x1, y1 = (int(v) for v in box); x0 -= x0 % SS; y0 -= y0 % SS; x1 += -x1 % SS; y1 += -y1 % SS
    im = Image.fromarray((np.clip(arr4[y0:y1, x0:x1], 0, 1) * 255.0 + 0.5).astype(np.uint8), 'RGBA')
    return im.resize(((x1 - x0) // SS, (y1 - y0) // SS), Image.LANCZOS), (x0 // SS, y0 // SS)
small(BG).save(os.path.join(ASSETS, 'boot_bg.jpg'), 'JPEG', quality=92, optimize=True)
tr_im, tr_at = crop_small(np.dstack([np.where(TA[..., None] > 1e-4, TP / np.maximum(TA[..., None], 1e-4), 0.0), TA]), TB)
tr_im.save(os.path.join(ASSETS, 'boot_train.png'), optimize=True)
ys, xs = np.nonzero(OCC * (S > 0.03) > 0.004); FB = (max(0, xs.min() - 2), max(0, ys.min() - 2), min(W * SS, xs.max() + 3), min(H * SS, ys.max() + 3))
fr_im, fr_at = crop_small(np.dstack([BG, OCC]), FB)
fr_im.save(os.path.join(ASSETS, 'boot_front.png'), optimize=True)
app = {'size': [W, H], 'per_m': [PX, PY], 'train': {'img': 'boot_train.png', 'at': list(tr_at)}, 'front': {'img': 'boot_front.png', 'at': list(fr_at)},
       'bg': 'boot_bg.jpg', 'pill': [round(PILL_AT[0], 1), round(PILL_AT[1], 1)], 'pip': [PIP_W, PIP_H, PIP_GAP], 'pip_ms': round(1000 * LOOP_STEP / FPS),
       'leave_m': round(80.0 + (INFO['tail'][0] + 30.0) / PX, 1)}          # metres to run before the tail is off the picture, city end
json.dump(app, open(os.path.join(ASSETS, 'boot.json'), 'w'), separators=(',', ':'))
print('app: boot_bg.jpg %d KB, boot_train.png %dx%d at %s, boot_front.png %dx%d at %s; the train runs %.0f m in and %.0f m out' % (
    os.path.getsize(os.path.join(ASSETS, 'boot_bg.jpg')) // 1024, tr_im.width, tr_im.height, tr_at, fr_im.width, fr_im.height, fr_at, RUN, app['leave_m']))

# ---------------------------------------------------------------- how well the assembled picture matches a real render of the train in the scene
chk = rgba('check.png'); CHK = chk[..., :3] * chk[..., 3:] + panel * (1.0 - chk[..., 3:])
err = np.abs(np.asarray(small(CHK), np.float32) - np.asarray(stand, np.float32)).mean(axis=2)
print('assembled against rendered: mean difference %.1f of 255; %.1f%% of the picture differs by more than 24' % (err.mean(), 100.0 * (err > 24).mean()))
small(CHK).save(os.path.join(OUT, 'check_rendered.png')); stand.save(os.path.join(OUT, 'check_assembled.png'))

# ---------------------------------------------------------------- the first-stage logo: 8-bit run-length BMP, turned a quarter turn
logo = first.resize(SCREEN, Image.LANCZOS).rotate(90, expand=True)         # the same picture as frame 0, at screen size; the panel is mounted on its side
pal_im = logo.quantize(colors=48, method=Image.MEDIANCUT, dither=Image.NONE)
pal = pal_im.getpalette()[:48 * 3]; idx = np.asarray(pal_im, np.uint8)
# make sure the background is exactly the panel colour (index of the commonest pixel)
bgi = int(np.bincount(idx.ravel()).argmax()); pal[bgi * 3:bgi * 3 + 3] = list(PANEL)
def rle8(rows):
    out = bytearray()
    for r in rows:                                   # bottom row first
        i = 0; n = len(r)
        while i < n:
            j = i
            while j < n and j - i < 255 and r[j] == r[i]: j += 1
            out += bytes((j - i, int(r[i]))); i = j
        out += b'\x00\x00'                           # end of line
    out += b'\x00\x01'                               # end of bitmap (after the last line's own end, as in the maker's file)
    return bytes(out)
data = rle8(idx[::-1])
table = bytearray(1024)
for i in range(len(pal) // 3): table[i * 4:i * 4 + 4] = bytes((pal[i * 3 + 2], pal[i * 3 + 1], pal[i * 3], 0))
hdr = struct.pack('<2sIHHI', b'BM', 14 + 40 + 1024 + len(data), 0, 0, 14 + 40 + 1024) + struct.pack('<IiiHHIIiiII', 40, logo.width, logo.height, 1, 8, 1, len(data), 2834, 2834, 256, 256)   # every field as the maker's file has it
open(os.path.join(OUT, 'logo.bmp'), 'wb').write(hdr + bytes(table) + data)
back = Image.open(os.path.join(OUT, 'logo.bmp')).convert('RGB')
same = np.abs(np.asarray(back, np.int16) - np.asarray(pal_im.convert('RGB'), np.int16)).max()
print('logo.bmp: %dx%d, %d bytes (the slot holds 32288); read back by another decoder, largest difference %d' % (logo.width, logo.height, 14 + 40 + 1024 + len(data), same))
first.resize(SCREEN, Image.LANCZOS).save(os.path.join(OUT, 'logo_preview.png'))

# ---------------------------------------------------------------- a strip to look at
pick = [0, T_HOLD + 5, T_HOLD + T_FADE + 8, T_HOLD + T_FADE + 30, T_HOLD + T_FADE + 60, len(intro) - 1]
strip = Image.new('RGB', (W // 2 * 4 + 5 * 8, H // 2 * 2 + 3 * 8), (40, 41, 46))
for k, im in enumerate([intro[i] for i in pick] + [loop[5], loop[15]]):
    strip.paste(im.resize((W // 2, H // 2), Image.LANCZOS), (8 + (k % 4) * (W // 2 + 8), 8 + (k // 4) * (H // 2 + 8)))
strip.save(os.path.join(OUT, 'strip.png'))
