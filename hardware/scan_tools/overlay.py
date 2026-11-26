"""Draw the plate (sliced straight out of the exported STL) over the scan, at the scan's own scale.
Run: python3 -I overlay.py <scan_measurements.json> <frame_backplate.stl> <out.mvg>
then: magick <scan.jpg> -draw @out.mvg <scan_overlay.png>
The STL is in print orientation (wall face on the bed, mirrored about XZ): datum X = x, datum Y = -y, height off the wall = z.
The scan looks at the back of the frame from the wall side, which is also how the plate is seen from the wall, so no mirroring."""
import sys, json, struct, math
import numpy as np

meas = json.load(open(sys.argv[1]))
S = meas["scale_mm_per_px"]
CX, CY = meas["frame"]["centre_px"]
t = math.tan(math.radians(meas["frame"]["tilt_deg"]))


def to_px(X, Y):
    a, b = -np.asarray(Y, float) / S, np.asarray(X, float) / S
    u = (a + t * b) / (1 + t * t)
    v = t * u - b
    return CX + u, CY + v


def load_stl(path):
    raw = open(path, "rb").read()
    n = struct.unpack("<I", raw[80:84])[0]
    rec = np.frombuffer(raw, dtype=np.dtype([("n", "<f4", 3), ("v", "<f4", (3, 3)), ("a", "<u2")]), count=n, offset=84)
    return rec["v"].astype(float)


def slice_z(tri, z):
    """segments where the mesh crosses the plane z (print coordinates)."""
    d = tri[:, :, 2] - z
    segs = []
    for i, j, k in ((0, 1, 2), (1, 2, 0), (2, 0, 1)):
        # vertex i alone on one side
        m = (d[:, i] * d[:, j] < 0) & (d[:, i] * d[:, k] < 0)
        if not m.any():
            continue
        a, b, c = tri[m, i], tri[m, j], tri[m, k]
        da, db, dc = d[m, i], d[m, j], d[m, k]
        p = a + (b - a) * (da / (da - db))[:, None]
        q = a + (c - a) * (da / (da - dc))[:, None]
        segs.append(np.hstack([p[:, :2], q[:, :2]]))
    return np.vstack(segs) if segs else np.zeros((0, 4))


tri = load_stl(sys.argv[2])
out = []


def draw(z, colour, width, near=None, dash=None):
    s = slice_z(tri, z)
    X1, Y1, X2, Y2 = s[:, 0], -s[:, 1], s[:, 2], -s[:, 3]
    if near is not None:                                  # only what lies within a radius of a point
        x0, y0, rad = near
        keep = (np.hypot(X1 - x0, Y1 - y0) <= rad) & (np.hypot(X2 - x0, Y2 - y0) <= rad)
        X1, Y1, X2, Y2 = X1[keep], Y1[keep], X2[keep], Y2[keep]
    px1, py1 = to_px(X1, Y1)
    px2, py2 = to_px(X2, Y2)
    out.append(f"stroke {colour}\nstroke-width {width}\nfill none\nstroke-linecap round\nstroke-dasharray {dash if dash else 'none'}")
    for a, b, c, d in zip(px1, py1, px2, py2):
        out.append(f"line {a:.1f},{b:.1f} {c:.1f},{d:.1f}")
    return len(px1)


def label(X, Y, text, colour="black", size=30, dx=0, dy=0):
    x, y = to_px(X, Y)
    out.append(f"stroke none\nfill {colour}\nfont-size {size}\ntext {float(x) + dx:.0f},{float(y) + dy:.0f} '{text}'")


P = json.load(open(sys.argv[4])) if len(sys.argv) > 4 else {}
bx, by = P.get("power_btn_x", -105.0), P.get("power_btn_y", -64.1)
kx = P.get("keyhole_x_offset", -0.4)
ky = P.get("frame_height", 179.5) / 2 - P.get("keyhole_from_top", 17.8)
T = P.get("wall_clearance", 12.0)

# inferred outline of the frame (two edges were off the glass), dashed grey
fw, fh = P.get("frame_width", meas["frame"]["outer_w_mm"]), P.get("frame_height", meas["frame"]["outer_h_mm"])
cx = [-fw / 2, fw / 2, fw / 2, -fw / 2, -fw / 2]
cy = [fh / 2, fh / 2, -fh / 2, -fh / 2, fh / 2]
px, py = to_px(cx, cy)
out.append("stroke gray50\nstroke-width 2\nfill none\nstroke-dasharray 12 8")
for i in range(4):
    out.append(f"line {px[i]:.1f},{py[i]:.1f} {px[i + 1]:.1f},{py[i + 1]:.1f}")

n = draw(T / 2, "blue", 3)                                             # the plate itself, half way through its thickness
draw(T - 0.6, "DodgerBlue", 1.5)                                       # just under the frame face: pockets, screw reliefs
draw(1.5, "SteelBlue", 1.5, dash="6 5")                                # just off the wall: the bay floor and the flexing leaf
near_btn = (bx, by, P.get("lever_w", 20.0) / 2 + 0.3)
draw(T - 3.5, "red", 3, near=near_btn)                                 # stop collar + paddle pin
draw(T - 1.6, "red", 3, near=near_btn)                                 # paddle pin (the part that presses the button)
near_stud = (kx, ky, 8.0)
draw(T + 1.0, "magenta", 3, near=near_stud)                            # stud shank in the slot
draw(T + P.get("keyhole_wall_t", 2.0) + 0.3 + 2.4, "magenta", 3, near=near_stud)   # stud head behind the slot
draw(T + 6.0, "DarkOrange", 3)                                         # what stands beside the frame: the finger tab

# the stud as the frame is offered up (keyhole_slide higher): drawn where it then sits in the frame = over the round hole
slide = P.get("keyhole_slide", 6.8)
rh = P.get("keyhole_head_dia", 8.4) / 2 - P.get("fit_drop", 0.4)
ex, ey = to_px(kx, ky - slide)
out.append("stroke magenta\nstroke-width 2\nfill none\nstroke-dasharray 6 5")
out.append(f"circle {float(ex):.1f},{float(ey):.1f} {float(ex) + rh / S:.1f},{float(ey):.1f}")
out.append("stroke-dasharray none")


def text(x, y, string, colour="white", size=34):
    out.append(f"stroke none\nfill {colour}\nfont-size {size}\ntext {x:.0f},{y:.0f} '{string}'")

# legend in the empty strip of the scanner bed below the frame
y0 = 3150
rows = [("white", "Plate drawn over the 300 dpi scan at 1:1 (0.08467 mm per pixel), sliced from frame_backplate.stl."),
        ("white", "The TOP edge of the frame (landscape) is the LEFT edge of this scan: +X is up the page, +Y is to the left."),
        ("#6fa8ff", "Blue: plate outline and openings at mid thickness.  Light blue: pockets just under the frame.  Dashed: floor and leaf at the wall."),
        ("#ff66ff", "Magenta: keyhole stud seated in the closed end of the slot (dashed circle: where its head enters the round hole)."),
        ("#ff7b7b", "Red: paddle pin (inner) and stop collar (outer) over the power button."),
        ("orange", "Orange: finger tab below the bottom edge of the frame.   Grey dashes: frame outline %.1f x %.1f (two edges were off the glass)." % (fw, fh))]
out.append("stroke none\nfill #1c1c1c\nrectangle 0,3095 2480,3508")
for i, (c, tline) in enumerate(rows):
    text(40, y0 + 52 * i, tline, c, 34)
open(sys.argv[3], "w").write("\n".join(out) + "\n")
print("segments in the mid-plate slice:", n)
