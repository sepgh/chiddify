# shellcheck shell=bash disable=SC2034 # "kind" is used by the scripts that source this
# The package manager of this system, for the tests that source this. "kind" is deb or rpm.
if [[ -e /etc/debian_version ]]; then
	kind=deb
	# Prints the version, or nothing.
	installed() { dpkg-query --show --showformat='${db:Status-Status} ${Version}' chiddify 2>/dev/null | sed -n 's/^installed //p'; }
	install_package() { sudo apt-get install --yes --quiet "$1" >/dev/null; }
	reinstall_package() { sudo apt-get install --yes --quiet --reinstall "$1" >/dev/null; }
	remove_package() { sudo apt-get remove --yes --quiet chiddify >/dev/null; }
	purge_package() { sudo apt-get purge --yes --quiet chiddify >/dev/null; }
	package_name() { echo "chiddify_$1_amd64.deb"; }
	package_version() { dpkg-deb --field "$1" Version; }
else
	kind=rpm
	# rpm prints that a package is missing where the answer belongs.
	installed() { rpm --query --queryformat='installed %{VERSION}' chiddify 2>/dev/null | sed -n 's/^installed //p'; }
	install_package() { sudo dnf install --assumeyes --quiet "$1" >/dev/null; }
	reinstall_package() { sudo dnf reinstall --assumeyes --quiet "$1" >/dev/null; }
	remove_package() { sudo dnf remove --assumeyes --quiet chiddify >/dev/null; }
	purge_package() { remove_package; }
	package_name() { echo "chiddify-$1-1.x86_64.rpm"; }
	package_version() { rpm --query --nosignature --queryformat='%{VERSION}' --package "$1"; }
fi
if [[ -n $(installed) ]]; then
	echo "chiddify is already installed here; remove it first" >&2
	exit 1
fi
