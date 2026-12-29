# Building Faceplate

## What you need

- JDK 21
- Android SDK with platform 37.2, build-tools, NDK 28.2.13676358 and CMake 3.31.6
- for the native libraries: a shell with `make`, `curl`, `tar` and `sha256sum`. Linux and macOS have it; on Windows use MSYS2 with `make` and `diffutils`
- about 3 GB of free space

## 1. Native libraries, once

FFmpeg, libopenmpt and TagLib are not in the repository. The scripts download the exact versions, check their SHA-256 and build them. The folder must have no spaces in its path.

```sh
export ANDROID_NDK=$ANDROID_HOME/ndk/28.2.13676358
export CMAKE_DIR=$ANDROID_HOME/cmake/3.31.6/bin
export NATIVE_DIR=$HOME/faceplate-native

tools/fetch-sources.sh
for abi in arm64-v8a armeabi-v7a x86_64; do
  tools/build-ffmpeg.sh $abi
  tools/build-deps.sh $abi
done
```

FFmpeg is configured for audio only: no network, no encoders, no video, nothing under the GPL.

## 2. The app

Create `local.properties`:

```
sdk.dir=/path/to/android-sdk
faceplate.native=/path/to/faceplate-native
```

```sh
./gradlew :app:assembleDebug                 # for all kinds of processors
./gradlew :app:assembleDebug -Pabi=x86_64    # for the emulator only, quicker
```

| Variant | Package | For |
|---|---|---|
| `debug` | `app.faceplate.player.debug` | developing |
| `preview` | `app.faceplate.player.preview` | trying out: optimised like the release, signed with the debug key |
| `release` | `app.faceplate.player` | publishing |

The small APKs for downloading are the preview, built for one kind of processor at a time: `./gradlew :app:assemblePreview -Pabi=arm64-v8a`.

## 3. A signed release (Windows)

```powershell
powershell -ExecutionPolicy Bypass -File tools\make-keystore.ps1   # once: makes the key, asks for a password
powershell -ExecutionPolicy Bypass -File tools\release.ps1         # builds dist\Faceplate-<version>.aab and .apk
```

The key lies outside the repository and the password is in no file. On other systems make a key with `keytool`, write `storeFile` and `keyAlias` into `keystore.properties`, and run `FACEPLATE_KEY_PASSWORD=... ./gradlew :app:bundleRelease :app:assembleRelease --no-daemon --no-configuration-cache`.

Raise `versionCode` in `app/build.gradle.kts` before every update.

## 4. Tests

```sh
./gradlew :app:testDebugUnitTest                      # playlists, lyrics, CUE, editor
./gradlew :app:connectedDebugAndroidTest              # templates, photos of sheets, .wsz, widgets, browsing as from a car
```

The second one uninstalls the debug app when it is done. The tests of browsing need more than ten tracks in the library of the app, and are skipped otherwise.

The sound engine has a test program of its own. It plays every format to the end, jumps around in it, compares pitch and length, and measures the equalizer, the joins between tracks, the loudness meter and the DSD modulator:

```sh
python tools/make-test-audio.py <folder>      # needs ffmpeg; see the top of the file
tools/test-engine.sh <folder>                 # runs on the connected device
tools/test-usb.sh                             # the USB driver against software DACs, on an emulator with root
```

## 5. Drawings

The built-in faceplates, the icon and the font Ballpoint are drawn by programs in `tools/skins` (Python with Pillow and NumPy). `sh tools/widget-previews.sh` and `sh tools/templates.sh` take the pictures of the widgets and the templates from a device on which the tests have just run.

## Adding an element to the panel

`skin/assets/layout.json` is the only place that knows where things are. An element added there appears on the screen, in the touch areas, on the templates and in the editor. What it does goes into `Deck.kt`, and its colour on the map at the *end* of the list in `MapColors.kt`, so that old maps keep working.
