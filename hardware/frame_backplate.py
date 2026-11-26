"""Wall-mount back plate for the Jackson Frameo 10.1 in photo frame (SKU DPF1098-16GB, reports DPF-1099)

DATUM (every position below is measured in this frame, in millimetres):
    origin = centre of the frame's BACK face, on the flat plastic surface of the back
    X      = to the RIGHT when you look at the back of the frame (frame held landscape, right way up)
    Y      = UP
    Z      = out of the back, towards the wall.  The plate lives between Z = 0 and Z = wall_clearance.

WHERE THE NUMBERS COME FROM
    Every X/Y position and every diameter/width marked "scan 2026-11-25" was measured from a 300 dpi flatbed
    scan of the back (hardware/scan/, measured by hardware/scan_tools/measure.py).  A flat scan gives no depths:
    everything marked "unmeasured (placeholder)" is still a guess and is listed in UNMEASURED below.  The script
    prints that list on every build.  Do not print the part while a depth it depends on is in that list.

WHAT THE BACK OF THIS FRAME REALLY HAS (seen from behind, landscape, right way up)
    - ONE landscape keyhole, top centre, slot pointing up.  (A second keyhole on the right edge is for portrait.)
    - a round power button in the BOTTOM-LEFT corner
    - a 58 x 72 mm rectangular recess left of centre, reaching almost to the bottom edge (ports or stand: unknown)
    - an oval speaker grille in the TOP-RIGHT corner
    - two grey rubber plugs in 12.3 mm rings: bottom centre (landscape) and left centre (portrait)
    The DC jack is not visible on the back.  Nothing in this model depends on where it is while jack_known = 0.

WHAT IT IS
    One printed piece that is fixed to the wall first (4 countersunk screws and/or adhesive strips).
    The frame then hooks onto it by its own rear wall-hang keyhole: offer the frame up `keyhole_slide` higher
    than its final position so the mushroom stud enters the round hole, then slide it DOWN until the stud sits
    in the narrow slot.  With use_stand_peg = 1 a lens-shaped peg enters the landscape stand socket (rubber plug
    pulled out first) and stops the frame swinging about the single stud.
    Power button: a printed-in-place flexure lever lies against the wall behind the frame.  Its paddle pin sits
    just clear of the rear power button; its finger tab stands beside one edge of the frame (`btn_exit_dir`).
    Push the tab TOWARDS the frame edge and the lever rocks off the wall into the button.  The frame hangs on one
    stud, so steady its corner with a thumb while you press (the script prints the numbers).
    Port bay: the plate is cut right through over the whole rectangular recess, and below it only a thin floor
    is left against the wall, so plugs and cables in the recess are never covered and leave past the bottom edge.
    Three posts on that floor grip the cable.  The plate is cut away over the speaker grille (open to the side),
    and has shallow pockets over the two rubber plugs.

PRINT
    As exported: wall face on the bed, no supports.  PETG, 0.4 mm nozzle, 0.2 mm layers, 4 walls.

EDITING
    Type caliper numbers into P and rebuild, and delete each name you have measured from UNMEASURED.
    Everything else is derived.  The script prints warnings when measured features collide (lever against the
    port bay, stud outside the plate, bed fit ...).
"""
from build123d import *
import math

P = {
    # ---------------- frame envelope ----------------
    "frame_width": 261.2,        # outer width, landscape           scan 2026-11-25 (+/-0.7: parting line 257.3 + 2 x 1.95 rim; two edges were off the glass)
    "frame_height": 179.5,       # outer height                     scan 2026-11-25 (+/-0.5, same method)
    "frame_depth": 20.0,         # front glass to the back surface  unmeasured (placeholder, retailer listing)
    "frame_mass_g": 700.0,       # mass of the frame                unmeasured (placeholder, retailer listing)
    # ---------------- rear wall-hang keyhole (landscape) ----------------
    "keyhole_spacing": 0.0,      # centre to centre of two keyholes; 0 = a single keyhole          scan 2026-11-25 (there is one)
    "keyhole_x_offset": -0.4,    # X of the single keyhole, or of the midpoint between the two    scan 2026-11-25
    "keyhole_from_top": 17.8,    # frame top edge down to the centre of the TOP (closed) end of the narrow slot   scan 2026-11-25 (slot end is at Y = +71.95)
    "keyhole_head_dia": 8.4,     # diameter of the round entry hole                                scan 2026-11-25 (8.42; portrait one 8.34)
    "keyhole_slot_w": 4.5,       # width of the narrow slot                                        scan 2026-11-25 (4.50; portrait one 4.43)
    "keyhole_slide": 6.8,        # centre of the round hole to centre of the slot's closed end     scan 2026-11-25 (6.82; portrait one 6.94)
    "keyhole_wall_t": 2.0,       # thickness of the frame's plastic at the slot (what the stud head hooks behind)   unmeasured (placeholder)
    "keyhole_depth": 7.0,        # free depth behind the back surface inside the keyhole           unmeasured (placeholder)
    "keyhole_surface_drop": 0.0, # how far the surface around the keyhole sits BELOW the datum plane (0 = on it)    unmeasured (placeholder)
    "stud_mode": 0,              # 0 = printed mushroom stud; 1 = pilot hole for a pan-head screw instead
    "stud_screw_pilot_d": 2.8,   # pilot hole for stud_mode 1 (3.5 mm / 6g pan-head self-tapping screw)
    "portrait_keyhole_x": 106.0, # round hole of the PORTRAIT keyhole (its slot runs 6.9 mm towards +X); not used, only drawn   scan 2026-11-25
    "portrait_keyhole_y": -0.4,  #                                                                 scan 2026-11-25
    # ---------------- the two grey rubber plugs (stand sockets or wall bumpers: the scan cannot tell) ----------------
    "use_stand_peg": 0,          # 1 = pull the LANDSCAPE plug out and put a peg in its socket; 0 = leave both plugs alone
    "stand_socket_x": -0.4,      # landscape plug / socket centre X                                scan 2026-11-25
    "stand_socket_y": -54.5,     # landscape plug / socket centre Y                                scan 2026-11-25
    "stand_socket_dia": 12.0,    # bore of the socket with the plug OUT                            unmeasured (placeholder: the plug hides it)
    "stand_socket_depth": 8.0,   # usable depth of the socket                                      unmeasured (placeholder)
    "stand_surface_drop": 0.0,   # how far the surface around the socket sits below the datum plane   unmeasured (placeholder)
    "plug2_x": -91.6,            # portrait plug centre X                                          scan 2026-11-25
    "plug2_y": -0.3,             # portrait plug centre Y                                          scan 2026-11-25
    "plug_ring_dia": 12.3,       # outer ring round each plug (the grey plug itself shows as about 9.5)   scan 2026-11-25
    "plug_proud": 1.5,           # how far a plug stands ABOVE the datum plane (0 if flush or sunk)       unmeasured (placeholder)
    "rim_drop": 0.0,             # how far the back surface near the frame's corners sits below the datum plane   unmeasured (placeholder; the scan is sharp to the corners, so probably 0)
    # ---------------- rear power button ----------------
    "power_btn_x": -105.0,       # button centre X                                                 scan 2026-11-25
    "power_btn_y": -64.1,        # button centre Y                                                 scan 2026-11-25
    "power_btn_dia": 14.9,       # diameter of the hole the button cap sits in (cap about 0.3 smaller)    scan 2026-11-25 (14.85)
    "power_btn_proud": 0.5,      # button face above (+) or below (-) the datum plane, unpressed   unmeasured (placeholder)
    "power_btn_travel": 0.8,     # how far the button moves to click                               unmeasured (placeholder)
    "power_btn_force": 3.0,      # force to click it, newtons                                      unmeasured (placeholder)
    "btn_exit_dir": 270,         # which frame edge the finger tab comes out at: 0 = +X, 90 = top, 180 = -X, 270 = bottom.
                                 # The button is 25.6 mm from the left edge and 25.6 from the bottom: 180 would make the part 262 mm wide (too wide for the bed)
    # ---------------- the big rectangular recess (port bay) ----------------
    "recess_x": -49.9,           # centre X                                                        scan 2026-11-25
    "recess_y": -42.1,           # centre Y                                                        scan 2026-11-25
    "recess_w": 57.9,            # size along X                                                    scan 2026-11-25
    "recess_h": 71.9,            # size along Y (the bottom end fades out as a ramp: +/-1)         scan 2026-11-25
    "recess_depth": 8.0,         # depth of the recess (only used by the stand-in frame)           unmeasured (placeholder)
    "recess_margin": 3.0,        # the plate's opening is this much larger than the recess, each side
    # ---------------- speaker grille ----------------
    "speaker_x": 94.9,           # centre X of the oval groove round the grille                   scan 2026-11-25
    "speaker_y": 56.6,           # centre Y                                                        scan 2026-11-25
    "speaker_w": 30.1,           # size along X                                                    scan 2026-11-25
    "speaker_h": 19.8,           # size along Y                                                    scan 2026-11-25
    "speaker_margin": 3.0,       # the plate is cut away this much beyond the grille, each side
    # ---------------- DC jack, plug and cable (NOT VISIBLE ON THE BACK: all still unknown) ----------------
    "jack_known": 0,             # 0 = jack not found yet: jack_* and plug_* below are ignored.  1 = they have been measured
    "jack_x": -70.0,             # centre of the jack opening X                                    unmeasured (placeholder)
    "jack_y": 10.0,              # centre of the jack opening Y                                    unmeasured (placeholder)
    "jack_z": 5.0,               # height of the plug axis above the datum plane (towards the wall); negative inside the recess   unmeasured (placeholder)
    "jack_dir": 270,             # direction the plug body points away from the jack, in the XY plane: 270 = down   unmeasured (placeholder)
    "plug_body_dia": 10.5,       # diameter of the plug's moulded body (straight barrel plug assumed)   unmeasured (placeholder)
    "plug_body_len": 32.0,       # jack opening to the end of the plug's strain-relief boot        unmeasured (placeholder)
    "cable_dia": 3.5,            # cable jacket diameter                                           unmeasured (placeholder)
    "cable_exit_x": -50.0,       # X where the cable is gripped on its way out past the bottom edge (your choice, inside the port bay)
    # ---------------- plate, wall and fits ----------------
    "wall_clearance": 12.0,      # plate thickness = gap between frame back and wall
    "plate_inset": 10.0,         # plate edge sits this far inside the frame's outline (hidden behind it)
    "rim_w": 24.0,               # width of the outer band (adhesive strips go on it)
    "rail_w": 20.0,              # width of the cross member that carries the keyhole stud
    "corner_r": 10.0,            # plate corner radius
    "wall_screw_d": 4.0,         # wall screw thread diameter (4 mm / 8g countersunk)
    "wall_screw_head_d": 8.5,    # wall screw head diameter
    "wall_screw_spacing": 110.0, # X distance between the two wall screws on the TOP band (centred)
    "wall_screw_bottom_xa": 25.0,  # X of the two wall screws on the BOTTOM band: both right of the port bay,
    "wall_screw_bottom_xb": 85.0,  # because the bay and the button lever take the left half of that band
    "wall_screw_slot": 5.0,      # each screw hole is a horizontal slot this long, to forgive drilling error
    "wall_screw_seat_t": 3.0,    # plastic left under the countersink
    "fit_slide": 0.25,           # per-side clearance, stud shank in slot and peg in socket (sliding fit)
    "fit_drop": 0.4,             # per-side clearance, stud head through the round hole (drop-in)
    "fit_axial": 0.3,            # play between the stud head and the inside of the frame's plastic
    "stud_head_h": 1.2,          # straight part of the stud head above its 45 degree underside
    "plug_clear": 1.5,           # clearance round the DC plug body in its window (jack_known = 1 only)
    "cable_bend_len": 16.0,      # window length beyond the DC plug for the cable to turn (jack_known = 1 only)
    "cable_clear": 1.0,          # the cable grip is this much wider than the cable
    "cable_floor_t": 3.0,        # floor left against the wall under the port bay where it crosses the bottom band
    # ---------------- button lever (flexure) ----------------
    "lever_a": 24.0,             # flexure centre to button centre
    "lever_w": 20.0,             # lever width (wide enough for a stop collar round the 14.9 mm button)
    "lever_t": 5.0,              # thickness of the rigid part of the lever
    "lever_wall": 5.0,           # solid wall left each side of the lever slot
    "paddle_pin_dia": 8.0,       # diameter of the pin that presses the button (kept at least 1.5 smaller than the button)
    "flex_len": 14.0,            # length of the thin flexing leaf
    "flex_t": 1.2,               # thickness of the leaf (6 layers of 0.2)
    "slot_gap": 1.0,             # printed-in-place gap round the lever
    "btn_rest_gap": 0.8,         # gap between paddle and button at rest (so it never holds the button down)
    "btn_stop_margin": 0.5,      # extra travel before the stop collar meets the frame's back
    "tab_gap": 3.5,              # gap between the finger tab and the frame edge (raised automatically for a top exit)
    "tab_t": 7.0,                # finger tab thickness
    "tab_w": 20.0,               # finger tab width
    "tab_height": 24.0,          # how far the tab stands off the wall; keep under wall_clearance + frame_depth
    "mat_E": 2000.0,             # tensile modulus used for the force estimate, MPa (PETG; PLA is about 2600)
    # ---------------- what to output ----------------
    "show": 0,                   # 0 = the printable plate.  1 = plate + mock frame seated.  2 = mock frame in the
                                 # raised entry position.  3 = seated with the lever pressed.  4 = mock frame alone.
                                 # (1-4 are check views, never print them)
}

# Parameters the part depends on that nobody has measured yet (a flat scan gives no depths).  Delete a name from this
# list when you have typed its caliper value into P.  The part is NOT ready to print while a name in the first
# group is still here.
UNMEASURED = [
    # needed by the plate itself
    "keyhole_wall_t", "keyhole_depth", "keyhole_surface_drop",
    "power_btn_proud", "power_btn_travel", "power_btn_force",
    "plug_proud", "rim_drop", "frame_depth",
    # needed only if you turn the feature on (use_stand_peg = 1 / jack_known = 1)
    "stand_socket_dia", "stand_socket_depth", "stand_surface_drop",
    "jack_x", "jack_y", "jack_z", "jack_dir", "plug_body_dia", "plug_body_len", "cable_dia",
    # only used by the stand-in frame in the check views
    "recess_depth", "frame_mass_g",
]

PURPOSE = {
    "for": "a wall-mount back plate a 10.1 inch digital photo frame hooks onto by its rear landscape keyhole slot, "
           "with a flexure lever to press the rear power button and an open bay for its ports and cable",
    "modelled_on": "the frame's own one-screw keyhole wall hanging (no bought back plate exists for this frame)",
    "holds": [{"body": "frame", "mass_g": 700}],
    "mounts": [{"body": "wall", "by": "tape"}],
    "material": "PETG",
}


# ------------------------------------------------------------------ helpers
def _dir(deg):
    r = math.radians(deg)
    return (round(math.cos(r), 9), round(math.sin(r), 9))


def _strip(p, q, w):
    """2D strip with round ends from p to q, width w."""
    dx, dy = q[0] - p[0], q[1] - p[1]
    L = math.hypot(dx, dy)
    mid = ((p[0] + q[0]) / 2, (p[1] + q[1]) / 2)
    if L < 1e-6:
        return Pos(*mid) * Circle(w / 2)
    return Pos(*mid) * Rot(0, 0, math.degrees(math.atan2(dy, dx))) * SlotCenterToCenter(L, w)


def _cyl(r, h, x=0.0, y=0.0, z=0.0):
    return Pos(x, y, z) * Cylinder(r, h, align=(Align.CENTER, Align.CENTER, Align.MIN))


def _area(sk):
    try:
        return float(sum(f.area for f in sk.faces()))
    except Exception:
        return 0.0


def _ivol(a, b):
    try:
        r = a & b
        if r is None:
            return 0.0
        return float(sum(s.volume for s in r.solids()))
    except Exception:
        return 0.0


def _rect(x0, x1, y0, y1):
    """2D rectangle from its corners."""
    return Pos((x0 + x1) / 2, (y0 + y1) / 2) * Rectangle(abs(x1 - x0), abs(y1 - y0))


def _derived():
    D = {}
    T = P["wall_clearance"]
    D["T"] = T
    D["pw"] = P["frame_width"] - 2 * P["plate_inset"]
    D["ph"] = P["frame_height"] - 2 * P["plate_inset"]
    ky = P["frame_height"] / 2 - P["keyhole_from_top"]
    if P["keyhole_spacing"] > 0.01:
        xs = [P["keyhole_x_offset"] - P["keyhole_spacing"] / 2, P["keyhole_x_offset"] + P["keyhole_spacing"] / 2]
    else:
        xs = [P["keyhole_x_offset"]]
    D["studs"] = [(x, ky) for x in xs]
    D["ky"] = ky
    # lever geometry along u (from the button towards the exit edge)
    ang = int(P["btn_exit_dir"]) % 360
    if ang not in (0, 90, 180, 270):
        ang = 90
    bx, by = P["power_btn_x"], P["power_btn_y"]
    hw, hh, fw2, fh2 = D["pw"] / 2, D["ph"] / 2, P["frame_width"] / 2, P["frame_height"] / 2
    ue_p, ue_f = {0: (hw - bx, fw2 - bx), 90: (hh - by, fh2 - by),
                  180: (hw + bx, fw2 + bx), 270: (hh + by, fh2 + by)}[ang]
    gap = P["tab_gap"]
    if ang == 90:   # the frame arrives keyhole_slide higher than it ends up: the tab must be clear of that
        gap = max(gap, P["keyhole_slide"] + 1.5)
    D.update(ang=ang, ue_p=ue_p, ue_f=ue_f, gap=gap)
    D["u0"] = -P["lever_a"] - P["flex_len"] / 2             # where the leaf leaves the plate
    D["us"] = D["u0"] + P["flex_len"]                        # where the rigid lever starts
    D["ut"] = ue_f + gap + P["tab_t"]                        # outer face of the finger tab
    # paddle heights above the wall face (h = wall_clearance - Z)
    pin_top = min(T - P["power_btn_proud"] - P["btn_rest_gap"], T - 0.2)
    touch = (T - P["power_btn_proud"]) - pin_top             # paddle travel before it touches the button
    stroke = touch + P["power_btn_travel"]                   # paddle travel to click
    # the stop collar tilts with the lever, so its outer rim arrives first: allow for that
    tilt = (P["lever_a"] + P["lever_w"] / 2) / P["lever_a"]
    D.update(pin_top=pin_top, touch=touch, stroke=stroke, h_stop=T - (stroke + P["btn_stop_margin"]) * tilt)
    D["th_work"] = stroke / P["lever_a"]
    D["th_stop"] = (stroke + P["btn_stop_margin"]) / P["lever_a"]
    D["pin_r"] = max(1.5, min(P["paddle_pin_dia"], P["power_btn_dia"] - 1.5) / 2)
    D["col_ri"] = (P["power_btn_dia"] + 1.5) / 2             # the stop collar lands on the frame's back, outside the button
    D["col_ro"] = P["lever_w"] / 2
    # port bay: the opening over the rectangular recess.  The frame arrives keyhole_slide higher, so it reaches up by that
    m = P["recess_margin"]
    bx0, bx1 = P["recess_x"] - P["recess_w"] / 2 - m, P["recess_x"] + P["recess_w"] / 2 + m
    by0 = P["recess_y"] - P["recess_h"] / 2 - m
    by1 = P["recess_y"] + P["recess_h"] / 2 + m + P["keyhole_slide"]
    yw0 = max(by0, -hh + P["rim_w"])                          # right through above this line, a floor is left below it
    D.update(bay=(bx0, bx1, by0, by1), yw0=yw0)
    # speaker opening, carried out to the nearer side edge of the plate so the sound has somewhere to go
    m = P["speaker_margin"]
    sx0, sx1 = P["speaker_x"] - P["speaker_w"] / 2 - m, P["speaker_x"] + P["speaker_w"] / 2 + m
    sy0, sy1 = P["speaker_y"] - P["speaker_h"] / 2 - m, P["speaker_y"] + P["speaker_h"] / 2 + m
    if P["speaker_x"] >= 0:
        sx1 = max(sx1, hw + 2)
    else:
        sx0 = min(sx0, -hw - 2)
    if hh - sy1 < 6.0:                                        # a sliver would be left above it: take that away too
        sy1 = hh + 2
    if sy0 + hh < 6.0:
        sy0 = -hh - 2
    D["spk"] = (sx0, sx1, sy0, sy1)
    # rubber plugs the plate must clear (a blind pocket each); the landscape one is the peg's socket if the peg is on
    plugs = [(P["plug2_x"], P["plug2_y"])]
    if not P["use_stand_peg"]:
        plugs.append((P["stand_socket_x"], P["stand_socket_y"]))
    D["plugs"] = plugs
    # DC plug (only when the jack has been found)
    jd = _dir(P["jack_dir"])
    J = (P["jack_x"], P["jack_y"])
    Lw = P["plug_body_len"] + P["cable_bend_len"]
    D.update(jd=jd, J=J, Lw=Lw)
    D["cw"] = P["cable_dia"] + P["cable_clear"]
    D["ch_depth"] = T - P["cable_floor_t"]
    return D


def _window2d(D, grow):
    """Through-window for the DC plug body and the cable's first bend (used when jack_known = 1)."""
    Lw, jd, J = D["Lw"], D["jd"], D["J"]
    c = (J[0] + jd[0] * (Lw - 2) / 2, J[1] + jd[1] * (Lw - 2) / 2)
    one = Pos(*c) * Rot(0, 0, P["jack_dir"]) * Rectangle(Lw + 2 + 2 * grow, P["plug_body_dia"] + 2 * P["plug_clear"] + 2 * grow)
    # the plug rides on the frame, so it arrives keyhole_slide higher: the window covers both positions
    return one + Pos(0, P["keyhole_slide"]) * one


def _lever_local(D):
    """The lever in its own frame: u = +X from the button towards the exit edge, h = +Z up from the wall face."""
    lw, lt, tf = P["lever_w"], P["lever_t"], P["flex_t"]
    u0, us, ut = D["u0"], D["us"], D["ut"]
    flex = Pos(u0 - 2 + (P["flex_len"] + 4) / 2, 0, tf / 2) * Box(P["flex_len"] + 4, lw, tf)
    lever = Pos((us + ut) / 2, 0, lt / 2) * Box(ut - us, lw, lt)
    # root blends: the leaf thickens into the plate and into the rigid lever instead of meeting a sharp corner
    for pts in (((u0 - 0.1, tf - 0.01), (u0 + 2.0, tf - 0.01), (u0 - 0.1, tf + 2.0)),
                ((us + 0.1, tf - 0.01), (us + 0.1, tf + 2.0), (us - 2.0, tf - 0.01))):
        flex += extrude(Plane.XZ * Polygon(*pts, align=None), amount=lw / 2, both=True)
    lever += _cyl(D["pin_r"], D["pin_top"])
    r_o, r_i = D["col_ro"], D["col_ri"]
    if D["h_stop"] > lt + 0.4 and r_o - r_i >= 1.2 and r_i > D["pin_r"] + 0.6:
        lever += _cyl(r_o, D["h_stop"] - lt + 0.2, z=lt - 0.2) - _cyl(r_i, D["h_stop"] - lt + 1.0, z=lt)
    lever += Pos(D["ue_f"] + D["gap"] + P["tab_t"] / 2, 0, P["tab_height"] / 2) * Box(P["tab_t"], P["tab_w"], P["tab_height"])
    return flex, lever                                       # the bending leaf, and everything that moves rigidly


def _lever_loc(D):
    return Pos(P["power_btn_x"], P["power_btn_y"], 0) * Rot(0, 0, D["ang"])


def _plate(D):
    """The plate in working coordinates (X, Y as the datum, h = wall_clearance - Z upwards). build() mirrors it
    about the XZ plane, which turns this into the true right-handed part lying wall-face-down on the bed."""
    T, pw, ph, rim = D["T"], D["pw"], D["ph"], P["rim_w"]
    bx, by, ang = P["power_btn_x"], P["power_btn_y"], D["ang"]
    hw, hh = pw / 2, ph / 2
    warn = []
    loc = _lever_loc(D)

    # ---- 2D layout: an outer band plus one carrier per feature, everything else left open for air
    outline = RectangleRounded(pw, ph, P["corner_r"])
    body = outline - RectangleRounded(pw - 2 * rim, ph - 2 * rim, 4.0)
    body += Pos(0, D["ky"]) * Rectangle(pw, P["rail_w"])                              # keyhole rail
    carrier_w = P["lever_w"] + 2 * P["slot_gap"] + 2 * P["lever_wall"]
    ua, ub = D["u0"] - 2 - P["lever_wall"] - 2, D["ue_p"] + 2                         # the carrier only runs beside the lever
    body += loc * (Pos((ua + ub) / 2, 0) * Rectangle(ub - ua, carrier_w))
    sx, sy = P["stand_socket_x"], P["stand_socket_y"]
    if P["use_stand_peg"]:
        edge_y = -hh if sy <= 0 else hh
        body += Pos(sx, (sy + edge_y) / 2) * Rectangle(22, abs(sy - edge_y)) + Pos(sx, sy) * Circle(P["stand_socket_dia"] / 2 + 8)
    bx0, bx1, by0, by1 = D["bay"]
    yw0 = D["yw0"]
    bay = _rect(bx0, bx1, yw0, by1)                                                   # cut right through
    floor = _rect(bx0, bx1, -hh - 2, yw0 + 1) if yw0 > -hh + 0.5 else None            # cut down to a floor on the wall
    if floor is not None:
        body += _rect(bx0 - 5, bx1 + 5, -hh, yw0)                                     # make sure the floor has walls beside it
    window = _window2d(D, 0) if P["jack_known"] else None
    if window is not None:
        body += _window2d(D, 5)
    body = body & outline
    plate = extrude(body, T)

    # ---- hooks: mushroom studs for the keyholes (or pilot holes for screws), lens peg for the stand socket
    rs = P["keyhole_slot_w"] / 2 - P["fit_slide"]
    rh = P["keyhole_head_dia"] / 2 - P["fit_drop"]
    cone_h = rh - rs
    neck = P["keyhole_wall_t"] + P["fit_axial"]
    h0 = T + P["keyhole_surface_drop"]
    for (kx, kyy) in D["studs"]:
        if abs(kx) > hw - 6 or abs(kyy) > hh - 6:
            warn.append(f"keyhole stud at ({kx:.1f}, {kyy:.1f}) is at or beyond the plate edge: reduce plate_inset")
        if P["keyhole_surface_drop"] > 0.01:
            plate += _cyl(rh + 3, P["keyhole_surface_drop"] + 0.01, kx, kyy, T - 0.01)
        if int(P["stud_mode"]) == 0:
            plate += _cyl(rs, neck + cone_h + P["stud_head_h"] + 0.5, kx, kyy, h0 - 0.5)
            plate += Pos(kx, kyy, h0 + neck) * Cone(rs, rh, cone_h, align=(Align.CENTER, Align.CENTER, Align.MIN))
            plate += _cyl(rh, P["stud_head_h"] - 0.4, kx, kyy, h0 + neck + cone_h)
            plate += Pos(kx, kyy, h0 + neck + cone_h + P["stud_head_h"] - 0.4) * Cone(rh, rh - 0.4, 0.4, align=(Align.CENTER, Align.CENTER, Align.MIN))
    stud_len = neck + cone_h + P["stud_head_h"]
    if int(P["stud_mode"]) == 0 and stud_len > P["keyhole_depth"] - 0.3:
        warn.append(f"stud is {stud_len:.1f} long but keyhole_depth is only {P['keyhole_depth']:.1f}")
    if rh - P["keyhole_slot_w"] / 2 < 0.8:
        warn.append("the stud head is barely wider than the slot: it would pull through")
    if P["use_stand_peg"]:
        r = P["stand_socket_dia"] / 2 - P["fit_slide"]
        if P["keyhole_slide"] >= 2 * r - 1.5:
            warn.append("keyhole_slide is nearly as large as the stand socket: no peg added")
        else:
            lens = (Pos(sx, sy) * Circle(r)) & (Pos(sx, sy + P["keyhole_slide"]) * Circle(r))
            hp = T + P["stand_surface_drop"]
            peg_len = max(2.0, P["stand_socket_depth"] - 1.5)
            if P["stand_surface_drop"] > 0.01:
                plate += _cyl(r + 4, P["stand_surface_drop"] + 0.01, sx, sy, T - 0.01)
            peg = Pos(0, 0, hp - 0.5) * extrude(lens, peg_len + 0.5)
            try:
                peg = chamfer(peg.edges().group_by(Axis.Z)[-1], 0.8)
            except Exception:
                pass
            plate += peg
    if P["rim_drop"] > 0.01:                                                           # anti-rock pads at the corners
        for cx in (-1, 1):
            for cy in (-1, 1):
                plate += Pos(cx * (hw - 11), cy * (hh - 11), T - 0.01 + (P["rim_drop"] + 0.01) / 2) * Box(16, 16, P["rim_drop"] + 0.01)

    # ---- cuts
    u0 = D["u0"]
    half = P["lever_w"] / 2 + P["slot_gap"]
    corridor2d = Pos((u0 + D["ue_p"] + 8) / 2, 0) * Rectangle(D["ue_p"] + 8 - u0, 2 * half)
    plate -= loc * (Pos(0, 0, -1) * extrude(corridor2d, T + 60))
    plate -= Pos(0, 0, -1) * extrude(bay, T + 60)                                      # port bay, right through
    h_floor = P["cable_floor_t"]
    if floor is not None:
        plate -= Pos(0, 0, h_floor) * extrude(floor, T + 60)                           # ... and down to the floor below it
    if window is not None:
        plate -= Pos(0, 0, -1) * extrude(window, T + 2)                                # DC plug window, right through
    spk = _rect(*D["spk"])
    plate -= Pos(0, 0, -1) * extrude(spk, T + 60)                                      # speaker opening, right through
    relief_r = P["plug_ring_dia"] / 2 + 2.0
    relief_d = min(T - 1.5, max(0.0, P["plug_proud"]) + 2.0)                           # 2 mm spare: plug_proud is still a guess
    reliefs = None
    for (px, py) in D["plugs"]:                                                        # blind pockets over the rubber plugs
        r2d = _strip((px, py), (px, py + P["keyhole_slide"]), 2 * relief_r)
        plate -= Pos(0, 0, T - relief_d) * extrude(r2d, relief_d + 60)
        reliefs = r2d if reliefs is None else reliefs + r2d
    hole_d = P["wall_screw_d"] + 0.5
    cb_d = P["wall_screw_head_d"] + 1.0
    z0 = P["wall_screw_seat_t"]
    z1 = z0 + (cb_d - hole_d) / 2
    ys = hh - rim / 2
    screw_pts = [(-P["wall_screw_spacing"] / 2, ys), (P["wall_screw_spacing"] / 2, ys),
                 (P["wall_screw_bottom_xa"], -ys), (P["wall_screw_bottom_xb"], -ys)]
    slot_len = max(0.01, P["wall_screw_slot"])
    screws2d = None
    for (px, py) in screw_pts:
        small = Pos(px, py) * SlotCenterToCenter(slot_len, hole_d)
        big = Pos(px, py) * SlotCenterToCenter(slot_len, cb_d)
        plate -= Pos(0, 0, -1) * extrude(small, T + 2)
        plate -= loft([Pos(0, 0, z0) * small, Pos(0, 0, z1) * big])                    # 45 degree countersink
        plate -= Pos(0, 0, z1) * extrude(big, T)                                       # relief above the screw head
        screws2d = big if screws2d is None else screws2d + big
    if int(P["stud_mode"]) == 1:
        for (kx, kyy) in D["studs"]:
            plate -= _cyl(P["stud_screw_pilot_d"] / 2, min(10.0, T - 1.5) + 1, kx, kyy, T - min(10.0, T - 1.5))

    # ---- the lever, printed in place inside its slot
    flex, rigid = _lever_local(D)
    plate += loc * flex
    plate += loc * rigid

    # ---- cable grip: three staggered posts on the floor under the port bay (the cable is pressed between them)
    cw = D["cw"]
    cex = P["cable_exit_x"]
    n_posts = 0
    if floor is not None:
        prot = cw - (P["cable_dia"] - 0.3)
        y = yw0 - 4.5
        while y > -hh + 3.0 and n_posts < 3:
            off = (1 if n_posts % 2 == 0 else -1) * (cw / 2 + 2.5 - prot)
            plate += _cyl(2.5, D["ch_depth"] + 0.2, cex + off, y, h_floor - 0.2)
            n_posts += 1
            y -= 7.0
        if n_posts < 3:
            warn.append("the floor under the port bay is too short for three cable posts: widen rim_w")
        if not (bx0 + 6 <= cex <= bx1 - 6):
            warn.append(f"cable_exit_x {cex:.1f} is outside the port bay ({bx0 + 6:.1f} .. {bx1 - 6:.1f})")

    # ---- self-checks that depend on the measured positions
    corr_g = loc * corridor2d
    bay_all = bay if floor is None else bay + floor
    cutlist = [("port bay", bay_all), ("DC plug window", window), ("wall screw holes", screws2d),
               ("speaker opening", spk), ("rubber plug pockets", reliefs)]
    for name, sk in cutlist:
        if sk is not None and _area(corr_g & sk) > 0.01:
            warn.append(f"button lever slot collides with the {name}: move the exit edge or that feature")
    studs2d = None
    for (kx, kyy) in D["studs"]:
        c = Pos(kx, kyy) * Circle(rh + 2)
        studs2d = c if studs2d is None else studs2d + c
    for name, sk in [("button lever slot", corr_g)] + cutlist:
        if sk is not None and _area(studs2d & sk) > 0.01:
            warn.append(f"a keyhole stud collides with the {name}")
    if P["use_stand_peg"]:
        pegc = Pos(sx, sy) * Circle(P["stand_socket_dia"] / 2 + 2)
        for name, sk in (("button lever slot", corr_g), ("port bay", bay_all), ("DC plug window", window), ("speaker opening", spk)):
            if sk is not None and _area(pegc & sk) > 0.01:
                warn.append(f"the stand peg collides with the {name}")
    for name, sk in (("port bay", bay_all), ("DC plug window", window), ("speaker opening", spk), ("rubber plug pockets", reliefs)):
        if sk is not None and _area(screws2d & sk) > 0.01:
            warn.append(f"a wall screw hole collides with the {name}: move wall_screw_spacing / wall_screw_bottom_x*")
    for (px, py) in screw_pts:
        if abs(px) > hw - cb_d / 2 - slot_len / 2 - 2:
            warn.append(f"wall screw at X {px:.0f} is off the plate")
    # how much plate is left outside the lever slot (the button sits close to a corner of the frame)
    side_wall = {0: hh - abs(by), 180: hh - abs(by), 90: hw - abs(bx), 270: hw - abs(bx)}[ang] - half
    if side_wall < 3.0:
        warn.append(f"only {side_wall:.1f} mm of plate is left outside the button lever slot: reduce plate_inset")
    if ang in (0, 180) and P["power_btn_proud"] > 0 and P["keyhole_slide"] + P["power_btn_dia"] / 2 > half:
        warn.append("with a side exit the proud button is dragged across the plate as the frame slides down onto the stud: "
                    "use btn_exit_dir 90 or 270")
    if D["col_ro"] - D["col_ri"] < 1.2:
        warn.append(f"lever is too narrow for a stop collar round the {P['power_btn_dia']:.1f} mm button: "
                    f"make lever_w at least {2 * (D['col_ri'] + 1.2):.1f}")
    cuts = corr_g + bay + spk + screws2d                                               # openings in the WALL face
    if window is not None:
        cuts += window
    pad_w, pad_l = rim - 2, 70.0
    pads = [("left upper", -(hw - rim / 2), pad_l / 2 + 2.5, pad_w, pad_l), ("left lower", -(hw - rim / 2), -(pad_l / 2 + 2.5), pad_w, pad_l),
            ("right upper", hw - rim / 2, pad_l / 2 + 2.5, pad_w, pad_l), ("right lower", hw - rim / 2, -(pad_l / 2 + 2.5), pad_w, pad_l),
            ("top centre", 0.0, hh - rim / 2, pad_l, pad_w)]
    pads_ok = [name for (name, cx, cy, w, l) in pads if _area((Pos(cx, cy) * Rectangle(w, l)) & cuts) < 0.01 and abs(cy) + l / 2 <= hh]
    if P["jack_known"]:
        if P["jack_z"] + P["plug_body_dia"] / 2 > T - 0.3:
            warn.append(f"plug needs {P['jack_z'] + P['plug_body_dia'] / 2:.1f} behind the frame but wall_clearance is {T:.1f}")
    if D["pin_top"] <= P["lever_t"] + 0.2:
        warn.append("button stands so proud that the paddle pin vanishes into the lever: increase wall_clearance")
    lift_at_edge = D["th_stop"] * (D["ue_f"] + P["lever_a"])
    if P["lever_t"] + lift_at_edge > T + P["rim_drop"] - 0.3:
        warn.append("pressed lever would touch the frame's back before the button clicks: shorten the lever or raise wall_clearance")
    tab_h_eff = 0.75 * P["tab_height"]
    if D["th_stop"] * P["tab_height"] > D["gap"] - 0.8:
        warn.append("finger tab would touch the frame edge when pressed: increase tab_gap")
    if P["tab_height"] > T + P["frame_depth"]:
        warn.append("finger tab stands in front of the frame's glass: reduce tab_height")

    # ---- numbers worth reporting
    k = P["mat_E"] * (P["lever_w"] * P["flex_t"] ** 3 / 12) / P["flex_len"]            # N mm per radian
    strain_w = P["flex_t"] * D["th_work"] / (2 * P["flex_len"])
    strain_s = P["flex_t"] * D["th_stop"] / (2 * P["flex_len"])
    f_tab = (P["power_btn_force"] * P["lever_a"] + k * D["th_work"]) / tab_h_eff
    print(f"plate {pw:.0f} x {ph:.0f} x {T:.1f} mm; adhesive pad areas clear: {len(pads_ok)}/{len(pads)} ({', '.join(pads_ok)}; each {pad_w:.0f} x {pad_l:.0f})")
    print(f"lever: paddle moves {D['touch']:.2f} to touch + {P['power_btn_travel']:.2f} to click = {D['stroke']:.2f} mm; "
          f"rotation {math.degrees(D['th_work']):.1f} deg; tab tip moves {D['th_work'] * P['tab_height']:.1f} mm towards the frame edge (gap {D['gap']:.1f})")
    print(f"leaf strain {100 * strain_w:.2f} % working, {100 * strain_s:.2f} % at the stop (rest 0 %); "
          f"finger force about {f_tab:.1f} N pressing {tab_h_eff:.0f} mm off the wall (button {P['power_btn_force']:.1f} N, E {P['mat_E']:.0f} MPa)")
    print(f"stud: shank {2 * rs:.2f} in a {P['keyhole_slot_w']:.2f} slot, head {2 * rh:.2f} through a {P['keyhole_head_dia']:.2f} hole, length {stud_len:.2f}; "
          f"port bay opening {bx1 - bx0:.1f} x {by1 - yw0:.1f} with a {P['cable_floor_t']:.1f} floor below it, {n_posts} cable posts; "
          f"plug pockets {relief_d:.1f} deep")
    # the frame hangs on its stud(s) only: can the lever click the button without pushing the frame off the wall?
    arm = D["ky"] - by
    if arm > 1.0:
        hold = P["frame_mass_g"] / 1000 * 9.81 * (P["frame_depth"] / 2) / arm
        if P["power_btn_force"] > hold:
            print(f"NOTE: the button needs about {P['power_btn_force']:.1f} N but the hanging frame only resists about {hold:.1f} N there "
                  f"(it hangs from Y = {D['ky']:.0f}, the button is at Y = {by:.0f}): steady that corner of the frame with a thumb while pressing the tab")
    for w in warn:
        print("WARNING: " + w)
    if not warn:
        print("no layout warnings")
    if UNMEASURED:
        print("UNMEASURED (placeholders, not ready to print): " + ", ".join(UNMEASURED))
    return plate


def _mock(D, dy=0.0):
    """A stand-in frame (flat back assumed) with what the scan found on its back, its button and, if the jack is
    known, the DC plug, in working coordinates."""
    T, fd = D["T"], P["frame_depth"]
    fr = Pos(0, 0, T + fd / 2) * Box(P["frame_width"], P["frame_height"], fd)
    s = P["keyhole_slide"]
    wt, kd = P["keyhole_wall_t"], P["keyhole_depth"]
    ends = [((kx, ky - s), (kx, ky)) for (kx, ky) in D["studs"]]
    ends.append(((P["portrait_keyhole_x"], P["portrait_keyhole_y"]), (P["portrait_keyhole_x"] + s, P["portrait_keyhole_y"])))
    for (a, b) in ends:
        kh = Pos(*a) * Circle(P["keyhole_head_dia"] / 2) + _strip(a, b, P["keyhole_slot_w"])
        fr -= Pos(0, 0, T - 0.5) * extrude(kh, wt + 0.5)
        fr -= Pos(0, 0, T + wt) * extrude(_strip(a, b, P["keyhole_head_dia"] + 2), kd - wt)
    if P["use_stand_peg"]:
        fr -= _cyl(P["stand_socket_dia"] / 2, P["stand_socket_depth"] + 0.5, P["stand_socket_x"], P["stand_socket_y"], T - 0.5)
    fr -= Pos(P["recess_x"], P["recess_y"], T - 0.5) * extrude(Rectangle(P["recess_w"], P["recess_h"]), P["recess_depth"] + 0.5)
    for (px, py) in D["plugs"]:                                                        # rubber plugs, standing proud
        fr += _cyl(P["plug_ring_dia"] / 2, max(0.0, P["plug_proud"]) + 0.5, px, py, T - max(0.0, P["plug_proud"]))
    plug = None
    if P["jack_known"]:
        jd, J, pl = D["jd"], D["J"], P["plug_body_len"]
        plug = Pos(J[0] + jd[0] * pl / 2, J[1] + jd[1] * pl / 2, T - P["jack_z"]) * Rot(0, 0, P["jack_dir"]) * Rot(0, 90, 0) * Cylinder(P["plug_body_dia"] / 2, pl)
        fr -= Pos(J[0] + jd[0] * pl / 2, J[1] + jd[1] * pl / 2, T - P["jack_z"]) * Rot(0, 0, P["jack_dir"]) * Rot(0, 90, 0) * Cylinder(P["plug_body_dia"] / 2 + 0.3, pl + 4)
        plug = Pos(0, dy, 0) * plug
    bx, by, pr = P["power_btn_x"], P["power_btn_y"], P["power_btn_proud"]
    fr -= _cyl(P["power_btn_dia"] / 2, max(-pr, 0) + 3.5, bx, by, T - 0.5)                      # the button's hole
    btn = _cyl(P["power_btn_dia"] / 2 - 0.3, max(pr, 0) + 1.0 + max(-pr, 0), bx, by, T - pr)
    return Pos(0, dy, 0) * fr, Pos(0, dy, 0) * btn, plug


def _to_print(shape):
    return mirror(shape, about=Plane.XZ)


def build():
    D = _derived()
    plate = _plate(D)
    n = len(plate.solids())
    print(f"solids in the plate: {n}" + ("" if n == 1 else "  <-- expected 1: something has been cut loose"))
    out = _to_print(plate)
    bb = out.bounding_box()
    sx, sy, sz = bb.max.X - bb.min.X, bb.max.Y - bb.min.Y, bb.max.Z - bb.min.Z
    fits = sx <= 250 and sy <= 250 and sz <= 255
    print(f"printed size {sx:.1f} x {sy:.1f} x {sz:.1f} mm; Bambu X2D single-nozzle volume 256 x 256 x 260: {'fits flat, no rotation' if fits else 'DOES NOT FIT with 3 mm margin - increase plate_inset or pick another btn_exit_dir'}")
    show = int(P["show"])
    if show == 0:
        return out
    if show == 4:                                            # the stand-in frame alone, seated: a reference for fit checks
        return _to_print(_mock(D, 0.0)[0])

    # ---- check views: the plate with a stand-in frame
    s = P["keyhole_slide"]
    fr, btn, plug = _mock(D, s if show == 2 else 0.0)
    fr_seated, btn_seated, plug_seated = _mock(D, 0.0)
    fr_entry, btn_entry, plug_entry = _mock(D, s)
    print(f"overlap plate/frame seated: {_ivol(plate, fr_seated):.3f} mm3 (want 0)")
    print(f"overlap plate/frame in the raised entry position: {_ivol(plate, fr_entry):.3f} mm3 (want 0)")
    print(f"overlap plate/button seated: {_ivol(plate, btn_seated):.3f}, at entry: {_ivol(plate, btn_entry):.3f} mm3 (want 0)")
    if plug_seated is not None:
        print(f"overlap plate/plug seated: {_ivol(plate, plug_seated):.3f}, at entry: {_ivol(plate, plug_entry):.3f} mm3 (want 0)")
    else:
        print("DC plug not modelled (jack_known = 0): the port bay is simply left open")
    if int(P["stud_mode"]) == 1:
        print("stud_mode 1: the screw is not modelled, so the next two figures read 0")
    print(f"pull the seated frame 1 mm off the wall: overlap {_ivol(plate, Pos(0, 0, 1.0) * fr_seated):.3f} mm3 (want > 0 = the stud holds it)")
    print(f"push the seated frame 1 mm further down: overlap {_ivol(plate, Pos(0, -1.0, 0) * fr_seated):.3f} mm3 (want > 0 = it rests on the stud)")
    if show == 3:
        loc = _lever_loc(D)
        flex, rigid = _lever_local(D)
        flex, rigid = loc * flex, loc * rigid
        rest = plate - flex - rigid                                                    # the plate without its lever
        origin = loc * Pos(-P["lever_a"], 0, P["flex_t"] / 2)
        vdir = _dir(D["ang"] + 90)
        axis = Axis(origin.position, (vdir[0], vdir[1], 0))

        def pressed(th):
            m = rigid.rotate(axis, -math.degrees(th))
            if m.bounding_box().max.Z < rigid.bounding_box().max.Z:
                m = rigid.rotate(axis, math.degrees(th))
            return m
        for label, th in (("click", D["th_work"]), ("stop", D["th_stop"]), ("stop + 0.3 mm", D["th_stop"] + 0.3 / P["lever_a"])):
            m = pressed(th)
            print(f"lever at {label}: paddle lifted {th * P['lever_a']:.2f} mm (touches the button at {D['touch']:.2f}); "
                  f"overlap with the frame body {_ivol(m, fr_seated):.3f} mm3, with the rest of the plate {_ivol(m, rest):.3f} mm3")
        plate = rest + pressed(D["th_work"])
    parts = []
    for shp, label in ((plate, "plate"), (fr, "frame"), (btn, "button"), (plug, "plug")):
        if shp is None:
            continue
        m = _to_print(shp)
        m.label = label
        parts.append(m)
    return Compound(children=parts)


def use():
    """As used: the plate's wall face on a vertical wall (the XZ plane, Z up), the frame hanging on it."""
    D = _derived()
    stand = Rot(-90, 0, 0)
    plate = stand * _to_print(_plate(D))
    plate.label = "plate"
    fr, _, _ = _mock(D, 0.0)
    frame = stand * _to_print(fr)
    frame.label = "held:frame"
    wall = Pos(0, -10, 0) * Box(500, 20, 400)
    wall.label = "world:wall"
    return Compound(children=[plate, frame, wall])
