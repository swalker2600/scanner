#!/usr/bin/env python3
"""Makes makers.txt from the list of address prefixes that comes with Debian's udev (from the IEEE),
and companies.txt from the list of Bluetooth company numbers in Android's source."""
import os, re
def short(name):
    name = re.sub(r"[,.]? *\b(incorporated|inc|corporation|corp|co|company|ltd|limited|llc|gmbh|ag|sa|bv|b\.v|s\.a|pte|pty|plc)\b\.?(?=[\s,.]|$)", "", name, flags=re.I)
    name = re.sub(r"\s+", " ", name).strip(" ,.&-")
    return name
out = {}
key = None
for l in open("/usr/lib/udev/hwdb.d/20-OUI.hwdb", encoding="utf-8"):
    if l.startswith("OUI:"): key = l[4:].strip().rstrip("*").lower()
    elif key and "ID_OUI_FROM_DATABASE=" in l:
        name = l.split("=", 1)[1].strip()
        name = short(name)
        if name: out[key] = name
open("lists/makers.txt", "w").write("".join(f"{k}={v}\n" for k, v in sorted(out.items())))
print(len(out), "prefixes,", {len(k) for k in out}, "characters long")
S = open(os.path.expanduser("~/github/grapheneos-lynx/src/external/python/bumble/bumble/company_ids.py"), encoding="utf-8").read()
companies = re.findall(r'^    0x([0-9A-F]{4}): "(.*)",$', S, re.M)
open("lists/companies.txt", "w").write("".join(f"{n.lower()}={short(c.replace(chr(92), ''))}\n" for n, c in companies))
print(len(companies), "companies")
