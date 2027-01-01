<img src="docs/images/icon.png" width="96" alt="Bullet IPTV logo">

# Bullet IPTV

A fast player for large IPTV lists. You browse the list on an iPhone, an Android phone or tablet, or a Mac; the stream plays on that device, on a Chromecast or on a Mi Box connected to the TV. The Apple TV has an app of its own.

**This is a player only.** It contains no channels, movies or lists, and it does not say where to find any. You add your own M3U list from a file or from its address, and you are responsible for having the right to watch what is in it.

The apps are in English, Turkish, German, French, Spanish, Italian, Dutch and Portuguese; more languages are [one file each](#languages). The apps are not in any store: you build and install them yourself. Bullet IPTV is not affiliated with Xiaomi, Google or Apple.

## What it does

- Live, Movie and Series sections; episodes are grouped by series and season, the oldest or the newest first. That choice holds for the whole household and changes only what a page shows, not which episode comes next
- Search that is not tripped up by Turkish letter differences and returns results on every letter
- The TV app also works with the Mi Box's own remote alone: home, live, films, shows, search and settings. Hold OK on a film or channel to add it to your list; while something plays, up opens sound and subtitles, down the episodes, and on a live channel both change the channel
- TV remote control from the phone: seeking, volume, subtitles, next episode, iPhone lock screen buttons
- Shared favorites, continue watching and hidden groups across devices paired with the Mi Box
- Refreshing the list from its address at set intervals
- What is on now and next on a live channel, from the XMLTV guide that the list names (`url-tvg`) or from up to four addresses of your own. No guide comes with the app
- A programme guide by time for a group of channels, and a channel's day with short texts. On a channel whose provider keeps its past (`catchup` in the list), what is over can be watched again
- When a channel finds no programme or the wrong one, the phone, the tablet or the Mac can choose its channel in the guide by hand; the Mi Box then uses it too
- Sign in with a server, a user name and a password instead of an address, when the provider gave you those
- Series are shown with their own covers when the list comes from an account: after each download of the list the provider is asked once for them. Without an answer the last ones stay, and a series without a cover is shown with a picture of an episode
- When the subscription ends: from the list itself if it says so; for an account, the provider is asked once when you press the row in the settings, never by itself
- A backup of favourites, places, recent channels, hidden groups and settings in a file, on phones, tablets and the Mac. Addresses, the account and the PIN are not in it, and restoring only adds what is missing
- Up to five lists, one of them in use. Changing back to one that was there before is immediate; favorites and continue watching are common to all
- A PIN of four digits before hidden groups are shown again, on each device by itself. It stops somebody who holds the remote or the phone, not somebody who pairs another phone
- Channel numbers from the list: search by number, or the digit keys of the TV's remote
- What plays on the iPhone or the tablet itself goes on with its sound when the screen is locked or another app is in front, channels as well as films and series. The lock screen and the notification have the buttons: pause, jump, previous and next channel. A pause there gives the provider's connection back; the picture's data is still downloaded. A switch in the settings turns it off
- A sleep timer on the phones: 30, 60 or 90 minutes
- Casting to a Chromecast straight from the iPhone or tablet. The phone converts what the Chromecast cannot play while it streams, so the phone must stay on the home Wi-Fi; its screen may be off
- Casting to a Samsung TV the same way, over DLNA and without an app on the TV. Tried on one TV only, a UE40H5500 of 2014: films, channels, seeking, pause, volume, the sound track and subtitles work. Subtitles need a Matroska film with text (SRT) subtitles in it, H.264 and a sound the TV knows; such a film goes to the TV as it is
- A Mi Box that runs Bullet is also a Chromecast. The device page offers Bullet on it first, to be paired once, and says that the Chromecast is not in sync with it
- Several phones and one TV: a phone that chooses a TV sees what another one plays there, can pause or stop it, and asks before it puts its own film in its place. On a Chromecast or a Samsung TV, jumping, tracks and the next channel stay with the phone that feeds it
- While nothing plays, a chosen Chromecast shows films from all over the list, others each time, one picture after another. The app has to be open for this; a switch in the settings turns it off
- A Mac app with the same screens: menu bar, full screen, and keys (space, arrows, F, Esc, ⌘F). It pairs with the Mi Box through a link from the phone ("Add a Mac")
- One stream at a time: the old one closes before a new one opens elsewhere

Times measured with a list of 97,794 entries:

| | iPhone 16 | Redmi Pad 2 |
|---|---|---|
| First processing of the list | 0.1-0.25 s | 0.5 s |
| Later launches | 0.02 s | 0.07 s |
| Slowest search | 11 ms | 13 ms |

## Folders

| Folder | What is in it |
|---|---|
| `core/` | List core ([Blood](https://github.com/anomalyco/blood)): reading, groups, series, search, storage |
| `phone/app/` | Phone and tablet screens (Blood) |
| `phone/ios/`, `phone/android/` | The iPhone and Android shells that run the screens; the players are mpv and Media3 |
| `phone/macos/` | The Mac's window, keys and menu; it shares the player and the connection with `phone/ios/` |
| `box/` | Mi Box app (Kotlin, Media3) |
| `appletv/` | Apple TV app (Swift, UIKit): `core/` holds its rules, `app/` its pages; it shares the player with `phone/ios/` |
| `tv/` | The list core for the TVs: Blood. The Apple TV links it directly; for the Mi Box it is turned into C through WebAssembly because the box is 32-bit |
| `phone/words/` | The texts of all apps, one file for each language |
| `phone/native/` | C shared by both phones: conversation with a Chromecast, converting (FFmpeg) and the small server that a Chromecast or a Samsung TV reads from |
| `tools/` | Test server, a stand-in Chromecast, tool for controlling the box from the Mac, icon generator |
| `docs/` | [The box's command language](docs/protocol.md) |

## Building

Requirements: an Apple silicon Mac, Blood 0.0.28, Xcode and XcodeGen, Android SDK with NDK 28.2.13676358. The Mi Box app also needs `brew install wabt simde`.

The host files of the UI toolkit that Bullet IPTV did not change are not in the repository. `phone/run.sh build` copies them from Blood's package cache; run `tools/host.py` yourself after a fresh clone if you want to open the Xcode projects or check `phonedroid` before a first build.

The files below contain device and account information, so they are not committed to Git and are created by hand:

| File | Contents |
|---|---|
| `phone/devices.env` | `PHONE`, `TABLET`, `SIM`, `EMU`, `BOX`: device identifiers |
| `box/box.env` | `BOX`: the box's network address and port |
| `phone/store.env` | Keys for the stores; only for [releases](docs/releasing.md) |
| `phone/ios/local.xcconfig` | `DEVELOPMENT_TEAM`: Apple developer team |

```sh
phone/run.sh build ios      && phone/run.sh install ios
phone/run.sh build android  && phone/run.sh install android
box/run.sh build            && box/run.sh install
phone/run.sh build mac      && phone/run.sh install mac
```

For the simulator write `sim` instead of `ios`, and for the emulator write `emu` instead of `android`.

The Apple TV app has only been tried in the simulator: `appletv/run.sh build && SIM=<id> appletv/run.sh install`. `appletv/run.sh try "down,right,ok,3,pic film"` presses the remote's buttons and takes pictures.

## Releases

`./release.sh check` tests every app and builds every store package without sending anything. `./release.sh 1.2.3` makes a release for all stores and asks before anything goes to review. See [docs/releasing.md](docs/releasing.md).

## Languages

All texts are in `phone/words`, one file for each language. To add one, copy `en.json` to, say, `de.json`, translate the texts and set `"language"` to its own name; the next build puts it into every app and into the settings. An app begins in the language of its device, if there is a file for it, until another one is chosen. `{0}` stands for what is filled in. A text about a number may have two forms, `{"one": "...", "other": "..."}`. What a file lacks is shown in English, and the build stops when the code asks for a text that `en.json` does not have.

The permission texts of iOS and macOS are in `phone/ios/texts` and `phone/macos/texts`; `CFBundleLocalizations` in the three `project.yml` files names the languages.

## Tests

```sh
blood test phoneapp --all-reaching --timeout 5   # screens and behavior
blood test core --timeout 5       # list core
blood test tvlist                 # list core as the Mi Box uses it
core/native/test.sh               # storage and corrupt files
(cd box && ./utest.sh)            # Mi Box app
appletv/test.sh                   # rules of the Apple TV app
phone/native/test.sh              # the server that feeds a TV
python3 stores/release_test.py    # the release command, against made-up stores
```

## Privacy

M3U files, subscription addresses, device identifiers and signing information are not put in the repository. Stream addresses and movie names are not written to the app's logs.

## Licence

Copyright (C) 2026 Harun Sokullu. Bullet IPTV is free software under the [GNU General Public License, version 3](LICENSE), without any warranty. Code and fonts by others keep their own licences, listed in [THIRD-PARTY-NOTICES.md](THIRD-PARTY-NOTICES.md).
