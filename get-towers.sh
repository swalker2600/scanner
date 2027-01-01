#!/bin/bash
# Downloads OpenCelliD's lists of cell towers for one or more mobile country codes, and puts them on the phone as one list.
# It asks for your access token, and doesn't store it. Each list can be downloaded twice a day.
#   ./get-towers.sh 310 311 312     download, convert, send (these are the USA's most used codes)
# A list that's already here isn't downloaded again. Delete CODE.csv.gz to get a newer one.
cd "$(dirname "$0")" || exit 1
[ $# -gt 0 ] || { grep '^#' "$0" | tail -n +2; exit 1; }
T=; L=()
for C in "$@"; do
  [[ $C =~ ^[2-7][0-9][0-9]$ ]] || { echo "Not a mobile country code: $C"; exit 1; }
  F=$C.csv.gz; L+=("$F"); [ ! -s "$F" ] || continue
  [ -n "$T" ] || read -rsp "OpenCelliD access token: " T; T=${T//[^A-Za-z0-9._-]/}; echo
  [ -n "$T" ] || { echo "No token"; exit 1; }
  for U in "https://opencellid.org/ocid/downloads" "https://opencellid.org/downloads.php"; do
    # Through standard input, so the token doesn't show up in the list of running programs
    printf 'url = "%s?token=%s&type=mcc&file=%s"\n' "$U" "$T" "$F" | curl -fL --progress-bar -K - -o "$F.part"
    gzip -t "$F.part" 2>/dev/null && { mv "$F.part" "$F"; break; }
  done
  if [ ! -s "$F" ]; then
    echo "$C: that wasn't the list. The website said:"; head -c 300 "$F.part" 2>/dev/null | tr -cd '[:print:]\n'; echo; rm -f "$F.part"; exit 1
  fi
done
unset T
./towers.py "${L[@]}" --countries 200-799 -o towers.bin && adb push towers.bin /sdcard/Android/data/io.github.swalker2600.scanner/files/towers.bin
