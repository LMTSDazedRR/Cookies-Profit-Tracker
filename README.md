# Cookie's Profit Tracker

Open-source distribution repository for Cookie's Profit Tracker and its Fabric client-side downloader.

This repository contains the source for a small Fabric mod that checks the player's exact Minecraft version, downloads the matching Cookie's Profit Tracker JAR from this repository, verifies its SHA-256 checksum, and installs it into the player's `mods` folder.

## Supported Minecraft versions

- `1.21.11`
- `26.1`
- `26.1.2`
- `26.2`

## Install (players)

1. Install Fabric Loader for your Minecraft version.
2. Download the **Cookie's Profit Tracker Downloader** JAR from the [Releases](../../releases) page (once a release is published).
3. Put the downloader JAR in your Minecraft `mods` folder.
4. Launch Minecraft. The downloader checks `versions.json` and downloads the matching tracker JAR automatically.
5. Restart Minecraft after the first successful download so Fabric can load the downloaded mod.

## Build the downloader

Requires JDK 21 and Gradle 9.6.0:

```bash
gradle build
```

The compiled JAR is written to `build/libs/`. GitHub Actions builds the downloader on pushes and pull requests. Pushing a tag such as `v1.0.0` builds and publishes a GitHub release containing the downloader JAR.

## Repository layout

```text
mods/<minecraft-version>/       # Version-specific tracker JARs (to be published)
versions.json                   # Exact-version download manifest + SHA-256 hashes
src/main/java/                  # Downloader source
src/main/resources/             # Fabric mod metadata
.github/workflows/              # Automated build and release workflow
```

## How it works

At client startup, the downloader reads the Minecraft version from Fabric Loader, fetches `versions.json` from the `main` branch, downloads the matching JAR from the repository's `mods/` directory, and verifies the SHA-256 checksum and Fabric mod ID before installing it. If the exact Minecraft version is not listed, it leaves the installation unchanged.

If an older `cookiesprofittracker` JAR is already in the top-level `mods` folder, the downloader moves it into `mods/.cookies-profit-tracker-backup/` instead of deleting it. It does not replace the managed JAR until the downloaded file passes validation.

## Adding a Minecraft version

1. Put the matching original JAR at `mods/<version>/cookies-profit-tracker-<version>.jar`.
2. Add that exact version to `versions.json`.
3. Set `file` to the repository-relative JAR path and `sha256` to the JAR's SHA-256 digest.
4. Verify the JAR's `fabric.mod.json` declares mod ID `cookiesprofittracker`.

The downloader requires an exact version match; it does not guess or substitute another build.

## License

The downloader source and repository documentation are licensed under the MIT License. See [LICENSE](LICENSE). The license for the original tracker JARs should be confirmed by their copyright holder before redistribution.
