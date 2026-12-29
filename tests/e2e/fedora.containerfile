# A Fedora system with a systemd user session, for container.sh.
ARG VERSION
FROM registry.fedoraproject.org/fedora:${VERSION}
RUN dnf install --assumeyes --quiet --setopt=install_weak_deps=False systemd systemd-pam dbus-broker sudo curl python3 openssl cpio rpm-build \
	procps-ng iproute util-linux nano polkit hostname systemd-resolved \
	glib2 dconf gsettings-desktop-schemas kf6-kconfig.x86_64 && dnf clean all
RUN useradd --create-home --uid 1000 tester && echo 'tester ALL=(ALL) NOPASSWD: ALL' >/etc/sudoers.d/tester \
	&& mkdir -p /var/lib/systemd/linger && touch /var/lib/systemd/linger/tester \
	&& systemctl enable systemd-resolved
CMD ["/sbin/init"]
