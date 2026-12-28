package io.github.sepgh.chiddify.update;

import java.nio.file.Files;
import java.nio.file.Path;

/** The two kinds of packages that a release has. */
public enum PackageKind {
    /** Debian. */
    DEB("sudo dpkg --configure -a"),
    /** Fedora. */
    RPM("sudo rpm --rebuilddb");

    private final String repair;

    PackageKind(String repair) {
        this.repair = repair;
    }

    /** The kind that this system uses. */
    public static PackageKind here() {
        // Either system can have the other one's tools, so the installed package counts first.
        if (Files.exists(Path.of("/var/lib/dpkg/info/chiddify.list"))) {
            return DEB;
        }
        return Files.exists(Path.of("/usr/bin/rpm")) && !Files.exists(Path.of("/etc/debian_version")) ? RPM : DEB;
    }

    /** The name of chiddify's package, as the release page has it. */
    public String file(String version) {
        return this == DEB ? "chiddify_" + version + "_amd64.deb" : "chiddify-" + version + "-1.x86_64.rpm";
    }

    /** What a user can run after an installation was killed. */
    public String repair() {
        return repair;
    }
}
