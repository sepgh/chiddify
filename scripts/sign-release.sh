#!/usr/bin/env bash
# Check a draft release, and sign it so that "chiddify update" accepts it. Needs gh, openssl and python3.
# usage: sign-release.sh VERSION
# The private key stays on this computer: ~/.config/chiddify-release/update.pem, or $CHIDDIFY_RELEASE_KEY.
set -euo pipefail
cd "$(dirname "$0")/.."

version=$1 repo=sepgh/chiddify
key=${CHIDDIFY_RELEASE_KEY:-$HOME/.config/chiddify-release/update.pem}
deb=chiddify_${version}_amd64.deb
[[ -r $key ]] || { echo "the private key is missing: $key" >&2; exit 1; }
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT

read -r draft commit < <(gh release view "v$version" --repo "$repo" --json isDraft,targetCommitish \
	--jq '"\(.isDraft) \(.targetCommitish)"')
[[ $draft == true ]] || { echo "v$version is published already; a published release is not changed" >&2; exit 1; }
[[ $commit =~ ^[0-9a-f]{40}$ ]] || { echo "the draft does not name its commit" >&2; exit 1; }

echo "== the package comes from the release workflow, from commit ${commit:0:7} on main"
gh release download "v$version" --repo "$repo" --dir "$work" --pattern "$deb"
gh attestation verify "$work/$deb" --repo "$repo" --signer-workflow "$repo/.github/workflows/release.yml" \
	--source-ref refs/heads/main --source-digest "$commit" >/dev/null

echo "== sign"
git fetch --quiet origin main
git merge-base --is-ancestor "$commit" origin/main
git show "$commit:src/main/resources/chiddify.properties" >"$work/pins"
git show "$commit:CHANGELOG.md" >"$work/changelog"
git show "$commit:pom.xml" | grep -q "<version>$version</version>"
public=$(openssl pkey -in "$key" -pubout -outform DER | base64 --wrap=0)
grep -q -x -F -e "update.key=$public" -e "update.spare.key=$public" "$work/pins" || {
	echo "chiddify $version does not know this key" >&2
	exit 1
}
scripts/changes.sh "$version" "$work/changelog" >"$work/notes"
core=$(sed -n 's/^core\.version=//p' "$work/pins")
scripts/describe.sh "$work" "$version" "$core" "$work/notes" "$key"
gh release upload "v$version" --repo "$repo" --clobber "$work/release.json" "$work/release.json.sig"
cat "$work/release.json"
echo "v$version is signed. Publish it on https://github.com/$repo/releases"
