#!/usr/bin/env bash
# Write DIRECTORY/release.json and its signature for the packages in that directory.
# usage: describe.sh DIRECTORY VERSION CORE_VERSION NOTES_FILE PRIVATE_KEY
set -euo pipefail
directory=$1 key=$5
python3 -I - "$directory" "$2" "$3" "$4" <<'PY'
import datetime, hashlib, json, pathlib, sys
directory, version, core, notes = sys.argv[1:]
def describe(name):
    file = pathlib.Path(directory, name)
    return {"size": file.stat().st_size, "sha256": hashlib.sha256(file.read_bytes()).hexdigest()} if file.exists() else {}
# Version 0.2.0 and older look for the Debian package's fields outside.
deb = describe(f"chiddify_{version}_amd64.deb")
rpm = describe(f"chiddify-{version}-1.x86_64.rpm")
if not deb and not rpm:
    sys.exit("there is no package")
pathlib.Path(directory, "release.json").write_text(json.dumps({
    "format": 1,
    "name": "chiddify",
    "version": version,
    "date": datetime.date.today().isoformat(),
    "core": core,
    **deb,
    **({"rpm": rpm} if rpm else {}),
    "notes": pathlib.Path(notes).read_text().strip(),
}, indent=2, ensure_ascii=False) + "\n")
PY
openssl pkeyutl -sign -rawin -inkey "$key" -in "$directory/release.json" -out "$directory/release.json.sig"
