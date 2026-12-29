# Packs a directory that is ready, given as "source", without changing its files: the core must stay the one that was
# pinned and tested. scripts/rpm.sh uses this.
%global debug_package %{nil}
%global __os_install_post %{nil}
%global _build_id_links none
%global _binary_payload w%{level}.zstdio

Name:           chiddify
Version:        %{version}
Release:        1
Summary:        Hiddify for CUI
License:        MIT AND GPL-3.0-only
URL:            https://github.com/sepgh/chiddify
Vendor:         sepgh
AutoReqProv:    no
Requires:       libc.so.6(GLIBC_2.34)(64bit)
Requires:       libgcc_s.so.1()(64bit)
Requires:       libz.so.1()(64bit)
Requires:       systemd
Requires:       ca-certificates
Recommends:     polkit

%description
A terminal client for proxy subscriptions. It imports the links and
subscriptions that other apps use, and keeps the connection running in
the background.

This package includes hiddify-core %{core}, the version it was tested with.
It never downloads another one.

%install
cp -a %{source}/. %{buildroot}/

%preun
# An upgrade keeps the system service.
if [ "$1" = 0 ] && [ -e /etc/systemd/system/chiddify.service ]; then
	/usr/bin/chiddify service-as-root uninstall || :
fi

%postun
# "chiddify update" keeps the previous package here.
if [ "$1" = 0 ]; then
	rm -rf /var/lib/chiddify
fi

%files
%defattr(-,root,root,-)
/usr/bin/chiddify
/usr/lib/chiddify
/usr/lib/systemd/user/chiddify-background.*
/usr/lib/systemd/user/chiddify-session.service
/usr/lib/systemd/user/default.target.wants/chiddify-session.service
/usr/lib/systemd/user/timers.target.wants/chiddify-background.timer
%doc /usr/share/doc/chiddify
