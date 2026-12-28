#!/usr/bin/env bash
# Check a draft release, and sign it so that "chiddify update" accepts it. Needs gh, openssl and python3.
# usage: sign-release.sh VERSION
# The private key stays on this computer: ~/.config/chiddify-release/update.pem, or $CHIDDIFY_RELEASE_KEY.
set -euo pipefail
cd "$(dirname "$0")/.."

version=$1 repo=sepgh/chiddify
key=${CHIDDIFY_RELEASE_KEY:-$HOME/.config/chiddify-release/update.pem}
packages=("chiddify_${version}_amd64.deb" "chiddify-$version-1.x86_64.rpm")
[[ -r $key ]] || { echo "the private key is missing: $key" >&2; exit 1; }
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT

read -r draft commit < <(gh release view "v$version" --repo "$repo" --json isDraft,targetCommitish \
	--jq '"\(.isDraft) \(.targetCommitish)"')
[[ $draft == true ]] || { echo "v$version is published already; a published release is not changed" >&2; exit 1; }
[[ $commit =~ ^[0-9a-f]{40}$ ]] || { echo "the draft does not name its commit" >&2; exit 1; }

# GitHub must not decide what gets signed: only commits that are in this computer's main already.
git merge-base --is-ancestor "$commit" main 2>/dev/null || {
	echo "commit $commit is not in your main; look at what is new, then: git fetch && git log -p main..origin/main && git switch main && git merge --ff-only origin/main" >&2
	exit 1
}
previous=$(git tag --list 'v*' --sort=-version:refname --merged "$commit" | grep -v -x "v$version" | head -1 || true)
echo "== changes in v$version since ${previous:-the beginning}"
git --no-pager log --oneline --no-merges "${previous:+$previous..}$commit"

echo "== the packages come from the release workflow, from commit ${commit:0:7} on main"
for package in "${packages[@]}"; do
	gh release download "v$version" --repo "$repo" --dir "$work" --pattern "$package"
	gh attestation verify "$work/$package" --repo "$repo" --signer-workflow "$repo/.github/workflows/release.yml" \
		--source-ref refs/heads/main --source-digest "$commit" >/dev/null
done

echo "== sign"
git show "$commit:src/main/resources/chiddify.properties" >"$work/pins"
git show "$commit:CHANGELOG.md" >"$work/changelog"
git show "$commit:pom.xml" | grep -q "<version>$version</version>"
public=$(openssl pkey -in "$key" -pubout -outform DER | base64 --wrap=0)
# Installed copies must know the key, and so must this version, for the update after it.
for known in ${previous:+"$previous"} "$commit"; do
	git show "$known:src/main/resources/chiddify.properties" |
		grep -q -x -F -e "update.key=$public" -e "update.spare.key=$public" || {
		echo "chiddify at $known does not know this key" >&2
		exit 1
	}
done
scripts/changes.sh "$version" "$work/changelog" >"$work/notes"
core=$(sed -n 's/^core\.version=//p' "$work/pins")
scripts/describe.sh "$work" "$version" "$core" "$work/notes" "$key"
gh release upload "v$version" --repo "$repo" --clobber "$work/release.json" "$work/release.json.sig"
cat "$work/release.json"
echo "v$version is signed. Publish it on https://github.com/$repo/releases"
