# A Debian system with a systemd user session, for container.sh.
ARG VERSION
FROM docker.io/library/debian:${VERSION}-slim
RUN apt-get update && apt-get install --yes --no-install-recommends systemd systemd-sysv libpam-systemd dbus-user-session \
	polkitd sudo curl ca-certificates python3 openssl procps iproute2 nano hostname \
	libglib2.0-bin dconf-gsettings-backend gsettings-desktop-schemas libkf6config-bin && rm -rf /var/lib/apt/lists/*
RUN useradd --create-home --uid 1000 --shell /bin/bash tester && echo 'tester ALL=(ALL) NOPASSWD: ALL' >/etc/sudoers.d/tester \
	&& mkdir -p /var/lib/systemd/linger && touch /var/lib/systemd/linger/tester
CMD ["/sbin/init"]
