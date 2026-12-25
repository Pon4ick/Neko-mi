<div align="center">

<img src=".github/assets/neko-mi-blue.png" width="124" alt="Neko-mi cat logo">

# Neko-mi

**MangaDex and independent catalogs in one Android reader.**

[![Version including previews](https://img.shields.io/github/v/release/Pon4ick/Neko-mi?include_prereleases&sort=date&label=version&color=0058a0)](https://github.com/Pon4ick/Neko-mi/releases)
[![Total downloads](https://img.shields.io/github/downloads/Pon4ick/Neko-mi/total?color=0058a0)](https://github.com/Pon4ick/Neko-mi/releases)
[![License: Apache 2.0](https://img.shields.io/badge/license-Apache%202.0-092747)](LICENSE)

[![Stable releases](https://img.shields.io/badge/Stable-Releases-0058a0?style=for-the-badge&logo=android&logoColor=white)](https://github.com/Pon4ick/Neko-mi/releases?q=prerelease%3Afalse)
[![Preview releases](https://img.shields.io/badge/Preview-Releases-092747?style=for-the-badge&logo=github&logoColor=white)](https://github.com/Pon4ick/Neko-mi/releases?q=prerelease%3Atrue)

[Get started](#get-started) · [Compare apps](#compare-apps) · [Report a bug](https://github.com/Pon4ick/Neko-mi/issues/new/choose)

</div>

Neko-mi builds on [Neko](https://github.com/nekomangaorg/Neko). Keep MangaDex login and library sync, or add titles from extensions without a MangaDex account. Link two editions to see their chapters together while keeping progress and downloads with the original source.

## Screenshots

<p align="center">
  <img src=".github/assets/mi-library.png" width="210" alt="Library with titles from MangaLib and InkStory">
  <img src=".github/assets/mi-details.png" width="210" alt="Solo Leveling details and chapter list">
  <img src=".github/assets/mi-extensions.png" width="210" alt="Installed and available extensions filtered by language and name">
  <br>
  <img src=".github/assets/mi-search.png" width="210" alt="Search results from MangaDex, InkStory and MangaLib">
  <img src=".github/assets/mi-sources.png" width="210" alt="Enabled sources and their response times">
  <img src=".github/assets/mi-merge.png" width="210" alt="Merge dialog for selecting a second edition">
</p>

## Compare apps

| Reading workflow | Neko-mi | [Neko](https://github.com/nekomangaorg/Neko) | [Mihon](https://github.com/mihonapp/mihon) |
| --- | --- | --- | --- |
| Start browsing | Built-in MangaDex or extensions | Built-in MangaDex | Install a source extension |
| Add titles outside MangaDex | Independent extension entries | Merge additional chapters into a MangaDex title | Independent extension entries |
| Use MangaDex | Native account and library sync | Native account and library sync | Via an extension |
| Read offline | Download chapters | Download chapters | Download chapters |
## Get started

1. Open [Neko-mi releases](https://github.com/Pon4ick/Neko-mi/releases). Choose a release and install `Neko-mi-universal.apk`. A release marked **Pre-release** is a Preview build.
2. Open Browse to use MangaDex. For other catalogs, add a repository or install a compatible extension APK. Neko-mi does not bundle third-party repositories.
3. Review the extension before you grant trust. Extensions run code inside the app. Installing a package or restoring a backup does not grant trust.

Search across sources, save titles, download chapters for offline reading and link editions manually. Linking keeps each chapter with its source. Extension compatibility varies by package and version.

## Updates

**Stable** is the default update channel, even after you install a Preview. Select **Preview** in the update settings to receive both Preview and Stable releases. Switching back to Stable waits for a newer stable build. If your build has no update feed, use the releases page.

## Protect your library

Create a full Neko-mi backup before switching builds. Include chapters and history. Copy downloaded files separately. The original Neko export only includes compatible MangaDex entries. Keep the original installation until you verify the restored library, progress and downloads.

## Feedback and privacy

[Report Neko-mi issues here](https://github.com/Pon4ick/Neko-mi/issues/new/choose). Include the build label, app and Android versions, source, extension version and steps to reproduce. Remove personal data and credentials from logs. Never attach a library backup to a public issue.

Analytics and crash reporting default to off. Accessing a catalog, extension repository or update feed contacts the corresponding service. Third-party extensions can contact their own services. Neko-mi hosts no manga and has no affiliation with content providers.

## Credits and license

Thanks to [Neko contributors](https://github.com/nekomangaorg/Neko/graphs/contributors) and the [Mihon project](https://github.com/mihonapp/mihon) for the extension compatibility reference. This fork modifies Neko to add independent sources, linked entries, backup support and separate release channels.

[Apache License 2.0](LICENSE)

Copyright 2015 Javier Tomás

Modifications copyright (C) 2019 NekoMangaOrg
