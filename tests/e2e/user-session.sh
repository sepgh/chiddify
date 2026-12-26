#!/usr/bin/env bash
# Start a systemd user session on a GitHub runner, which has none, and tell later steps about it.
set -euo pipefail
sudo loginctl enable-linger "$USER"
export XDG_RUNTIME_DIR=/run/user/$UID
for _ in {1..50}; do
	[[ -S $XDG_RUNTIME_DIR/systemd/private ]] && break
	sleep 0.2
done
systemctl --user show --property=Version
echo "XDG_RUNTIME_DIR=$XDG_RUNTIME_DIR" >>"$GITHUB_ENV"
