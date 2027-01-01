<p align="center">
  <img src="docs/svara-banner.jpg" alt="Svara — Music Player & AI Karaoke Studio" width="100%">
</p>

<h3 align="center">Modern Android music player with an on-device AI Karaoke Studio.</h3>

<p align="center">
  <b>Svara</b> is a free, open-source music player forked from the <a href="https://github.com/justshivv/Opentune"><b>OpenTune</b></a> (NepTune) UI — redesigned with Svara branding and expanded with a built-in, on-device AI Karaoke Studio. No ads. No subscription.
</p>

<p align="center">
  <a href="https://github.com/ishubham1312/Svara/releases/tag/v1.2.2"><img src="https://img.shields.io/badge/release-v1.2.2-B17AF9?style=flat-square" alt="Release v1.2.2"></a>
  <img src="https://img.shields.io/badge/Android-8.0%2B%20(API%2026)-1C162E?style=flat-square&logo=android&logoColor=C99EFF" alt="Android 8.0+">
  <img src="https://img.shields.io/badge/Kotlin-Jetpack%20Compose-8C52E5?style=flat-square&logo=kotlin&logoColor=white" alt="Kotlin and Jetpack Compose">
  <a href="LICENSE"><img src="https://img.shields.io/badge/license-GPL--3.0-blue?style=flat-square" alt="License: GPL-3.0"></a>
</p>

<p align="center">
  <a href="https://github.com/ishubham1312/Svara/releases/latest"><b>Download APK</b></a>
  &nbsp;·&nbsp;
  <a href="#karaoke-studio"><b>Karaoke Studio</b></a>
  &nbsp;·&nbsp;
  <a href="#features"><b>Features</b></a>
  &nbsp;·&nbsp;
  <a href="#build-from-source"><b>Build</b></a>
  &nbsp;·&nbsp;
  <a href="#acknowledgements--fork-notice"><b>Credits</b></a>
</p>

---

## About Svara

Svara is a **fork built on top of the [OpenTune](https://github.com/justshivv/Opentune) UI** (upstream later renamed **NepTune**), retaining its fluid Material 3 / Liquid Glass interface and rich audio architecture while establishing Svara's own visual identity and karaoke workflow:

- **Svara identity** — five-bar violet waveform mark (`#C99EFF → #B17AF9 → #8C52E5`), obsidian-violet adaptive and themed launcher icons, opening reveal animation, pull-to-refresh mark, share cards, and settings watermark.
- **Built-in AI Karaoke Studio** — on-device Spleeter 2-stem ONNX vocal/accompaniment separation, real-time vocal cut, musical key detection, pitch transpose, and tempo control integrated directly into Now Playing.

---

## Karaoke Studio

Open the **Karaoke** sheet directly from Now Playing to turn any track into a sing-along session:

| Capability | Details |
|---|---|
| **AI Studio (Spleeter ONNX)** | On-device 2-stem separation (`vocals` & `accompaniment`) powered by ONNX Runtime with overlapped UNet context, full 0–22.05 kHz spectrum restoration, Mid-only residual vocal cleanup (220 Hz–4.8 kHz), bass-bleed protection, optional auto-prepare on play, and local render caching. |
| **Instant Cut** | Zero-wait center vocal suppression slider with quick presets (`Off`, `50%`, `80%`, `Max`). |
| **Key & Pitch Transpose** | Live musical key detection with `-6` to `+6` semitone stepper and horizontal note selector showing the transposed key in real time. |
| **Tempo & Speed** | Real-time playback speed adjustment paired with live BPM readout. |

---

## Features

| Feature | What it does |
|---|---|
| **Stream engines & fallback** | InnerTubeX with automatic client-walk and NewPipeExtractor fallback, test-fetched URLs, and background quality upgrades. |
| **Lossless & custom addons** | Connect HTTP audio addons for FLAC streams and downloads, plus optional JioSaavn 320 kbps fallback. |
| **Studio audio & EQ** | 15-band ISO equalizer, 8,000+ AutoEq headphone profiles, loudness normalization, Clarity curve, crossfade (1–12 s), and optional bit-perfect USB DAC output (Android 14+). |
| **Remix & spatial sound** | One-tap slowed + reverb, nightcore, vaporwave, 8D/3D spatial sound, bass boost, speed, and pitch controls. |
| **Word-by-word lyrics** | Multi-source synced lyrics with offline caching and floating/outside lyrics support. |
| **Discovery & social** | Daily mixes, autoplay recommendations, Listen Together rooms, live radio, podcasts & audiobooks, and one-tap song recognition. |
| **Player UI & widgets** | Seven player layouts with frosted & Liquid Glass styling, themed Svara app icons, tablet layouts, Android Auto, and home-screen widgets (Retro TV, Frost, Glass, Nightstand, Marquee, Cassette, Pocket Player, Music Hub). |
| **Library & integrations** | Offline downloads, local files, Spotify/YouTube playlist imports, Last.fm & ListenBrainz scrobbling, Subsonic support, and optional Telegram music source via TDLib. |

---

## Download & Install

Grab the latest Android APK from the [Releases](https://github.com/ishubham1312/Svara/releases/latest) page:

- **Latest release:** [`Svara-v1.2.2.apk`](https://github.com/ishubham1312/Svara/releases/tag/v1.2.2) (`versionName 1.2.2` · `versionCode 50` · `svara` variant)
- **Requirements:** Android 8.0+ (`minSdk 26`, `targetSdk 36`)
- **Size:** 134,555,040 bytes (~128 MB)
- **SHA-256:** `83a1b93c7bf156bbccf0259384ae3f8cf1fc2757cd74ace26922f8f7c51861fa`

> **Note:** The `svara` variant currently uses `applicationId: com.opentune` and the debug signing key. Uninstall any differently signed `com.opentune` build before installing.

---

## Build from Source

Prerequisites: **JDK 17+** and **Android SDK Platform 37**.

```bash
# Build Svara variant APK
./gradlew assembleSvara

# Build debug APK
./gradlew assembleDebug

# Run unit tests
./gradlew testDebugUnitTest
```

If building the `release` variant locally without prebuilt TDLib native libraries, see [third_party/tdlib/README.md](third_party/tdlib/README.md) or pass `-PskipTdlibCheck=true` (Telegram music source will be disabled). For full module layout and signing details, see [docs/building.md](docs/building.md).

---

## Acknowledgements & Fork Notice

Svara is a **community fork of the [OpenTune](https://github.com/justshivv/Opentune) UI** (subsequently named **NepTune** upstream), created and maintained by the OpenTune contributors under the **GNU General Public License v3.0**.

Svara also relies on open-source projects and data credited in [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md), including InnerTubeX, NewPipeExtractor, BitChord, Echo Music, Spotui, AutoEq, ONNX Runtime, Liquid Glass (`backdrop`), Haze, FFmpeg, ZXing, and TDLib.

---

## Disclaimer & Legal Notice

Svara is an independent open-source project. It is not affiliated with, endorsed by, or sponsored by Google LLC, YouTube, or YouTube Music.

- **Streams from original sources.** Svara does not host or redistribute media; playback streams from original sources or local device storage.
- **Your responsibility.** Use of third-party services through Svara must comply with their terms and applicable copyright law.
- **Upstream changes.** Features depending on third-party platforms may change or stop working over time.

## License

Licensed under the **GNU General Public License v3.0 (GPL-3.0)** in accordance with upstream OpenTune/NepTune. See [LICENSE](LICENSE) for full terms.
