# Releasing

GitHub builds releases. A person starts one and publishes it.

1. Raise `<version>` in `pom.xml`, and merge that to `main`.
2. Start the workflow: on GitHub, Actions > Release > Run workflow, or

       gh workflow run release.yml -R sepgh/chiddify

   It refuses a version that is already released. It runs all tests, builds the package in a
   Debian 13 container, installs it, tests the installed program, and creates a **draft** release
   with the package and `SHA256SUMS`. Nobody else can see a draft.
3. Open the draft on the [releases page](https://github.com/sepgh/chiddify/releases). Add what
   changed and what could not be tested.
4. Test the package in the cui-linux VM: see [Building and testing](building.md).
5. Press **Publish release**. This creates the tag. To stop instead, delete the draft.

Running the workflow again replaces the draft of the same version.

## The core

Every version of chiddify belongs to one version of hiddify-core. The package contains it, and
chiddify never downloads a core or uses another one that is installed. The version and its
checksums are in `src/main/resources/chiddify.properties`. The build stops when the files
differ, the tests run with exactly these files, and `chiddify --version` and
`chiddify doctor` report them.

To move to another core, change those four lines, raise chiddify's version, and make a
release. Read the core's changes first: new server types stay refused until someone adds them
to `importer/Guard.java`, and the tests watch how the core looks up addresses.

## How users can check a package

GitHub signs a statement that this repository's workflow built the file:

    gh attestation verify chiddify_VERSION_amd64.deb --repo sepgh/chiddify

`chiddify update`, with a signature from a key that never goes to GitHub, is planned in the
[design](superpowers/specs/2026-12-26-chiddify-design.md) and not built yet. Until then, users
install new versions by hand.
