# Hallway frame

A Jackson Frameo photo frame (Rockchip RK3126, Android 6, 1280 x 800), rooted, running one native Java app as its
home screen. It hangs in a hallway and shows:

- **A weather poster.** The current conditions as clay objects (numerals, sun and rays, clouds, moon phases, a
  lightning bolt) modelled and rendered in Blender, tinted at run time to match the weather and the time of day.
- **A control deck for the house.** Lights, room temperatures, the air conditioner, who is home and the week's
  calendar, all through Home Assistant's WebSocket and REST APIs.
- **A transit board.** The next trains and buses from the Transport Victoria timetable and GTFS-Realtime feeds.
  Tapping a row opens a full-screen picture of the station precinct, rendered in Blender from OpenStreetMap and
  Victorian open data, with live vehicles, a traffic simulation at the signals, people walking to and from the
  platforms, and the walk from home to the stop.
- **A custom boot animation** in the same picture language, handing over to the app without a blank screen.
- **Warnings for the house.** Official weather, fire, flood and air-quality warnings that apply at home, collected
  by a small script on the home server and shown and spoken by the frame.

Everything on screen is drawn by the app itself: no WebView and no libraries. There is no Gradle either; `build.sh`
calls aapt2, javac, d8, zipalign and apksigner directly.

## What is not in this repository

This is a public copy of a private project. Left out on purpose:

- **Everything that depicts or encodes the real place.** The rendered board pictures and cut-out atlases
  (`assets/st_*`), the board's data file (`assets/st_board.json`), the bundled timetable (`assets/timetable.txt`),
  the boot splash pictures, the Blender scene, and the map, survey and traffic data under `tools/diorama_data/`.
  The code that reads them is all here.
- **The board's Blender pipeline.** A set of Python scripts built the precinct from OpenStreetMap, Vicmap and
  surveyed details, rendered it in Blender for day and night with per-object depth cut-outs, and wrote the lanes,
  footpaths, signal plans and measured traffic flows the app animates. They are tied to the real place
  throughout, so they stay private.
- **Reference photographs and screenshots.**
- **The frame maker's firmware, boot logo and boot animation** (kept privately as a backup for restoring the
  frame). They are not ours to redistribute.
- **Secrets.** The Home Assistant token, its address and the Transport Victoria API key now come from
  `secrets.properties`, which you write yourself (below).

Names of people, streets, stops, routes and the station have been replaced with stand-ins (ALEX, SAM, JORDAN,
RILEY; HIGH ST, PARK RD; LINE A, LINE B; TOWN CENTRE and so on) and the GTFS stop ids with placeholders
(`10001`, `20001`, `30001` ...). The app still builds. Without your own board data the station board has nothing to
show, and the transit rows need your own stops and timetable (see *Making it yours*).

## Build

You need the Android SDK build tools 34.0.0 and the android-34 platform, and JDK 17 (d8 fails on newer JDKs).

    cp secrets.properties.example secrets.properties      # then fill it in; git ignores it
    export JAVA_HOME=/path/to/jdk-17
    bash build.sh                                         # -> frame.apk
    adb -s <frame-ip>:5555 install -r -t frame.apk

`build.sh` turns `secrets.properties` into `build/secrets/Secrets.java` and compiles it with the rest. It creates a
debug keystore (`debug.jks`) on the first build. The paths to the build tools and `android.jar` are at the top of
`build.sh`.

`secrets.properties`:

| Key | What |
|---|---|
| `HA_HOST` | Home Assistant's host name, reached over HTTPS on port 443 (the original goes through a Cloudflare tunnel, so the frame needs nothing of the home LAN) |
| `HA_TOKEN` | A Home Assistant long-lived access token |
| `TRANSIT_KEY` | A Transport Victoria Open Data Platform API key |

Android 6's list of trusted certificate authorities stops in 2016, so the app carries current roots in
`assets/roots.pem` (ISRG X1/X2, Google Trust Services R1-R4 and SSL.com's four, exported from the macOS system root
store) and trusts them alongside the system's.

## Making it yours

- **Home Assistant entities:** the constants at the top of `MainActivity.java` (people, lights, temperature
  sensors, the air conditioner, the hallway motion sensor).
- **Departures:** in `Transit.java`, the stop ids (`P1`, `P2`, `CITY_A`, `CITY_B`, `BUS`), the rows (`DEST`,
  `ROUTES`, `WHERE`), the walking times (`WALK_S`) and the train line codes; the same stops and routes in
  `tools/build_timetable.py` (`ROWS`, `V_ROUTES`), which builds `assets/timetable.txt` from the GTFS schedule.
- **The station board:** needs your own `assets/st_board.json` and board pictures. The format is whatever
  `Board.java` reads; the pipeline that made them is not included, so you would have to write your own.
- **Boot splash:** `tools/bootinstall.sh` expects a dump of your frame's own `resource` partition in
  `hardware/boot-original/resource.img` before it writes the logo; take one first.

## Using it

| Do this | To get |
|---|---|
| Tap the temperature | Forecast: next 24 hours and the days ahead |
| Tap the clock | The week's calendar |
| Hold the poster 2 seconds | Theme picker (AUTO follows the weather) |
| Tap a light row / drag it | Switch the room / dim it |
| Tap a row's colour dot | Colour and brightness for that room |
| Tap LIGHTS | Every room together |
| Tap a train or bus row | The station board, live: the walk to that stop, and when to leave |
| On the board, tap a shop's dot | Its card: open or closed and until when, the week's hours, the walk from home |
| On the board, pinch, or tap twice | Zoom in (up to 2.5x); drag to move about; FULL MAP, or two taps, for the whole board again |
| Tap a person, INSIDE, AIR CON | Their week, the room temperatures, the air conditioner |
| Press the power key on the back | Screen off until it is touched or the key is pressed again |

Left alone for a minute the screen turns itself off. The hallway motion sensor or a touch wakes it. Switched off with
the power key it stays off regardless of movement.

## Preview hooks

Set with `adb shell setprop <name> <value>`; clear with `''`. Read every 5 seconds.

| Property | Effect |
|---|---|
| `debug.frame.wx` | Show a weather state: a Home Assistant condition, optionally followed by `night`, `golden` or `dusk` (`"partlycloudy golden"`, `clear-night`, `lightning-rainy-hold` to hold the bolt) |
| `debug.frame.theme` | Show a theme by name or position without changing the saved one |
| `debug.frame.dry` | `1` = rehearsal: controls act on a local copy of the house only, nothing is sent to Home Assistant (the deck says so). Clearing it reconnects and shows the real state again |
| `debug.frame.motion` | In rehearsal only: pretend the hallway sensor is `on` or `off` (to try wake-on-movement) |
| `debug.frame.enter` | Any new value replays the wake choreography |
| `debug.frame.zoom` | `"<scale> [x y]"` zooms the station board about a point of the screen (native px; the middle if left out); `''` returns to the whole board |
| `debug.frame.boot` | `1` = show the end of the boot splash (the train leaving) at the next start of the app; `0` = never; unset = only when the app starts within three minutes of power-on |
| `debug.frame.trains` | `"<fleet> <track> <seconds> ..."` stands test trains on the board: fleet 0 the metro train, 1 the V/Line train; track 0 toward the city, 1 outbound; seconds until it leaves the platform (or passes). `''` takes them away |
| `debug.frame.tshift` | Seconds to shift the station board's clock, read when the board opens: its traffic, people, car park and shop hours follow the shifted time |
| `debug.frame.alert` | `"<level> <kind> <TITLE>\|<what>\|<where>"` shows a made-up warning (see *Warnings for the house*) |
| `debug.frame.anon` | `1` = demo mode for pictures shown to other people, read when the app starts (`Anon`): stand-in people and a made-up calendar week, no place names or service alerts, no HOME pin and no walks on the board. Use it with `debug.frame.dry 1` |

## How it is drawn

- The interface is laid out 1024 wide and scaled to the panel. The deck and its sheets render into one hardware
  layer at panel resolution, so a still deck costs one textured quad.
- Every animation redraws on every second display refresh (`Pace`), an even 28 frames a second. The panel is
  physically portrait, so Android rotates and re-composites the whole screen on the GPU each frame, and that plus
  the app's own drawing is more than this GPU manages in one refresh.
- The clay objects are Blender renders in white. `Skin.ramp` tints them by mapping the render's shading onto a
  colour ramp: lit surfaces take the theme's colour, shadows a darker, hue-shifted one.
- The station board is one pre-rendered picture (day and night, and a double-size set for zoom). Every object in the
  model was also rendered with an id and its depth and cut into an atlas, so cars and people drawn over the picture
  pass behind buildings, trees and the viaduct without any 3D at run time (`Board.patches`).
- `Town` runs the traffic: cars follow one another with the Intelligent Driver Model along the mapped lanes, give
  way, queue at three-phase signals whose green time follows measured counts, and react to live Bluetooth
  travel-time readings for the approaches. `tools/sim/` runs the same `Board` and `Town` on a desk, much faster than
  real time, to calibrate it and to reproduce jams (`tools/sim/sweep.sh 2 1 60`).

## Sources

`src/com/example/hallwayframe/`

| File | What |
|---|---|
| `MainActivity` | Wiring: Home Assistant entities, sheets, idle/wake, the power key, preview hooks |
| `SkyView`, `DigitView`, `Skin` | The poster: weather object, chiselled temperature, palettes and shading |
| `DeckView` | Lights, departures, people, house |
| `Sheet` and `*Sheet` | The detail sheets that slide up over the deck |
| `StationView` | The full-screen transit board: the picture, everything moving on it, the shop cards |
| `Board` | The board's data (`st_board.json`): projection, cut-out atlas, lanes, footpaths, places, measured flows |
| `Town` | The simulation on the board: signals, traffic, buses, people, the car park |
| `Transit` | Timetable plus live trip updates, and the live road travel times |
| `Net` | The Home Assistant address, and TLS that trusts the root certificates the app carries |
| `BootSplash` | The end of the boot splash: the train departing, the fade to the dashboard |
| `HaWs` | Home Assistant WebSocket client (and rehearsal mode) |
| `Pace` | Frame pacing and paced property animations |
| `Alerts`, `AlertVoice` | Warnings from `sensor.home_alerts`, and speaking them through Home Assistant's TTS |
| `Anon` | Demo mode (`debug.frame.anon`) |
| `WxIcon`, `Spark`, `Fonts`, `Sys` | Forecast icons, history lines, the typeface, small helpers |

## Tools

| Script | Makes |
|---|---|
| `sprites.py` (inside Blender) | `sun.png`, `ray0..2.png` |
| `make_icons.py`, `make_app_icon.py` | The forecast icons; the launcher icon |
| `bootpack.py`, `bootinstall.sh` | The boot animation frames and first-stage logo from rendered layers, and putting them on the frame (or taking them off) |
| `build_timetable.py`, `refresh_timetable.sh`, `gtfsrt.py` | The bundled and weekly-refreshed timetable |
| `adb_relay.py` | A local port forward to the frame's adb that leaves through a chosen interface (for when a VPN owns the route) |
| `sim/run.sh`, `sim/sweep.sh` | The board's simulation on a desk (needs a board data file) |

The numerals, clouds, moon phases and bolt were modelled by hand in Blender; no script regenerates them.

## Warnings for the house

`server/alerts/frame_alerts.py` runs on the home server from cron once a minute. It reads the official warning
feeds, keeps what applies to the house, and publishes one Home Assistant sensor, `sensor.home_alerts`. The state
is the highest level present, following the Australian Warning System: Advice, Watch and Act, or Emergency
Warning (`none`, `advice`, `watch_and_act`, `emergency`).

Sources, each polled on its own schedule (a failing source never clears the others):

- Bureau of Meteorology warnings from its anonymous FTP service, by forecast district.
- VicEmergency's public map feed (undocumented). Warnings with mapped areas count only when the house is inside
  one; within `near_km` they are shown but not announced.
- CFA's RSS feed for the fire district: fire danger rating and total fire bans.
- EPA Victoria AirWatch, PM2.5 at the nearest site. It needs your own API key in `~/frame-alerts/epa_key`.

Setup: copy `server/alerts/config.example.json` to `~/frame-alerts/config.json` and set your coordinates,
Bureau district, CFA fire district and the place names that count as yours. Put a Home Assistant long-lived token
in `~/.ha_token`. `frame_alerts.py --dry` fetches everything once and prints the sensor without publishing it.

On the frame:

- A card under the date shows the current warning; tapping it opens a sheet with the full text and advice.
- An Emergency Warning takes over the whole poster.
- New warnings are announced through the frame's speaker: a tone, then the warning read out by Home Assistant's
  Piper text-to-speech. Emergency Warnings are announced at any hour, Watch and Act from 7 am to 10 pm.
- Preview: `adb shell setprop debug.frame.alert "<level> <kind> <TITLE>|<what>|<where>"` stands a made-up alert in
  front of the real ones, for example `"3 fire BUSHFIRE|Take shelter now|Your area"`; `''` clears it. Android caps a
  property value at 91 characters.

`hardware/` holds a 3D-printable backplate for the frame (`frame_backplate.py`, build123d) with its measurements.

## Data and third-party material

| What | Licence |
|---|---|
| OpenStreetMap (the board's roads, paths and places) | ODbL, (c) OpenStreetMap contributors |
| Microsoft Global ML Building Footprints | ODbL |
| Vicmap Property and Vicmap Vegetation, Traffic Signal Volume Data, Train Service Passenger Counts | CC BY 4.0, State of Victoria / Department of Transport and Planning |
| Transport Victoria GTFS, GTFS-Realtime and Bluetooth travel times | Transport Victoria Open Data Platform terms (your own API key) |
| JetBrains Mono (`assets/fonts/`) | SIL Open Font License 1.1, see `assets/fonts/OFL.txt` |
| JSON-java (`tools/sim/lib/json.jar`, desk simulation only) | Public domain |

The first four made the private board data and are listed for credit; none of their data is in this copy. The
app and the timetable script fetch the transit data with your own key.
