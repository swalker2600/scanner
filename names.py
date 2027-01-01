#!/usr/bin/env python3
"""Makes src/io/github/swalker2600/scanner/NameLists.java from the lists in Android's source: carriers of the US, Canada and Mexico, and LTE channels.
Only needed again when those lists change."""
import os, re
S = os.path.expanduser("~/github/grapheneos-lynx/src/")
P = S + "packages/providers/TelephonyProvider/assets/latest_carrier_id/carrier_list.textpb"
carriers = {}
for block in re.split(r"^carrier_id \{$", open(P).read(), flags=re.M)[1:]:
    name = re.search(r'^  carrier_name: "(.*)"$', block, re.M)
    for attr in re.findall(r"^  carrier_attribute \{\n(.*?)^  \}", block, re.M | re.S):
        keys = set(re.findall(r"^    (\w+):", attr, re.M))
        if name and keys == {"mccmnc_tuple"}:  # with more conditions it's a brand that uses somebody else's network
            for n in re.findall(r'mccmnc_tuple: "(\d+)"', attr):
                if re.match(r"31[0-6]|302|334", n): carriers.setdefault(n[:3] + "-" + n[3:], name[1])
A = open(S + "frameworks/base/telephony/java/android/telephony/AccessNetworkConstants.java").read()
lte = re.findall(r"EUTRAN_ARFCN_FREQUENCY_BAND_(\d+)\(\s*EutranBand\.BAND_\d+,\s*(\d+),\s*(\d+),\s*(\d+)", A)
quote = lambda s: s.replace("\\", "\\\\").replace('"', '\\"')
def table(name, rows):
    rows = "\n".join(f'            + "{quote(r)}\\n"' for r in rows)
    return f'    static final String {name} = ""\n{rows};\n'
open(os.path.dirname(os.path.abspath(__file__)) + "/src/io/github/swalker2600/scanner/NameLists.java", "w").write(
    "package io.github.swalker2600.scanner;\n\n/** Made by names.py from Android's source. */\nfinal class NameLists {\n"
    + table("CARRIERS", [f"{k}={v}" for k, v in sorted(carriers.items())]) + "\n"
    + "    // band, lowest frequency in kHz, first and last channel\n" + table("LTE", [",".join(b) for b in lte]) + "}\n")
print(len(carriers), "carriers,", len(lte), "LTE bands")
for k in ("310-260", "310-410", "311-480", "313-100", "312-530", "302-720"): print(k, carriers.get(k))
print([b for b in lte if b[0] in ("2", "66", "71", "12", "48")])
