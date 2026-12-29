<p align="center">
  <img src="store/graphics/feature-1024x500.png" alt="Faceplate: plays nearly everything, wears whatever you draw" width="100%">
</p>

<p align="center">
  <a href="https://github.com/witchunter44/faceplate/releases/download/v1.0.0-preview/Faceplate-1.0.0-preview.apk"><img src="https://img.shields.io/badge/download-APK%20for%20Android-3ddc84?style=for-the-badge&logo=android&logoColor=white" alt="Download the APK for Android"></a>
</p>

<p align="center">
  <a href="LICENSE"><img src="https://img.shields.io/badge/licence-GPL--3.0--or--later-c9a94b?style=flat-square" alt="Licence: GPL 3.0 or later"></a>
  <img src="https://img.shields.io/badge/Android-8.0%2B-3ddc84?style=flat-square" alt="Android 8.0 or newer">
  <img src="https://img.shields.io/badge/ads-none-5b6b8c?style=flat-square" alt="No ads">
  <img src="https://img.shields.io/badge/internet_permission-none-5b6b8c?style=flat-square" alt="No internet permission">
</p>

A music player for Android in the manner of the year 2000, whose face you can take off and draw yourself: in a drawing program, in the app, or with pens on a sheet of paper.

No ads, no accounts, no tracking. The app does not even ask for access to the internet.

**[Download](#download)** · **[Draw a faceplate](docs/DRAWING.md)** · **[Templates](docs/templates)** · **[Build it](docs/BUILDING.md)** · **[Contribute](CONTRIBUTING.md)** · **[Privacy](docs/PRIVACY.md)**

## Download

**[Faceplate-1.0.0-preview.apk](https://github.com/witchunter44/faceplate/releases/download/v1.0.0-preview/Faceplate-1.0.0-preview.apk)** (8 MB) is the one for nearly every phone and tablet with Android 8.0 or newer.

If Android says that it does not fit your device, take [the one for older 32-bit phones](https://github.com/witchunter44/faceplate/releases/download/v1.0.0-preview/Faceplate-1.0.0-preview-armv7.apk) or [the one for Intel Chromebooks and emulators](https://github.com/witchunter44/faceplate/releases/download/v1.0.0-preview/Faceplate-1.0.0-preview-x86_64.apk).

Open the file on the phone and allow your browser to install apps when Android asks. This is a preview, signed with a test key. The final version will install next to it as a separate app.

So far Faceplate has been tested on Android 8 and 16 emulators, and the USB driver against DACs simulated in software. If you try it with a real DAC, in a car, or on an unusual phone, [say how it went](https://github.com/witchunter44/faceplate/issues).

## Six faces to start with

![Deck 2000, Jelly, Bakelite, Bathyscaphe, Minidisc and Ballpoint](docs/pictures/faceplates.png)

Deck 2000, Jelly, Bakelite, Bathyscaphe, Minidisc and Ballpoint. In Bathyscaphe the depth gauge shows how far into the track you are.

## Or draw your own

1. Take a [template](docs/templates): a PNG for a drawing program, or a PDF to print.
2. Paint over it. One sheet is enough.
3. Add the picture in the app, or photograph the paper.

![A coloured sheet lying on a table, and the working player made from it](docs/pictures/paper.jpg)

*A coloured sheet and the player that the app made from it. This sheet and its photo were simulated on a computer to test the import.*

The app finds the corners of the sheet, straightens it, evens out the light and puts the clock, the spectrum and the sliders where they belong. Whatever you leave empty is filled in for you.

<table>
  <tr>
    <td width="33%"><img src="store/screenshots/phone-6-editor.png" alt="The editor with the Play button selected"></td>
    <td width="33%"><img src="store/screenshots/phone-8-ballpoint.png" alt="The faceplate Ballpoint, which looks like pen on squared paper"></td>
    <td width="33%"><img src="store/screenshots/phone-7-lyrics.png" alt="Lyrics that follow the song"></td>
  </tr>
  <tr>
    <td align="center">Move, stretch and hide every button</td>
    <td align="center">Use your own handwriting as the font</td>
    <td align="center">Sing along</td>
  </tr>
</table>

You can also load your own TTF and OTF fonts, open classic `.wsz` skins, and share a finished face as one `.faceplate` file. All of it is described in [Drawing a faceplate](docs/DRAWING.md).

## What it plays

| Kind | Formats |
|---|---|
| **Lossless** | FLAC, ALAC, WAV, AIFF, APE, WavPack, TTA, TAK, Shorten, MLP, TrueHD |
| **Lossy** | MP3, AAC, Ogg Vorbis, Opus, WMA, Musepack, AC-3, DTS, AMR, RealAudio |
| **DSD** | DSF and DFF, DST too |
| **Tracker modules** | MOD, XM, S3M, IT and some twenty more |
| **Lists** | M3U, PLS, and CUE sheets, which are split into tracks |

Files with copy protection do not play.

## What else it does

- **Equalizer.** Ten bands with presets, or a curve drawn with a finger. Linear-phase mode for those who want it.
- **One 32-bit engine for everything.** Gapless playback, crossfade, ReplayGain, and loudness levelling for files without it.
- **USB DACs.** Around Android's mixer, bit for bit, up to 768 kHz, with optional upsampling. DSD goes out natively, as DoP or as PCM.
- **Library.** Playlists, search, tag editing with covers, synced lyrics from LRC files or tags.
- **Around the phone.** Five home-screen widgets that wear the same faceplate, Android Auto, sleep timer, TalkBack.
- **Big screens.** Tablets and Chromebooks get two columns.

![Minidisc on a tablet](store/screenshots/tablet-2-minidisc.png)

## Building it yourself

Scripts fetch and build the native libraries first; after that it is one command. All of it is in [Building Faceplate](docs/BUILDING.md).

```sh
./gradlew :app:assembleDebug
```

## What is where

| Folder | What is in it |
|---|---|
| [`engine/`](engine) | the sound engine in C++ (decoding, equalizer, mixing, USB) and its Kotlin side |
| [`app/`](app) | the player, library, widgets, faceplate editor (Kotlin, Compose) |
| [`skin/assets/`](skin/assets) | `layout.json`, from which the screen, the touch areas and the templates are all made; the built-in faceplates |
| [`tools/`](tools) | scripts: native libraries, tests, the programs that draw the built-in faceplates, release |
| [`docs/`](docs) | guides, templates, privacy policy |
| [`store/`](store) | texts and pictures for app stores |

## Licence

Faceplate is free software under the [GNU General Public License 3.0](LICENSE) or later. The templates, the built-in faceplates, `tools/skins` and the font Ballpoint are in the public domain ([CC0 1.0](https://creativecommons.org/publicdomain/zero/1.0/)): do with them what you like.

It contains FFmpeg (LGPL 2.1+), libopenmpt (BSD 3-Clause), TagLib (LGPL 2.1 / MPL 1.1), utfcpp (Boost), AndroidX and Media3 (Apache 2.0) and fonts derived from Silkscreen, DejaVu and Liberation. The full texts are in [skin/assets/licences](skin/assets/licences) and in the app under Menu, About Faceplate.

Faceplate has no connection with Winamp or its owners. It can read skins made for it; none are included.

The built-in faceplates were designed with [y2k-era-design](https://github.com/witchunter44/y2k-era-design). The bands and songs in the pictures are made up.
