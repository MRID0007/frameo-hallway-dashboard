"""Measure the back of the frame from the flatbed scan.  Run: python3 -I measure.py <img.ppm> <out.json> <out.mvg>
Everything is found in native scan pixels, then mapped to the datum of MEASUREMENTS.md."""
import sys, json, math
import numpy as np
sys.path.insert(0, __file__.rsplit("/", 1)[0])
from load import load, gray, MM_PER_PX as S

g = gray(load(sys.argv[1]))
H, W = g.shape
mvg = []            # drawing commands for a verification picture


def bil(x, y):
    x = np.clip(np.asarray(x, float), 0, W - 1.001)
    y = np.clip(np.asarray(y, float), 0, H - 1.001)
    x0, y0 = np.floor(x).astype(int), np.floor(y).astype(int)
    fx, fy = x - x0, y - y0
    return (g[y0, x0] * (1 - fx) * (1 - fy) + g[y0, x0 + 1] * fx * (1 - fy)
            + g[y0 + 1, x0] * (1 - fx) * fy + g[y0 + 1, x0 + 1] * fx * fy)


def profile(x0, y0, dx, dy, r0, r1, step=0.25, halfwidth=2):
    """brightness along a ray, averaged over a few parallel rays (halfwidth px each side)."""
    r = np.arange(r0, r1, step)
    acc = np.zeros_like(r)
    n = 0
    for k in range(-halfwidth, halfwidth + 1):
        acc += bil(x0 + dx * r - dy * k, y0 + dy * r + dx * k)
        n += 1
    return r, acc / n


def step_edge(r, p, sign=0):
    """position of the strongest step (sign +1 rising outward, -1 falling, 0 either), refined to the half level."""
    k = 5
    ps = np.convolve(p, np.ones(k) / k, mode="same")
    d = np.zeros_like(ps)
    d[4:-4] = ps[8:] - ps[:-8]          # 2 px baseline
    d[:8] = 0
    d[-8:] = 0
    score = d * sign if sign else np.abs(d)
    i = int(np.argmax(score))
    a = ps[max(0, i - 14):max(1, i - 8)].mean()
    b = ps[min(len(ps) - 1, i + 8):min(len(ps), i + 14)].mean()
    mid = (a + b) / 2
    lo, hi = max(0, i - 8), min(len(ps) - 1, i + 8)
    for j in range(lo, hi):
        if (ps[j] - mid) * (ps[j + 1] - mid) <= 0 and ps[j] != ps[j + 1]:
            return r[j] + (r[j + 1] - r[j]) * (ps[j] - mid) / (ps[j] - ps[j + 1]), abs(b - a)
    return r[i], abs(b - a)


def outer_cross(r, p):
    """walking from the far (surface) end back towards the start, the first crossing of the half level between
    the surface brightness and the darkest point of the profile.  Returns (position, contrast)."""
    ps = np.convolve(p, np.ones(3) / 3, mode="same")
    surf = float(np.median(ps[-12:-2]))
    mid = (surf + float(ps[2:-2].min())) / 2
    for j in range(len(ps) - 3, 1, -1):
        if ps[j] < mid <= ps[j + 1]:
            return r[j] + (r[j + 1] - r[j]) * (mid - ps[j]) / (ps[j + 1] - ps[j]), surf - float(ps[2:-2].min())
    return float("nan"), 0.0


def dark_line(r, p):
    k = 3
    ps = np.convolve(p, np.ones(k) / k, mode="same")
    i = int(np.argmin(ps[4:-4])) + 4
    a, b = max(0, i - 10), min(len(ps), i + 11)
    w = np.clip(np.percentile(ps[a:b], 80) - ps[a:b], 0, None)
    return float((w * r[a:b]).sum() / w.sum()), float(np.median(ps) - ps[i])


def circle_fit(pts):
    pts = np.asarray(pts, float)
    keep = np.ones(len(pts), bool)
    for _ in range(4):
        x, y = pts[keep, 0], pts[keep, 1]
        A = np.c_[2 * x, 2 * y, np.ones(len(x))]
        sol, *_ = np.linalg.lstsq(A, x * x + y * y, rcond=None)
        cx, cy = sol[0], sol[1]
        rad = math.sqrt(sol[2] + cx * cx + cy * cy)
        res = np.hypot(pts[:, 0] - cx, pts[:, 1] - cy) - rad
        sd = max(0.4, float(np.std(res[keep])))
        keep = np.abs(res) < 2.5 * sd
    return cx, cy, rad, float(np.sqrt((res[keep] ** 2).mean())), int(keep.sum()), len(pts)


def ring(cx, cy, r0, r1, mode, sign=0, angles=None, minc=0.0):
    pts = []
    for a in (np.arange(0, 360, 5) if angles is None else angles):
        dx, dy = math.cos(math.radians(a)), math.sin(math.radians(a))
        r, p = profile(cx, cy, dx, dy, r0, r1)
        rr, c = step_edge(r, p, sign) if mode == "step" else dark_line(r, p)
        if c >= minc:
            pts.append((cx + dx * rr, cy + dy * rr))
    return pts


def fit_ring(name, cx, cy, r0, r1, mode, sign=0, angles=None, minc=0.0, colour="red"):
    for _ in range(2):                                   # re-centre once
        pts = ring(cx, cy, r0, r1, mode, sign, angles, minc)
        cx, cy, rad, rms, n, n0 = circle_fit(pts)
    mvg.append(f"stroke {colour} fill none stroke-width 1 circle {cx:.1f},{cy:.1f} {cx + rad:.1f},{cy:.1f}")
    for (x, y) in pts:
        mvg.append(f"stroke none fill {colour} circle {x:.1f},{y:.1f} {x + 0.8:.1f},{y:.1f}")
    print(f"{name:34s} centre ({cx:8.2f},{cy:8.2f}) px  dia {2 * rad:7.2f} px = {2 * rad * S:6.2f} mm  rms {rms:.2f} px  pts {n}/{n0}")
    return {"cx": cx, "cy": cy, "d_px": 2 * rad, "d_mm": 2 * rad * S, "rms_px": rms}


def components(mask):
    """connected components of a boolean mask (4-connected), returns list of (area, cx, cy, x0, x1, y0, y1)."""
    m = mask.copy()
    out = []
    ys, xs = np.nonzero(m)
    for y, x in zip(ys, xs):
        if not m[y, x]:
            continue
        stack = [(y, x)]
        m[y, x] = False
        px, py = [], []
        while stack:
            cy_, cx_ = stack.pop()
            px.append(cx_)
            py.append(cy_)
            for ny, nx in ((cy_ + 1, cx_), (cy_ - 1, cx_), (cy_, cx_ + 1), (cy_, cx_ - 1)):
                if 0 <= ny < m.shape[0] and 0 <= nx < m.shape[1] and m[ny, nx]:
                    m[ny, nx] = False
                    stack.append((ny, nx))
        px, py = np.array(px), np.array(py)
        out.append((len(px), px.mean(), py.mean(), px.min(), px.max(), py.min(), py.max()))
    return out


R = {}
# ------------------------------------------------------------- frame: seam (parting line of the back cover) and silhouette
def submin(p, lo, hi):
    seg = p[lo:hi]
    i = int(np.argmin(seg))
    a, b = max(0, i - 3), min(len(seg), i + 4)
    w = np.clip(np.max(seg[a:b]) - seg[a:b], 0, None)
    return lo + a + float((w * np.arange(b - a)).sum() / w.sum())


def halfcross(p, lo, hi):
    seg = p[lo:hi]
    mid = (seg[:6].mean() + seg[-6:].mean()) / 2
    for i in range(len(seg) - 1):
        if (seg[i] - mid) * (seg[i + 1] - mid) <= 0 and seg[i] != seg[i + 1]:
            return lo + i + (seg[i] - mid) / (seg[i] - seg[i + 1])
    return float("nan")


def linfit(xs, ys):
    A = np.vstack([xs, np.ones(len(xs))]).T
    (m, c), *_ = np.linalg.lstsq(A, ys, rcond=None)
    return float(m), float(c)

rows = np.arange(250, 2900, 50).astype(float)
cols = np.arange(250, 1950, 50).astype(float)
ri, ci = rows.astype(int), cols.astype(int)
Ls = linfit(rows, np.array([submin(g[r:r + 20].mean(axis=0), 8, 30) for r in ri]))
Rs = linfit(rows, np.array([submin(g[r:r + 20].mean(axis=0), 2075, 2105) for r in ri]))
Ro = linfit(rows, np.array([halfcross(g[r:r + 20].mean(axis=0), 2100, 2135) for r in ri]))
Ts = linfit(cols, np.array([submin(g[:, c:c + 20].mean(axis=1), 3, 22) for c in ci]))
Bs = linfit(cols, np.array([submin(g[:, c:c + 20].mean(axis=1), 3035, 3062) for c in ci]))
Bo = linfit(cols, np.array([halfcross(g[:, c:c + 20].mean(axis=1), 3060, 3095) for c in ci]))
tilt = (-Ls[0] - Rs[0] + Ts[0] + Bs[0]) / 4               # tan(theta); the four sides give 0.0009 .. 0.0031
rm, cm = 1530.0, 1052.0
xl, xr, xo = Ls[0] * rm + Ls[1], Rs[0] * rm + Rs[1], Ro[0] * rm + Ro[1]
yt, yb, yo = Ts[0] * cm + Ts[1], Bs[0] * cm + Bs[1], Bo[0] * cm + Bo[1]
CX, CY = (xl + xr) / 2, (yt + yb) / 2
rim_r, rim_b = xo - xr, yo - yb
rim = (rim_r + rim_b) / 2
R["frame"] = {
    "tilt_deg": math.degrees(math.atan(tilt)), "side_tilts_deg": [math.degrees(math.atan(v)) for v in (-Ls[0], -Rs[0], Ts[0], Bs[0])],
    "seam_px": [xl, xr, yt, yb], "centre_px": [CX, CY],
    "seam_w_mm": (yb - yt) * S, "seam_h_mm": (xr - xl) * S, "rim_mm": [rim_r * S, rim_b * S],
    "visible_w_mm": yo * S, "visible_h_mm": xo * S,
    "outer_w_mm": (yb - yt + 2 * rim_b) * S, "outer_h_mm": (xr - xl + 2 * rim_r) * S,
}
print("frame", json.dumps(R["frame"], indent=1))
FW, FH = R["frame"]["outer_w_mm"], R["frame"]["outer_h_mm"]


def datum(px, py):
    """scan pixel -> datum mm.  The frame's top edge is the scan's LEFT edge; X = towards the scan's top, Y = towards its left."""
    u, v = px - CX, py - CY
    return (tilt * u - v) * S, -(u + tilt * v) * S


def D(d):
    x, y = datum(d["cx"], d["cy"])
    d["x"], d["y"] = x, y
    return d

# ------------------------------------------------------------- screws (dark discs)
mask = (g < 150)
mask[:, int(xr) - 4:] = False
mask[int(yb) - 4:, :] = False
mask[:, :int(xl) + 6] = False
mask[:int(yt) + 6, :] = False
mask[1700:2500, 1100:2000] = False      # the big recess is handled separately
scr = []
for (area, cx, cy, x0, x1, y0, y1) in components(mask):
    w, h = x1 - x0 + 1, y1 - y0 + 1
    if 500 < area < 3500 and 0.8 < w / h < 1.25 and area > 0.6 * w * h:
        x, y = datum(cx, cy)
        scr.append({"cx": float(cx), "cy": float(cy), "d_mm": float(math.sqrt(4 * area / math.pi) * S), "x": x, "y": y})
scr.sort(key=lambda s: (round(-s["y"] / 20), s["x"]))
for s in scr:
    print(f"dark disc at px ({s['cx']:7.1f},{s['cy']:7.1f})  datum ({s['x']:7.2f},{s['y']:7.2f})  dia {s['d_mm']:.2f} mm")
    mvg.append(f"stroke blue fill none stroke-width 1 circle {s['cx']:.1f},{s['cy']:.1f} {s['cx'] + s['d_mm'] / S / 2:.1f},{s['cy']:.1f}")
R["dark_discs"] = scr

# ------------------------------------------------------------- keyholes
def keyhole(name, hx, hy, axis):
    """axis = unit vector in px from the round head towards the slot's closed end."""
    ax, ay = axis
    nx, ny = -ay, ax
    slot_dir = math.degrees(math.atan2(ay, ax))
    angs = [a for a in np.arange(0, 360, 5) if abs(((a - slot_dir + 180) % 360) - 180) > 40]
    head = fit_ring(name + " round hole", hx, hy, 25, 80, "step", +1, angs)
    hx, hy, rad = head["cx"], head["cy"], head["d_px"] / 2
    # slot width: opposite walls, at stations beyond the head
    r, p = profile(hx, hy, ax, ay, rad + 10, rad + 70, halfwidth=1)   # stops short of the frame screw beyond the slot
    tip0, _ = outer_cross(r, p)
    ws, mids = [], []
    for s in np.arange(rad + 16, rad + 60, 3):
        bx, by = hx + ax * s, hy + ay * s
        r, p = profile(bx, by, nx, ny, 5, 50, halfwidth=1)
        e1, c1 = outer_cross(r, p)
        r, p = profile(bx, by, -nx, -ny, 5, 50, halfwidth=1)
        e2, c2 = outer_cross(r, p)
        # is this station still inside the slot?  the centre must be darker than the surface
        if s + 27 > tip0:                                 # stop before the rounded closed end narrows the slot
            break
        if bil(bx, by) < 215 and c1 > 60 and c2 > 60 and 30 < e1 + e2 < 80:
            ws.append(e1 + e2)
            mids.append((e1 - e2) / 2)
            mvg.append(f"stroke lime stroke-width 1 line {bx + nx * e1:.1f},{by + ny * e1:.1f} {bx - nx * e2:.1f},{by - ny * e2:.1f}")
    w = float(np.median(ws))
    off = float(np.median(mids))
    # closed end: last edge along the axis
    r, p = profile(hx + nx * off, hy + ny * off, ax, ay, rad + 10, rad + 70, halfwidth=1)
    tip, _ = outer_cross(r, p)
    end = tip - w / 2                                   # centre of the (round) closed end, from the head centre
    ex, ey = hx + nx * off + ax * end, hy + ny * off + ay * end
    mvg.append(f"stroke magenta fill none stroke-width 1 circle {ex:.1f},{ey:.1f} {ex + w / 2:.1f},{ey:.1f}")
    out = {"head": D(head), "slot_w_mm": w * S, "slot_w_spread_mm": float(np.std(ws) * S), "n_stations": len(ws),
           "slide_mm": end * S, "tip_mm_from_head_centre": tip * S, "slot_axis_offset_mm": off * S,
           "end": D({"cx": ex, "cy": ey})}
    print(f"{name}: head datum ({out['head']['x']:.2f},{out['head']['y']:.2f}) dia {head['d_mm']:.2f}; slot w {out['slot_w_mm']:.2f} (sd {out['slot_w_spread_mm']:.2f}, n {len(ws)}); "
          f"slide {out['slide_mm']:.2f}; closed-end centre datum ({out['end']['x']:.2f},{out['end']['y']:.2f}); slot offset from head axis {out['slot_axis_offset_mm']:.2f}")
    return out

R["keyhole_landscape"] = keyhole("landscape keyhole", 282, 1535, (-1, 0))
R["keyhole_portrait"] = keyhole("portrait keyhole", 1060, 280, (0, -1))

# ------------------------------------------------------------- rubber-plugged sockets
for key, (sx, sy) in (("socket_landscape", (1697, 1523)), ("socket_portrait", (1057, 2610))):
    plug = fit_ring(key + " grey plug", sx, sy, 35, 66, "step", +1, colour="orange")
    lip = fit_ring(key + " outer ring", plug["cx"], plug["cy"], 62, 85, "step", 0, colour="cyan")
    R[key] = {"plug": D(plug), "ring": D(lip)}
    print(f"   {key}: plug datum ({plug['x']:.2f},{plug['y']:.2f}), ring datum ({lip['x']:.2f},{lip['y']:.2f})")

# ------------------------------------------------------------- power button
gap = fit_ring("power button gap ring", 1805, 2770, 72, 100, "dark", colour="red")
R["power_button"] = D(gap)
print(f"   button datum ({gap['x']:.2f},{gap['y']:.2f})")

# ------------------------------------------------------------- reset pinhole
pin = fit_ring("pinhole marked R", 437, 1535, 2, 14, "step", +1, colour="red")
R["pinhole_R"] = D(pin)
print(f"   pinhole datum ({pin['x']:.2f},{pin['y']:.2f})")


# ------------------------------------------------------------- the big rectangular recess
def edge_line(stations, along, inward, start, r0=0, r1=60):
    """stations along one side; each casts a ray from inside the recess outward across the edge.
    along = 'x' -> stations are x values, the edge is a y value; returns the edge positions."""
    out = []
    for st in stations:
        if along == "x":
            r, p = profile(st, start, 0, -inward, r0, r1)
            e, c = outer_cross(r, p)
            out.append(start - inward * e)
        else:
            r, p = profile(start, st, -inward, 0, r0, r1)
            e, c = outer_cross(r, p)
            out.append(start - inward * e)
    return np.array(out)

xs = np.arange(1250, 1800, 50)
top = edge_line(xs, "x", +1, 1810)          # image-top side (y small): ray goes -y
bot = edge_line(xs, "x", -1, 2430)          # image-bottom side: ray goes +y
ys = [y for y in np.arange(1850, 2420, 40) if not 2200 < y < 2345]
left = edge_line(ys, "y", +1, 1160)         # image-left side (deep wall): ray goes -x
# the shallow (image-right) end fades out: take where the ramp reaches 97 % of the surface level
right = []
for y in np.arange(1850, 2420, 40):
    p = g[y - 3:y + 4, 1850:2040].mean(axis=0)
    ps = np.convolve(p, np.ones(7) / 7, mode="same")
    surf = np.median(ps[-40:-5])
    lvl = surf - 0.03 * surf
    j = np.nonzero(ps[5:-5] < lvl)[0]
    right.append(1850 + 5 + j.max() + 1 if len(j) else np.nan)
right = np.array(right)
print(f"recess edges px: image-top y {top.mean():.1f} (sd {top.std():.1f}), image-bottom y {bot.mean():.1f} (sd {bot.std():.1f}), "
      f"image-left x {left.mean():.1f} (sd {left.std():.1f}), image-right x {np.nanmean(right):.1f} (sd {np.nanstd(right):.1f}, soft)")
# notch on the deep wall
ny_ = np.arange(2190, 2360, 4)
nl = edge_line(ny_, "y", +1, 1160, 0, 90)
innotch = ny_[nl < left.mean() - 6]
notch_tip = float(nl.min())
c0 = {"cx": (left.mean() + np.nanmean(right)) / 2, "cy": (top.mean() + bot.mean()) / 2}
x_a, y_a = datum(left.mean(), top.mean())          # deep wall / image top  -> datum (x max, y max)
x_b, y_b = datum(np.nanmean(right), bot.mean())    # shallow end / image bottom -> datum (x min, y min)
nx0, _ = datum(left.mean(), float(innotch.min()) - 2)
nx1, _ = datum(left.mean(), float(innotch.max()) + 2)
_, ntip = datum(notch_tip, float(innotch.mean()))
R["recess"] = {"x_min": x_b, "x_max": x_a, "y_min": y_b, "y_max": y_a, "w_mm": x_a - x_b, "h_mm": y_a - y_b,
               "edges_px": {"left": float(left.mean()), "right": float(np.nanmean(right)), "top": float(top.mean()), "bottom": float(bot.mean())},
               "notch": {"x_min": min(nx0, nx1), "x_max": max(nx0, nx1), "y_tip": ntip, "protrudes_mm": (left.mean() - notch_tip) * S}}
print("recess", json.dumps(R["recess"], indent=1))
ex = R["recess"]["edges_px"]
mvg.append(f"stroke red fill none stroke-width 1 rectangle {ex['left']:.1f},{ex['top']:.1f} {ex['right']:.1f},{ex['bottom']:.1f}")

# ------------------------------------------------------------- speaker grille: stadium groove round a field of holes
scx, scy = 380.0, 406.0
pts = []
for a in np.arange(0, 360, 6):
    dx, dy = math.cos(math.radians(a)), math.sin(math.radians(a))
    r, p = profile(scx, scy, dx, dy, 95, 215, halfwidth=3)
    ps = np.convolve(p, np.ones(5) / 5, mode="same")
    d = np.zeros_like(ps)
    d[4:-4] = np.abs(ps[8:] - ps[:-8])
    d[:10] = 0
    d[-10:] = 0
    j = np.nonzero(d > 7.0)[0]
    if len(j):
        pts.append((scx + dx * r[j.max()], scy + dy * r[j.max()]))
pts = np.array(pts)
for (x, y) in pts:
    mvg.append(f"stroke none fill red circle {x:.1f},{y:.1f} {x + 1:.1f},{y:.1f}")
sx0, sx1, sy0, sy1 = pts[:, 0].min(), pts[:, 0].max(), pts[:, 1].min(), pts[:, 1].max()
# holes: small dark blobs
sub = g[230:590, 255:505] < 170
holes = [(a, cx + 255, cy + 230) for (a, cx, cy, *_ ) in components(sub) if 20 < a < 250]
hx = np.array([h[1] for h in holes]); hy = np.array([h[2] for h in holes])
hd = float(np.median([math.sqrt(4 * h[0] / math.pi) for h in holes]) * S)
a1 = datum(sx0, sy0); a2 = datum(sx1, sy1)
h1 = datum(hx.min(), hy.min()); h2 = datum(hx.max(), hy.max())
R["speaker"] = {"outline_px": [float(sx0), float(sx1), float(sy0), float(sy1)],
                "x_min": min(a1[0], a2[0]), "x_max": max(a1[0], a2[0]), "y_min": min(a1[1], a2[1]), "y_max": max(a1[1], a2[1]),
                "holes": len(holes), "hole_dia_mm": hd,
                "holes_x_min": min(h1[0], h2[0]), "holes_x_max": max(h1[0], h2[0]), "holes_y_min": min(h1[1], h2[1]), "holes_y_max": max(h1[1], h2[1])}
sp = R["speaker"]
sp["cx_mm"], sp["cy_mm"] = (sp["x_min"] + sp["x_max"]) / 2, (sp["y_min"] + sp["y_max"]) / 2
sp["len_x_mm"], sp["len_y_mm"] = sp["x_max"] - sp["x_min"], sp["y_max"] - sp["y_min"]
print("speaker", json.dumps(sp, indent=1))
mvg.append(f"stroke red fill none stroke-width 1 rectangle {sx0:.1f},{sy0:.1f} {sx1:.1f},{sy1:.1f}")

# ------------------------------------------------------------- label (printed sticker with a dark outline edge)
def dip(p, lo, hi):
    return submin(p, lo, hi)
lx0 = np.median([dip(g[y - 5:y + 6].mean(axis=0), 1118, 1134) for y in (930, 1000, 1120, 1200, 1300)])
lx1 = np.median([dip(g[y - 5:y + 6].mean(axis=0), 1400, 1415) for y in (930, 1000, 1120, 1200, 1300)])
ly0 = np.mean([dip(g[:, x - 5:x + 6].mean(axis=1), 870, 905) for x in (1180, 1270, 1350)])
ly1 = np.mean([dip(g[:, x - 5:x + 6].mean(axis=1), 1340, 1375) for x in (1180, 1270, 1350)])
a1 = datum(lx0, ly0); a2 = datum(lx1, ly1)
R["label"] = {"x_min": min(a1[0], a2[0]), "x_max": max(a1[0], a2[0]), "y_min": min(a1[1], a2[1]), "y_max": max(a1[1], a2[1]),
              "w_mm": abs(a1[0] - a2[0]), "h_mm": abs(a1[1] - a2[1])}
print("label", json.dumps(R["label"], indent=1))
mvg.append(f"stroke red fill none stroke-width 1 rectangle {lx0:.1f},{ly0:.1f} {lx1:.1f},{ly1:.1f}")

# ------------------------------------------------------------- printed text blocks (bounding boxes of dark ink)
for key, (x0, x1, y0, y1) in (("logo_jackson", (200, 420, 2150, 2850)), ("text_po", (1800, 2000, 300, 620))):
    m = g[y0:y1, x0:x1] < 150
    yy, xx = np.nonzero(m)
    a1 = datum(x0 + xx.min(), y0 + yy.min()); a2 = datum(x0 + xx.max(), y0 + yy.max())
    R[key] = {"x_min": min(a1[0], a2[0]), "x_max": max(a1[0], a2[0]), "y_min": min(a1[1], a2[1]), "y_max": max(a1[1], a2[1])}
    print(key, json.dumps(R[key]))
    mvg.append(f"stroke red fill none stroke-width 1 rectangle {x0 + xx.min():.1f},{y0 + yy.min():.1f} {x0 + xx.max():.1f},{y0 + yy.max():.1f}")

R["scale_mm_per_px"] = S
R["frame_screws"] = [s for s in scr if 3.6 < s["d_mm"] < 4.2 and (abs(abs(s["x"]) - 120) < 2 or abs(abs(s["y"]) - 77) < 2.5)]
del R["dark_discs"]
print("frame screws:", [(round(s["x"], 2), round(s["y"], 2), round(s["d_mm"], 2)) for s in R["frame_screws"]])

json.dump(R, open(sys.argv[2], "w"), indent=1)
open(sys.argv[3], "w").write("\n".join(mvg) + "\n")
