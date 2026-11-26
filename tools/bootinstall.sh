#!/bin/bash
# bootinstall.sh <adb serial> animation | logo | restore
#
# Puts the boot splash made by tools/bootpack.py on the frame, or takes it off again.
#
#   animation   copies tools/boot/out/bootanimation.zip to /data/local/bootanimation.zip. The frame's boot player
#               prefers that file to the maker's own in /system/media, which is not touched.
#   logo        replaces the two first-stage logos (U-Boot's and the kernel's) inside the `resource` partition.
#               That partition also holds the kernel's device tree, so this is done as narrowly as possible:
#               only the 128 blocks of the two logo slots are written, the table of contents and the device tree
#               are left as they are, and the whole partition is read back and compared with what was intended.
#               If the comparison fails the original blocks are put back at once.
#   restore     puts the maker's logos back and removes the animation.
#
# The originals (the whole resource partition as it left the factory, the maker's animation) are kept in
# hardware/boot-original/. Run with the frame fully started and on a steady power supply.
set -u
HERE="$(cd "$(dirname "$0")" && pwd)"; ROOT="$HERE/.."
SER="${1:?adb serial}"; WHAT="${2:?animation | logo | restore}"
ORIG="$ROOT/hardware/boot-original/resource.img"; PART=/dev/block/platform/1021c000.rksdmmc/by-name/resource
TMP="$(mktemp -d)"; trap 'rm -rf "$TMP"' EXIT
A() { adb -s "$SER" "$@" < /dev/null; }
settled() {
  local up; up=$(A shell 'read a b < /proc/uptime; echo "${a%.*} $(getprop sys.boot_completed)"' | tr -d '\r'); set -- $up
  if [ "${2:-0}" != "1" ] || [ "${1:-0}" -lt 90 ]; then echo "the frame has not finished starting (up ${1:-?} s): nothing done"; exit 1; fi
}
root_sh() { printf '%s\n' "$1" > "$TMP/run.sh"; A push "$TMP/run.sh" /data/local/tmp/bootinstall_run.sh > /dev/null 2>&1; A shell 'su 0 sh /data/local/tmp/bootinstall_run.sh; rm -f /data/local/tmp/bootinstall_run.sh' | tr -d '\r'; }
read_part() { root_sh "dd if=$PART of=/data/local/tmp/resource.read bs=1048576 2>/dev/null; chmod 644 /data/local/tmp/resource.read" > /dev/null; A pull /data/local/tmp/resource.read "$1" > /dev/null 2>&1; A shell rm -f /data/local/tmp/resource.read; shasum -a 256 "$1" | cut -c1-64; }
write_slots() {   # $1: an image of the whole partition; writes its blocks 210..337 (the two logo slots) and nothing else
  dd if="$1" of="$TMP/slots.bin" bs=512 skip=210 count=128 2>/dev/null
  A push "$TMP/slots.bin" /data/local/tmp/slots.bin > /dev/null 2>&1
  root_sh "dd if=/data/local/tmp/slots.bin of=$PART bs=512 seek=210 count=128 2>&1 | tail -1; sync; rm -f /data/local/tmp/slots.bin"
}
settled
case "$WHAT" in
animation)
  A push "$ROOT/tools/boot/out/bootanimation.zip" /data/local/tmp/bootanimation.new > /dev/null 2>&1
  root_sh 'cp /data/local/tmp/bootanimation.new /data/local/bootanimation.zip && chmod 644 /data/local/bootanimation.zip && rm -f /data/local/tmp/bootanimation.new; ls -la /data/local/bootanimation.zip'
  ;;
logo)
  [ -f "$ORIG" ] || { echo "no copy of the original partition in hardware/boot-original: nothing done"; exit 1; }
  python3 -I - "$ORIG" "$ROOT/tools/boot/out/logo.bmp" "$TMP/new.img" <<'PY' || exit 1
import sys, struct
orig, logo, out = sys.argv[1:4]
d = bytearray(open(orig, 'rb').read()); new = open(logo, 'rb').read()
assert d[:4] == b'RSCE', 'not a resource image'
n = struct.unpack('<I', d[12:16])[0]; slots = {}
for k in range(n):
    e = d[(d[9] + k * d[10]) * 512:(d[9] + k * d[10] + 1) * 512]; assert e[:4] == b'ENTR'
    slots[e[4:260].split(b'\0')[0].decode()] = struct.unpack('<II', e[260:268])
assert slots.get('logo.bmp') == (210, 32288) and slots.get('logo_kernel.bmp') == (274, 32288), 'the logo slots are not where this was prepared for: %r' % slots
assert new[:2] == b'BM' and len(new) <= 32288 and struct.unpack('<iiHHI', new[18:34]) == (800, 1280, 1, 8, 1), 'the new logo is not an 800x1280 8-bit run-length BMP that fits'
for blk in (210, 274): d[blk * 512:blk * 512 + 32768] = new + bytes(32768 - len(new))
open(out, 'wb').write(d)
PY
  WANT=$(shasum -a 256 "$TMP/new.img" | cut -c1-64); WAS=$(shasum -a 256 "$ORIG" | cut -c1-64)
  NOW=$(read_part "$TMP/now.img")
  if [ "$NOW" = "$WANT" ]; then echo "the new logos are already in place"; exit 0; fi
  if [ "$NOW" != "$WAS" ]; then echo "the partition on the frame is neither the original nor the new one: nothing done"; exit 1; fi
  write_slots "$TMP/new.img"
  NOW=$(read_part "$TMP/after.img")
  if [ "$NOW" = "$WANT" ]; then echo "logos written and read back: the partition is exactly as intended (device tree and table untouched)"; exit 0; fi
  echo "READ-BACK DIFFERS: putting the original blocks back"
  write_slots "$ORIG"; NOW=$(read_part "$TMP/back.img")
  [ "$NOW" = "$WAS" ] && echo "original restored and verified" || echo "THE PARTITION IS NOT AS IT WAS: do not restart the frame; write hardware/boot-original/resource.img back to $PART by hand"
  exit 1
  ;;
restore)
  NOW=$(read_part "$TMP/now.img"); WAS=$(shasum -a 256 "$ORIG" | cut -c1-64)
  if [ "$NOW" != "$WAS" ]; then write_slots "$ORIG"; NOW=$(read_part "$TMP/back.img"); fi
  [ "$NOW" = "$WAS" ] && echo "the maker's logos are in place (verified)" || { echo "THE PARTITION IS NOT THE ORIGINAL: do not restart the frame"; exit 1; }
  root_sh 'rm -f /data/local/bootanimation.zip; ls /data/local/'
  ;;
*) echo "animation | logo | restore"; exit 1 ;;
esac
