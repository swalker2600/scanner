#!/usr/bin/env python3
"""Makes towers.bin for the Scanner app from a public list of cell towers (OpenCelliD's or Mozilla's export, .csv or .csv.gz).
   ./towers.py LIST.csv.gz [MORE...] [--countries 200-799]      then: adb push towers.bin /sdcard/Android/data/io.github.swalker2600.scanner/files/
The whole country is on the phone, so looking up a tower asks nobody, and nobody learns which towers you see."""
import argparse, array, csv, gzip, struct, sys
KINDS = {"GSM": 0, "UMTS": 1, "WCDMA": 1, "LTE": 2, "NR": 3}
a = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
a.add_argument("lists", nargs="+"); a.add_argument("--countries", default="200-799"); a.add_argument("-o", default="towers.bin")
o = a.parse_args(); lo, hi = (int(x) for x in (o.countries.split("-") * 2)[:2])
found = {}; bad = 0
for name in o.lists:
    with (gzip.open if name.endswith(".gz") else open)(name, "rt", newline="", errors="replace") as f:
        for r in csv.reader(f):
            try:
                kind, mcc, mnc, cell = KINDS[r[0]], int(r[1]), int(r[2]), int(r[4])
                if not lo <= mcc <= hi: continue
                lon, lat, reach, reports = float(r[6]), float(r[7]), int(float(r[8] or 0)), int(float(r[9] or 0))
                if not (0 < cell < 1 << 36 and 0 <= mnc < 1000 and -90 <= lat <= 90 and -180 <= lon <= 180): raise ValueError
                if kind == 0: cell = (int(r[3]) & 65535) << 16 | cell & 65535  # the old 2G numbers are only unique within their area
            except (KeyError, ValueError, IndexError):
                bad += 1; continue
            # Same layout as Towers.java
            key = kind << 56 | (mcc * 1000 + mnc) << 36 | cell
            if key not in found or found[key][3] < reports: found[key] = (lat, lon, min(reach, 65535), min(reports, 65535))
with open(o.o, "wb") as f:
    f.write(b"TOWERS2\0")
    for key in sorted(found):
        lat, lon, reach, reports = found[key]
        f.write(struct.pack(">qiiHH", key, round(lat * 1e6), round(lon * 1e6), reach, reports))
print(f"{len(found)} antennas in {o.o}, {bad} lines not understood")
