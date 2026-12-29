# Third-party notices

Bullet IPTV itself is under the GNU General Public License, version 3 (see [LICENSE](LICENSE)). The parts below are by others and keep their own licences.

## In this repository

| Part | Where | Licence |
|---|---|---|
| Blood UI host code, from [Blood](https://github.com/anomalyco/blood) 0.0.23: the files changed here are in the repository, the others are copied from its packages when building (`tools/host.py`) | `phone/ios/host/`, `phone/droid/`, `phone/android/app/src/main/java/org/bloodlang/` | MIT, text below |
| Bricolage Grotesque | `phone/assets/fonts/` | SIL Open Font License 1.1, `BricolageGrotesque-OFL.txt` |
| Hanken Grotesk | `phone/assets/fonts/` | SIL Open Font License 1.1, `HankenGrotesk-OFL.txt` |
| Gradle wrapper | `box/gradle/wrapper/`, `phone/android/gradle/wrapper/` | Apache License 2.0 |

## Fetched when you build

These are not in the repository. They end up in the apps you build, so their terms apply if you pass such an app on.

| Part | Used by | Licence |
|---|---|---|
| [MPVKit](https://github.com/mpvkit/MPVKit) 1.1.1 with mpv, FFmpeg and the libraries they need | iPhone, Apple TV, Mac | LGPL 3.0; the libraries keep their own licences |
| [FFmpeg](https://ffmpeg.org) 8.1.1, built by `phone/android/ffmpeg.sh` | Android tablet and phone | LGPL 3.0 or later, as built here |
| [Mbed TLS](https://github.com/Mbed-TLS/mbedtls) 3.6.8, built by the same script | Android tablet and phone | Apache License 2.0 |
| [Jellyfin's FFmpeg decoder for Media3](https://github.com/jellyfin/jellyfin-androidx-media) | Android, Mi Box | GPL 3.0 |
| AndroidX, Media3, CameraX, OkHttp, ZXing, Kotlin | Android, Mi Box | Apache License 2.0 |
| [WABT](https://github.com/WebAssembly/wabt)'s wasm2c runtime | Mi Box | Apache License 2.0 |
| [SIMDe](https://github.com/simd-everywhere/simde) | Mi Box | MIT |
| Blood's standard library | all | MIT, and [Blood's own notices](https://github.com/anomalyco/blood/blob/v0.0.23/THIRD-PARTY-NOTICES.md) |
| Blood's UI packages | all but the Mi Box app | MIT, and [Blood's own notices](https://github.com/anomalyco/blood/blob/v0.0.23/THIRD-PARTY-NOTICES.md) |

## Blood

MIT License

Copyright (c) 2026 Anomaly

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
