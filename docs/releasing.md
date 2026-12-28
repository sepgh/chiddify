# Releasing

GitHub builds releases. A person starts one, signs it and publishes it.

1. Raise `<version>` in `pom.xml`, say what changed in `CHANGELOG.md`, and merge that to `main`.
2. Start the workflow: on GitHub, Actions > Release > Run workflow, or

       gh workflow run release.yml -R sepgh/chiddify

   It refuses a version that is already released. It runs all tests, builds the package in a
   Debian 13 container, installs it, tests the installed program, installs the other one in Fedora,
   and creates a **draft** release with both packages and `SHA256SUMS`. Nobody else can see a draft.
3. Test the package in the cui-linux VM: see [Building and testing](building.md).
4. Sign it, on the computer that has the private key:

       scripts/sign-release.sh VERSION

   This only accepts a commit that is in the `main` of your own copy, so that someone who takes
   over the GitHub account cannot get anything signed: look at what is new before you merge it
   there. It lists the changes, checks that the workflow built the packages from that commit, and
   adds `release.json` and `release.json.sig` to the draft.
5. Open the draft on the [releases page](https://github.com/sepgh/chiddify/releases) and press
   **Publish release**. This creates the tag, and `chiddify update` finds the release from then
   on. To stop instead, delete the draft.

Running the workflow again replaces the draft of the same version, so sign it again.

`chiddify update` only looks at the release that GitHub calls the latest. If that one is not
signed, nobody is offered an update.

## The core

Every version of chiddify belongs to one version of hiddify-core. The package contains it, and
chiddify never downloads a core or uses another one that is installed. The version and its
checksums are in `src/main/resources/chiddify.properties`. The build stops when the files
differ, the tests run with exactly these files, and `chiddify --version` and
`chiddify doctor` report them.

To move to another core, change those four lines, raise chiddify's version, and make a
release. Read the core's changes first: new server types stay refused until someone adds them
to `importer/Guard.java`, and the tests watch how the core looks up addresses.

## The signing keys

`chiddify update` accepts a release only when `release.json` is signed by one of two Ed25519
keys. Their public halves are in `src/main/resources/chiddify.properties`. The private halves
were made on the owner's computer and must never go to GitHub or into this repository:

| File | Use |
|---|---|
| `~/.config/chiddify-release/update.pem` | signs releases |
| `~/.config/chiddify-release/spare.pem` | for the day the first one is lost or stolen |

Move `spare.pem` to a place that is not this computer, such as a USB stick, and back up
`update.pem` as well. They have no password; `openssl pkey -aes256 -in update.pem -out new.pem`
makes a copy that has one.

- **The first key is lost:** make a new one, put its public half in place of `update.key`, and leave
  `update.spare.key` as it is. Sign that release with the spare
  (`CHIDDIFY_RELEASE_KEY=/path/spare.pem`), which is the only key that installed copies still
  accept. Releases after it can use the new key, for everyone who has that version. The script
  refuses a key that the previous release does not know.
- **The first key is stolen:** the same, at once. Copies that have not updated yet still trust the
  stolen key, so tell users about it.
- **Both are lost:** users have to install the next version by hand.

## How users can check a package

GitHub signs a statement that this repository's workflow built the file:

    gh attestation verify FILE --repo sepgh/chiddify

`chiddify update` does not need this. It checks the owner's signature, which covers both packages.
For the same reason the Fedora package has no signature of rpm's own kind.
