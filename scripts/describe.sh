#!/usr/bin/env bash
# Write DIRECTORY/release.json and its signature for the package in that directory.
# usage: describe.sh DIRECTORY VERSION CORE_VERSION NOTES_FILE PRIVATE_KEY
set -euo pipefail
directory=$1 key=$5
python3 -I - "$directory" "$2" "$3" "$4" <<'PY'
import datetime, hashlib, json, pathlib, sys
directory, version, core, notes = sys.argv[1:]
package = pathlib.Path(directory, f"chiddify_{version}_amd64.deb").read_bytes()
pathlib.Path(directory, "release.json").write_text(json.dumps({
    "format": 1,
    "name": "chiddify",
    "version": version,
    "date": datetime.date.today().isoformat(),
    "core": core,
    "size": len(package),
    "sha256": hashlib.sha256(package).hexdigest(),
    "notes": pathlib.Path(notes).read_text().strip(),
}, indent=2, ensure_ascii=False) + "\n")
PY
openssl pkeyutl -sign -rawin -inkey "$key" -in "$directory/release.json" -out "$directory/release.json.sig"
