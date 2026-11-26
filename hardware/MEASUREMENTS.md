# Frame back plate — what the scan gave, and what still needs calipers

**Status, 2026-11-25: NOT ready to print.** Every position, diameter and width on the back of the frame now comes
from a flatbed scan of the real frame. A flat scan cannot give a single depth, so every depth and height in the
model is still a placeholder (list in section 4). The exported `frame_backplate.stl` / `.3mf` / `.step` are built
from scanned positions plus placeholder depths: use them to look at, not to print.

The DC power jack is **not on the back** in the scan. Its position is unknown and nothing in the model depends on it.

## 1. Datum

- Frame face down, landscape, the right way up (top edge away from you).
- **Origin** = centre of the back. **X** = to your right as you look at the back. **Y** = towards the top edge.
  **Z** = up out of the back, towards where the wall will be.
- **Z = 0** is the flat plastic surface of the back. Ignore the two grey rubber plugs when you lay a ruler across it:
  how far they stand above the plastic is its own parameter (`plug_proud`). "Drops" are positive numbers going
  into the frame.
- From edges: `x = distance_from_left - frame_width / 2`, `y = frame_height / 2 - distance_from_top`.

## 2. How the scan was read

- `scan/scan.pdf` holds one 2480 x 3508 px image on an A4 page = **300 dpi, 0.08467 mm per pixel**. (The PDF's page
  box is rounded to 595 x 841 pt, which would give 0.0846; the difference is 0.1 %.) There is no ruler in the scan,
  so the scale along the scanner's travel is only as good as the scanner: allow **0.5 % (1.3 mm over the frame's
  width)**. Check: the scan gives 261.2 x 179.5 against the retailer's 260 x 180.
- **Orientation.** The frame lies a quarter turn round: **its top edge is the LEFT edge of the scan.** Two things
  agree on this: (a) the keyhole in the middle of the scan's left edge has its narrow slot pointing at that edge,
  round hole further in, so the frame hangs from it with that edge up; the other keyhole (top of the scan) points
  its slot at a short edge, so it is the portrait one; (b) the label, the "Jackson" logo and "PO: 16519" all read
  upright when that edge is up.
- **No mirroring.** A scanner sees the back the way you do when you look at it (the text is readable), so datum
  +X is up the page and +Y is to the left: `X = -(row - 1529.7) x 0.08467`, `Y = -(column - 1052.4) x 0.08467`,
  after taking out a 0.10 degree tilt.
- **Two edges are missing.** The frame was pushed into the scanner's corner and its left and top edges fall just
  outside the scanned area (about 0.6 and 1.1 mm). The outer size is therefore the back cover's parting line
  (257.33 x 175.53, visible on all four sides) plus the 1.95 mm rim measured on the two visible sides, taken twice.
  The origin is the centre of the parting line.
- Accuracy: +/-0.15 mm for sharp hole edges (keyholes, button, screws), +/-0.3 mm for positions, worse where noted.
  Everything on a centre line (keyhole, plugs, middle screws) sits 0.3-0.4 mm off zero in the same direction: that
  is inside the accuracy, and it has been left as measured.

`renders/scan_features_detected.png` shows what was detected; `renders/scan_overlay.png` shows the plate, sliced
from the exported STL, drawn over the scan at 1:1.

## 3. Measured from the scan (2026-11-25)

| What | Value (mm) | Parameter(s) | Accuracy |
|---|---|---|---|
| Frame outer width x height | 261.2 x 179.5 (visible: 260.1 x 178.8) | `frame_width`, `frame_height` | +/-0.7, +/-0.5 |
| Back cover parting line | 257.33 x 175.53, rim 1.95 | — | +/-0.2 |
| **Landscape keyhole** (one only), round hole centre | (-0.37, +65.13), dia 8.42 | `keyhole_head_dia` 8.4 | +/-0.15 |
| — slot width | 4.50 | `keyhole_slot_w` 4.5 | +/-0.15 |
| — slide (round hole centre to slot's closed-end centre) | 6.82 | `keyhole_slide` 6.8 | +/-0.2 |
| — closed-end centre (where the stud rests) | (-0.41, +71.95) = 17.8 below the top edge | `keyhole_x_offset` -0.4, `keyhole_from_top` 17.8, `keyhole_spacing` 0 | +/-0.3 |
| Portrait keyhole (not used) | round hole (106.01, -0.38) dia 8.34, slot 4.43 wide running 6.94 towards +X | `portrait_keyhole_x/y` | +/-0.2 |
| Grey rubber plug, bottom centre | centre (-0.37, -54.53); outer ring dia 12.33; grey plug about 9.4 | `stand_socket_x/y`, `plug_ring_dia` 12.3 | ring +/-0.2, plug +/-0.5 |
| Grey rubber plug, left centre | centre (-91.60, -0.30); outer ring dia 12.36; grey plug about 9.8 | `plug2_x/y` | same |
| **Power button** | centre (-104.97, -64.09); hole dia 14.85 (cap about 0.3 smaller) | `power_btn_x/y`, `power_btn_dia` 14.9 | +/-0.2 |
| **Rectangular recess** | X -78.9 .. -21.0, Y -78.0 .. -6.2 = 57.9 wide x 71.8 high, centre (-49.9, -42.1) | `recess_x/y/w/h` | sides +/-0.2; bottom end +/-1 (it fades out like a ramp) |
| — notch in its top wall | X -67 .. -59, 1.9 beyond the wall | — | +/-0.5 |
| **Speaker grille** (oval groove round it) | X 79.8 .. 109.9, Y 46.7 .. 66.6 = 30.1 x 19.8, centre (94.9, 56.6) | `speaker_x/y/w/h` | +/-0.4 |
| — holes | 87 holes of 0.7, field X 85.1 .. 104.4, Y 51.6 .. 61.3 | — | |
| Pinhole marked "R" (reset) | (-0.5, +52.0), dia 0.8 | — | +/-0.3 |
| Frame's own screws (dia 3.9 recesses) | corners (-120.6, +75.5), (+119.9, +75.6), (-120.4, -76.1), (+119.9, -76.4); sides (-120.4, -0.3), (+119.9, -0.4); top (-0.4, +77.6); bottom (+20.7, -78.3) | — | +/-0.3 |
| Label | X 14.6 .. 54.4, Y -30.0 .. -6.1 (39.8 x 23.9) | — | +/-0.3 |
| "Jackson" logo / "PO: 16519" | X -102 .. -56, Y 62 .. 69 / X 88 .. 104, Y -72 .. -68 | — | |

All values with full precision are in `scan_tools/scan_measurements.json`.

**What that means for the layout** (seen from behind, right way up): one keyhole top centre; speaker top right;
button bottom left, 25.6 mm from both edges; the recess left of centre, ending 11.7 mm above the bottom edge;
plugs bottom centre and left centre.

## 4. Still unmeasured — take these with calipers before printing

The same names are in the `UNMEASURED` list near the top of `frame_backplate.py`; the script prints that list on
every build. When you have measured one, type it into `P` and delete its name from the list.

### Needed by the plate as it is now

| Parameter | Placeholder | How to measure | What it sets |
|---|---|---|---|
| `keyhole_wall_t` | 2.0 | Thickness of the plastic lip beside the narrow slot of the landscape keyhole (what the stud head hooks behind). Hook a bent paperclip behind the lip through the round hole, mark it where it meets the back surface, measure hook to mark | length of the stud's neck |
| `keyhole_depth` | 7.0 | Depth rod straight down the round hole to whatever stops it | the stud must be 0.3 shorter than this (5.3 long now) |
| `keyhole_surface_drop` | 0 | Ruler across the back over the keyhole: gap under it at the keyhole (0 if it touches) | raises the stud |
| `power_btn_proud` | +0.5 | Ruler across the button: `+` gap under the ruler beside the button if the button holds the ruler up, `-` depth of the button face below the ruler if it is sunk | height of the paddle pin |
| `power_btn_travel` | 0.8 | Depth rod on the button face from a ruler laid across: reading pressed minus reading unpressed | lever stroke and its stop |
| `power_btn_force` | 3.0 N | Press the button with the frame standing on kitchen scales, read grams at the click, divide by 100 | finger force only |
| `plug_proud` | 1.5 | Ruler on the plastic beside a grey plug: how far the plug stands above it (0 if flush or sunk) | pocket depth over both plugs (now 3.5: fine up to about 3 proud) |
| `rim_drop` | 0 | Ruler across the back: gap under it about 25 mm in from each corner. The scan is sharp right to the corners, so this is probably 0 | anti-rock pads |
| `frame_depth` | 20 (retailer) | Front glass to the back surface, at an edge | the finger tab must stay below `wall_clearance + frame_depth` |

Also check with a ruler that the frame really is about 261 x 179.5: that tests the scan's scale in both directions.

### Needed only if you switch a feature on

| Parameter | Placeholder | How to measure |
|---|---|---|
| `stand_socket_dia`, `stand_socket_depth`, `stand_surface_drop` | 12.0, 8.0, 0 | Only for `use_stand_peg = 1`. Pull the bottom-centre grey plug out. If there is a round socket under it: its bore, its straight depth, and how far the surface round it sits below the back. If there is no socket (the plugs may just be wall bumpers) leave `use_stand_peg = 0` |
| `jack_x`, `jack_y`, `jack_z`, `jack_dir`, `plug_body_dia`, `plug_body_len`, `cable_dia` | -70, 10, 5, 270, 10.5, 32, 3.5 | Only for `jack_known = 1`. Find the jack first (see below). Centre of its opening; height of the plug's centre line above the back with the plug in (negative inside the recess); the way the plug points (0 = +X, 90 = up, 180 = -X, 270 = down); plug body diameter and length to the end of its boot; cable diameter |

### Only used by the stand-in frame in the check views

`recess_depth` (8.0: depth rod into the recess at its deep, top end) and `frame_mass_g` (700: kitchen scales).

### Things to look at, no calipers needed

- **Where is the DC jack?** Look inside the recess (its top wall, where the notch is) and along all four edges.
  If it is in the recess the plate already leaves it open; measure the jack and set `jack_known = 1` so the script
  can check the plug against `wall_clearance` (12 now: the plug needs `jack_z + plug_body_dia / 2 + 0.3`).
  If it is on an edge of the frame the plate needs nothing.
- **What is the recess for, and what is the notch in its top wall?** Ports, a card slot, a stand? The plate is
  open over all of it either way.
- **Are the grey plugs sockets or bumpers?** See `use_stand_peg` above.
- **Do any of the frame's own screw heads stand proud of the back?** The one at (-0.4, +77.6) is under the plate's
  top band. In the scan they all look sunk.

## 5. What changed in the model, and why

| The old model assumed | The frame really has | So the model now |
|---|---|---|
| two keyholes 100 apart, 40 below the top | one keyhole, top centre, 17.8 below the top | has one stud; `plate_inset` went from 15 to 10 so the plate reaches past it |
| a button at (80, 40), tab out of the top | a 14.9 mm button in the bottom-left corner | brings the tab out of the **bottom** edge (out of the left edge the part would be 262 mm wide, too wide for the bed, and a proud button would scrape the plate on the way down); lever is 20 wide so a stop collar fits round the big button; the pin is 8 mm (`paddle_pin_dia`) |
| a round stand socket at (0, -35) with a peg in it | two rubber-plugged rings; bore unknown | has the peg off by default (`use_stand_peg = 0`) and a blind pocket over each plug, long enough for the frame's slide |
| a DC jack at (-70, 10) with a window and a routed channel | no jack on the back; a 58 x 72 recess reaching nearly to the bottom edge | is cut right through over the whole recess (+3 mm, + the slide), keeps only a 3 mm floor against the wall where the recess crosses the bottom band, with three posts on it to grip the cable. Jack parameters are ignored until `jack_known = 1` |
| nothing in the top-right corner | the speaker | is cut away over the grille (+3 mm) out to the right-hand edge, so the sound has a way out |
| four wall screws at X = +/-55 | recess and lever take the left half of the bottom band | keeps the top pair at +/-55 and puts the bottom pair at X = +25 and +85 |
| adhesive pads on both side bands | lever and speaker opening take two of the four | reports 3 of 5 pad areas clear: left upper, right lower, top centre |

**One thing the real layout makes worse, and the model cannot fix:** the frame hangs from a single stud at the top
and the button is in a bottom corner. Pushing the button from behind pushes that corner of the frame off the wall
long before the button clicks (about 0.5 N holds it, the button needs roughly 3 N). **Steady the bottom-left corner
of the frame with a thumb on its front while you push the tab up.** The script prints this as a `NOTE`. A proper
cure needs something that holds the bottom of the frame to the wall (a hook-and-loop dot between frame and plate
near the button, or a lip under the bottom edge once `frame_depth` is measured).

With one stud and no peg the frame can also be knocked crooked; it hangs level by its own weight.

A printed 4 mm stud carries the whole frame. `stud_mode = 1` swaps it for a pilot hole and a pan-head screw, which
is the safer choice over a hard floor.

## 6. After entering the numbers

1. Edit `P` in `frame_backplate.py`; delete measured names from `UNMEASURED`.
2. `python3 scan_tools/write_parameters.py frame_backplate.py frame_backplate.parameters.json frame_backplate.parameters.sources.json`
   — `cad_run` reads `<script>.parameters.json` back as saved values when it is given `script_path`, so a stale
   JSON silently overrides `P`. That is also why the JSON is a plain name -> value map; the "scan 2026-11-25" /
   "unmeasured (placeholder)" note for each parameter is in `frame_backplate.parameters.sources.json` and in the
   comments of `P`.
3. Rebuild with `cad_run` (the script has to be copied into the tool's own temp folder first; it refuses other
   paths), or with any build123d 0.13 install: `build()` returns the part.
4. Read the printed lines. Every `WARNING:` must be resolved. `UNMEASURED` must be empty except for features that
   are switched off. `adhesive pad areas clear` reads 3/5 for this layout.
5. Rebuild with `show` = 2 and then 3: the plate/frame and plate/button overlaps must be 0, the two "want > 0"
   lines must be above 0, and the lever lines must read 0 at "click" and "stop" (the last line, "stop + 0.3 mm",
   is the stop collar meeting the frame and is meant to be above 0).
6. Re-export, convert (`python3 scan_tools/stl_to_3mf.py frame_backplate.stl frame_backplate.3mf frame_backplate`)
   and redraw the overlay (section 8).
7. Print wall face down, no supports, PETG, 0.2 mm layers, 4 walls. Hold the bare plate against the back of the
   frame before fixing it to the wall: the stud must drop into the round hole and the frame must slide down 6.8;
   the paddle must sit just clear of the button; the plug pockets must clear the plugs.

### Result of those checks on 2026-11-25 (scanned positions, placeholder depths)

- no layout warnings; one solid; printed size 241.2 x 180.0 x 24.0, fits the bed flat
- stud: 4.00 shank in the 4.50 slot (0.25 a side, sliding), 7.60 head through the 8.40 hole (0.4 a side, drop-in),
  1.55 of head behind each side of the slot
- seated and raised-entry overlap with the stand-in frame: 0.000 / 0.000 mm3; button 0.000 / 0.000; an independent
  mesh check (`cad_check_fit`) also gave zero interference in both positions
- stud holds (0.925 > 0) and carries (5.357 > 0); lever at click and at stop: 0.000 with frame and plate
- lever: 1.6 mm stroke, 3.8 degrees, leaf strain 0.29 % working / 0.38 % at the stop, about 5.5 N at the tab
  (all from the placeholder button numbers)

## 7. Fixing to the wall, hanging, pressing

- Screws: four 4 mm (8g) countersunk screws through the slotted holes (two in the top band, two in the right half
  of the bottom band). Fit one top screw, level the plate, then the rest.
- No drilling: picture-hanging strips on the three clear areas (22 x 70 each): left band upper half, right band
  lower half, top band between the screws.
- Plug the cable into the frame, press it between the three posts on the floor under the recess, offer the frame
  up about 7 mm high, push it flat and slide it down onto the stud.
- Power button: thumb on the front of the frame's bottom-left corner, then push the tab under that corner **up**.

## 8. Files

- `frame_backplate.py` — the model. `frame_backplate.parameters.json` / `.parameters.sources.json` — its values and
  where each came from. `frame_backplate.stl` / `.3mf` / `.step` — exports of the state above.
- `scan/scan.pdf`, `scan/raster/img-000.jpg` — the scan and its embedded image, untouched.
- `scan_tools/measure.py` — measures the scan. `scan_tools/overlay.py` — slices the STL and draws it on the scan.
  Run anything that reads the scan with `python3 -I`:

  ```
  magick scan/raster/img-000.jpg scan/raster/img.ppm
  python3 -I scan_tools/measure.py scan/raster/img.ppm scan_tools/scan_measurements.json /tmp/verify.mvg
  python3 -I scan_tools/overlay.py scan_tools/scan_measurements.json frame_backplate.stl /tmp/overlay.mvg frame_backplate.parameters.json
  magick scan/raster/img-000.jpg -font /System/Library/Fonts/Helvetica.ttc -draw @/tmp/overlay.mvg renders/scan_overlay.png
  ```
- `renders/` — `scan_overlay.png` (plate over the scan), `scan_features_detected.png`, `plate_print_orientation.png`,
  `plate_top_view.png`, `plate_all_views.png`, `plate_in_use.png` and `plate_with_frame_from_wall_side.png`
  (with the stand-in frame), `check_frame_entry_position.png`, `check_lever_pressed.png`.
