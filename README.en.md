# Xingbian

[中文](README.md)

**Turn the audio and video on your phone into what you need.**
Convert, edit on a timeline, and build a 3D binaural sound field in one app. ASMR and head-mic recordings get extra care.

[Download](https://github.com/wwlgter/xingbian/releases/latest) · [Screenshots](#what-it-looks-like) · [Features](#what-it-can-do) · [Build it yourself](#build-it-yourself) · [Issues](https://github.com/wwlgter/xingbian/issues)

![Home, light theme](docs/screenshots/home-light.png)

## What it can do for you

- **Pull a clean audio track out of a video.** If the stream can be copied, it is. If not, it goes to FLAC without loss.
- **Edit an ASMR recording on your phone.** Split left and right into two tracks, set each volume, drag clips around, cut the parts you do not want, export.
- **Give a recording a binaural direction.** Put a source in front of the left ear, above the head or behind you, and hear it move around the head.
- **Listen before you cut.** Real-time audition, no time limit, changes are audible while you drag.
- **Make a video smaller or change its format.** Lossless trim without re-encoding, change resolution, frame rate or codec, or just remux.

## Made for ASMR and head-mic recordings

If you record with a head mic (KU 100, 3Dio and the like), this is the part you will use.

- **True 3D binaural.** 168 directions of KU 100 (subject D1) HRIRs from the University of York's SADIE II dataset. Each ear is convolved separately, rather than just turning the volume left or right.
- **3D sound-field editor.** The semi-transparent head is Lee Perry-Smith's head scan (CC BY 3.0). Sphere shell, field lines, particles and rotation arcs are drawn live with OpenGL ES. Drag a dot on the head to set direction and elevation, drag empty space to orbit, pinch to zoom.
- **Split by channel.** A stereo recording becomes “Track 1 · Left” and “Track 2 · Right”, each with its own place on the timeline, volume and 3D position.
- **Real-time audition.** Drag a clip, change volume or move a source in 3D and the sound you are hearing follows immediately. No waiting for a render, and no 20-second limit.
- **Keep the original quality.** The default preset is “Best quality (extract original)”. Stream-copy when possible, otherwise lossless FLAC. No denoise, loudness change, channel or sample-rate change by default.
- **Presets that change the sound say so.** “Voice repair” denoises and targets −16 LUFS, and its description says that. “Binaural surround (headphones)” uses real HRTF to place the left and right channels beside the head; you will not hear it on a phone speaker.

## What it looks like

| Light | Graphite | Home layout |
| --- | --- | --- |
| ![Home, light](docs/screenshots/home-light.png) | ![Home, graphite](docs/screenshots/home-dark.png) | ![Home layout settings](docs/screenshots/home-layout.png) |

The first screen is the home page: pick a file, open a tool, check recent tasks, scroll down for presets. A preset only starts a conversion when you tap it.

The second image shows the two themes, which follow the system by default. On the third you can reorder or hide home modules and turn individual tool shortcuts on or off.

## What it can do

**Audio editing**

- Multitrack timeline: waveform clips, drag to move, drag edges to trim, split at the playhead, duplicate, delete, add track, duplicate track
- Undo and redo; snapping to 0, playhead or clip edges
- Track headers with numbers and channel names; per-track mute and volume; master volume, bass, treble, denoise and loudness
- Export M4A (AAC 256k), MP3 (320k), FLAC, WAV (24-bit)

**3D sound field**

- Add, duplicate and delete sources; source can be both channels, left or right
- Azimuth, elevation, delay, gain and global rotation (clockwise or counter-clockwise, with adjustable period)
- Quick layouts: single point, clockwise, counter-clockwise, front-back

**Conversion**

- Audio presets: Best quality (extract original), MP3 HQ 320k, M4A HQ AAC 256k, Lossless FLAC, Lossless WAV (24-bit), Voice repair, Binaural surround (headphones), Podcast 192k, Music hi-fi 320k, Audiobook (space-saving), Ringtone
- Video presets: MP4 1080p, MP4 720p, Video copy/remux
- Image presets: JPG, PNG
- Task page shows live progress, speed and elapsed time, then what the output actually is

**Video editing**

- Lossless trim (parameters unchanged) and precise trim
- Resolution, frame rate, H.264/H.265/VP9/MPEG-4, CRF, rotation, mute, volume
- Extract audio, capture a frame

**Interface**

- Light warm-white and graphite-black themes, follows the system by default
- Home dashboard, customisable home layout, Lucide icons

## What it deliberately does not do

- **It does not ask for Internet permission.** No account, no uploads; conversion and editing happen on the phone.
- **It does not call a lossy format lossless.** MP3 and AAC cannot restore the original audio. Stream-copy when possible; when transcoding, it says so.
- **It does not change your sound behind your back.** Denoise, loudness normalisation and EQ only run when you pick the preset that does them.
- **It states what is missing.** The timeline works on one source file split into multiple tracks; multi-file mixing is not implemented. There is no image editor yet. WebP can be read but not written. Editing needs local files; files picked through the system picker can be converted but not opened in the editors.

## Download and get started

Go to [Releases](https://github.com/wwlgter/xingbian/releases) and download `Xingbian-11-phone.apk` (arm64, Android 10+). For emulators, use `Xingbian-11-emulator.apk` (x86_64).

1. Install and open; the theme follows the system.
2. Just converting: tap “Convert” on the home page, pick files. The default preset is “Best quality”.
3. Editing: tap “Edit”, pick an audio file, drag on the timeline.
4. 3D: tap “3D sound field”, pick an audio file.

The first real-time audition decodes the source to PCM first, so a long file sits on “Preparing…” for a few to a few dozen seconds. Preview cache is about 11 MB per minute.

## Build it yourself

Push to `main` and GitHub Actions builds it; APKs are in the Actions artifacts.

For a local build you need JDK 17, the Android SDK, NDK 26.1.10909125 and CMake 3.22.1.

```bash
./gradlew assembleDebug
```

The engine tests do not need Android:

```bash
cd engine-test && ./run.sh
```

## How it is built

| Part | Approach | Why |
| --- | --- | --- |
| UI | Kotlin + Jetpack Compose (Material3) | Themes, home and timeline are Compose; light/dark follows the system |
| Conversion | Pure-Java engine builds ffmpeg arguments; ffmpeg-kit full-gpl 8.1.9 | FFmpeg does the work; we control copy vs transcode, sample rate, channels and metadata |
| Real-time audition | C++17 + NDK + AAudio | Parameter edits send a small snapshot to the audio thread instead of running ffmpeg again |
| Audio cache | 48k stereo 16-bit PCM file, mmap in C++ | Long files do not fill memory and playback has no time limit |
| 3D | Hand-written OpenGL ES 2.0 (GLSurfaceView, shaders, VBO) | No big dependency; depth and alpha blending are real, so the scene has honest front/back order |
| Binaural data | SADIE II (Apache-2.0), KU 100 D1, 168 directions | Public measurement data, bundled in the APK, works offline |
| Head model | Lee Perry-Smith scan (CC BY 3.0) | Real head and ear shapes, not a drawing |
| Icons | Lucide (ISC) | Open-source line icons that fit both themes |
| Tests | 189 engine tests against real ffmpeg; Paparazzi screenshots; GitHub Actions | Parameter changes have regression checks; screenshots keep the UI honest |

How “Best quality” decides:

- Stream-copy when possible: AAC or ALAC → M4A, MP3 → MP3, FLAC → FLAC, Opus → `.opus`, Vorbis → `.ogg`, PCM(LE) → WAV.
- Anything else: lossless transcode to FLAC.

Metadata (title, artist, album) and cover art are kept where the container supports them. After a task finishes, the output file is probed and the codec, sample rate, channels, bit rate, bit depth and whether it was stream-copied are shown.

## Repository layout

- `app/`: Android app. The real-time audio engine lives in `app/src/main/cpp/audio_engine.cpp`
- `engine/`: pure-Java conversion arguments, presets and MediaInfo
- `engine-test/`: tests run against real ffmpeg
- `desktop/`: early desktop draft
- `tools/`: icon generation and other scripts

## Known issues

- Real-time preview handles up to 64 clips per track and 24 tracks; exceeding this is reported in the editor (export follows the same limit).
- Preview PCM for long files takes disk space, about 11 MB per minute; the cache can be cleared after leaving the editor. Since 0.9.0 it is pre-decoded in the background when the editor opens and written atomically via a temp file.
- Denoise and loudness normalization are export-only; the real-time preview does not include them (labelled in the UI). Bass, treble, master gain, per-clip gain and fades are live.
- 0.9.0 unified export/preview levels (HRIR energy normalization, multi-source headroom, soft limiting) and switched the fallback preview to lossless FLAC. 3D rendering and AAudio output still depend on the device. If something goes wrong, open an issue with your device and Android version; for crashes, paste `crash-last.txt` from the app or output directory.

## License and credits

The repository is GPL-3.0 (because it depends on ffmpeg-kit full-gpl).

- SADIE II HRTF: University of York, Apache-2.0
- Lee Perry-Smith head scan: CC BY 3.0 (Infinite-Realities / triplegangers)
- Lucide icons: ISC
- FFmpeg / ffmpeg-kit: FFmpeg is LGPL/GPL, ffmpeg-kit full-gpl is GPL

License files live in `app/src/main/assets/licenses/` and `app/src/main/assets/hrtf/LICENSE-SADIE.txt`.
