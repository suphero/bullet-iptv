# Audit of 2026-12-29: what to do

Result of a read-only audit of the whole repository (branch `programme-guide`, commit `84db3b0`): bugs, missing features compared with other IPTV players, and unnecessary complexity. The texts below describe the state at that commit; what has been done since stands in the next section.

## State on 2026-12-30

Part 1 is done. Part 2 and Part 3 are done as far as the tables say. The Mi Box and an Android tablet were tried on 2026-12-30 (see "Tried on a device"); nothing is pushed.

### Part 1: bugs

| Item | State |
|---|---|
| B1, B6, B7, B14 | Fixed on the box. One ladder of tries (`Tries` in `play/Retry.kt`, `play/Patience.kt`), at most 10 in ten minutes, for films too |
| B2 | Fixed everywhere: the name at once, the stream 500 ms after the last press. The phones have a new order for the shells, `.Later` (20) |
| B3 | Fixed everywhere: a stopped download waits the usual hour, and none begins while a stream still closes |
| B4 | Fixed as far as can be known without asking the box: while the TV was playing when last heard, a scheduled download may be a day late |
| B5 | Fixed: one rule in `phone/native/source.c`; a refusal ends it at once; `cast.blood` waits a second before it opens anew |
| B8 | Checked on the one real list there is: its pictures come from other hosts than its streams. No change. With a provider that serves both from one host, scrolling is still a burst there |
| B9 | Fixed, also for a guide that was stopped before there was one |
| B10 | Fixed |
| B11, B12 | Fixed. A lost `closed` or `dropped` is given up after 15 s |
| B13 | Fixed, **to be tried on a locked iPhone** |
| B16 | Fixed: when the small guide is full, what is over goes first, then the texts, then hours (48, 24, 12, 6), for every channel the same |
| B17 | Fixed: the number comes from the second tag of the same season; what stands between the two stays the name |
| B18 to B22, B24, B25 | Fixed. In B22 the entry is dropped both ways |
| B23 | Fixed: a file of nothing but addresses is a list, in every app |
| B15 | From Android 10 on, `play` is refused before any connection while another app is in front, and the phone says what to do. The Mi Box is as before |
| `targetSdk` | Stays 34: that is what Google Play asks of TV apps (its help page, read on 2026-12-30), and from 35 on the playback service may not be started after boot. Read it again before a release |
| `Watching.swift:35` | Could not be made to happen in the simulator; no change |
| The rest of P3 | Fixed |

### Part 2: features

| Item | State |
|---|---|
| F1 | Sign in with a server, a user name and a password, in every app. It makes the addresses of `get.php` and `xmltv.php`: one request for the whole list, where the JSON interface needs one for every series. Panels without `get.php` are not covered; the subscription's expiry is not asked for |
| F2 | A guide by time for a group of channels in every app. On the phones the rows scroll and the hours are moved with buttons; on the TVs the arrows go from programme to programme. Only rows in sight ask the core |
| F3 | The sub-title and the description are kept in short (300 bytes) for programmes of the first 24 hours; they go before any hour does when the small guide is too large. `category`, `icon` and `episode-num` are not read |
| F4 | `core/catchup.blood`: `default`, `append`, `shift`, `flussonic`, `xc`, from `catchup*`, `tvg-rec` and `timeshift`. On the phones what is over plays from the day's page (`phone/app/past.blood`). On the Mi Box and the Apple TV it plays from the guide by time, left of now. A recording that the server sends without a length can be moved in on the phone's own player (it opens the stream again at that second); how the Mi Box and cast TVs take one was not tried. The phones' guide by time goes back up to a day too. **Never tried against a real server**: the list at hand has no such channel. `xc` and `{Y}`…`{S}` need the server's own time; the device's is taken for it. `catchup-correction` is not read |
| F6 | A PIN of four digits on every device by itself, for hidden groups. Known and left: a paired phone without a PIN can show a group again for the whole household; four digits can be tried out by whoever has the stored hash; a forgotten PIN needs the app's data to be cleared |
| F7 | Done on 2026-12-30: up to five lists in every app, one in use (`docs/protocol.md`, "Several lists"). Each keeps its address, last file, small guide and times, so changing to one that was there before asks no provider. Favourites, places, recent channels and hidden groups are common. Entered guide addresses are common too; the guide of an account belongs to its list. The Apple TV cannot name a list |
| F9 | Sleep timer: done on the phones; with the Mi Box only from Android, because an iPhone sleeps meanwhile (the box would have to count itself). The mark for watched episodes was there already. Done: the order of episodes and the end of the subscription in all five apps; a backup in a file on iPhone, Android and the Mac; a guide channel chosen by hand on iPhone, Android and the Mac, which the Mi Box uses too (the Apple TV cannot). Not begun: buffer and decoder settings, subtitle files, delay and look, picture in picture, "Play next" and Top Shelf |
| F5 | Done: `User-Agent`, `Referer`, `Origin`, `Cookie`, `Authorization` from `\|...`, `#EXTHTTP` and `#EXTVLCOPT` reach every player, a Chromecast and a DLNA TV. `#KODIPROP` is not read |
| F8 | Read from the list: `tvg-chno`, `tvg-shift`, `#EXTGRP`, `tvg-url`; a list may be packed with gzip. Search by number, digit keys on the box, and a setting on the phones that moves the guide's times by up to three hours. Groups like `A;B` stay one group |

### Part 3: complexity

| Item | State |
|---|---|
| C1 | Done: the household's rules are once, in `core/household.blood`. The rule for resuming is still one line each in `Positions.kt` and `House.swift` |
| C2 | Done for judging a list. The guide's file and the times of renewal are still kept by each TV app |
| C6 | Done: `phone/native/tries.c` for iPhone, Mac and Apple TV. A stream that never showed a picture gets no second call there; the box makes one |
| C8 | Looked at and left: what the two shells share is about 45 straight lines each. In C it would need JSON and calls back through JNI, and be longer |
| C9 | The unused text is gone. Used by nothing and still there: `stores/foreground-service.mp4` and the tools named below; some are run by hand |
| C3 | Done: only the changed host files are in the repository (about 6,000 lines); `tools/host.py` copies the other 41 from the packages that `package.lock` names by hash, before every build. `vulkan_android_test.c` is gone. With a new toolkit version, compare the changed files with the new originals by hand |
| C4 | Decided on 2026-12-30: casting to the Samsung TV and the slides on an idle Chromecast stay, the owner uses both. `repack.c` is not split |
| C5 | Decided on 2026-12-30: not frozen. There is still no device |
| C7 | After the trials on devices |

### Tried on a device

On 2026-12-30, on the Mi Box and an Android tablet, with a made-up list from a server on the Mac except where it says otherwise:

- An update keeps the present list (97,794 entries, ready in about 3 s, nothing fetched), also while there are two lists.
- The guide by time on the box, with the real list: 1 of 389 frames late, 99 % within 11 ms.
- Several lists: the tablet gave the box a second one with 100,400 entries. Six changes between the two took 2 to 3 s each; the box's app stayed between 174 and 186 MB. A change is refused while something plays, and the tablet says why. Removing the second list left favourites, places and recent channels as they were.
- Digit keys, also for a number that does not exist.
- Eight presses at once open one stream. The old connection is always closed first, about 0.6 s before the next one.
- A film played on without a stop while the server refused everything for 14 s; the tries came after 1, 2, 4 and 8 s.
- The PIN with the arrows alone, a wrong one, and removing it.
- The order of episodes, turned on the tablet and on the box: the other one follows at once, also on an open page; "Play episode" keeps the real order.
- A backup saved and restored with the tablet's own file picker, with the real data: there is no address and no PIN in it, a foreign file is refused, a new favourite was on the box at once. What the trials had changed was put back this way.
- A guide channel chosen by hand on the tablet, with the real guide: the box shows its programmes at once and after a start of both apps; the box's app stayed below 180 MB. "Find it by itself" takes it back on both.
- Signing in with a user name, and the end of the subscription: one request for each question, a second one within a minute is refused, and an account that the server refuses is called that on both.

A picture of the box's screen does not hold the video: the decoder draws it on a plane of its own. That it plays was read from the log and the server.

Found and fixed there: one touch on "Forget the address" deleted it for the tablet and the box, and a notice was cut off in the tablet's small bar. On the page of a series on the box, pressing "Newest first" or "Add to my list" moved the selection to "Play", so that a second press played. What was changed on the box's own pages about the order of episodes or the row of what was begun reached a phone only when the TV began or stopped playing.

### Still to be tried on a device

The lock screen of an iPhone; losing the network in mid-film on an iPhone; STOP and a new fetch on Android; whether a cast channel ends too early when the provider answers 403 for a moment after a cut; signing in with a real account; the end of a real subscription; the backup and the guide channel on an iPhone and a Mac; headers with a provider that wants them; a programme that is over, against a real server; the Android vault with an address of a list.

This file is written for whoever does the work next, person or model. Each item says where, what is wrong, how it shows, and what a fix could look like. Line numbers are those of commit `84db3b0`; find the code by the function name if they have moved.

## Before you start

Rules of the product that decide what counts as a bug:

- **One connection.** The provider's subscription allows one connection at a time. A stream must be closed before another one opens anywhere, and a list or guide download counts as a connection too.
- **No bursts, no quick reconnects.** The provider blocks clients that ask often. Every retry needs a wait and an end.
- **Performance first, user experience second.**
- **Nothing private in logs.** Stream addresses and titles are never logged.
- **The Mi Box** is 32-bit, has little memory, runs Android 9, and must be usable with its own remote alone. Never put it to sleep, shut it down or reboot it: it cannot be woken remotely.
- **Do not open real streams** and make no requests to the provider while testing. Use the tools in `tools/` (`server.py`, `fakebox.py`, `fakecast.py`) and local clips.
- **The Samsung TV** (UE40H5500) crashed once during trials: ask the owner before trying anything on it.
- **All repository documents are in English.**
- **No release** without a new yes from the owner.

How sure each item is:

- **Reproduced**: a test or a sanitizer run showed it. See the last section.
- **Read**: the code path was read end to end and is unambiguous, but nothing was run.
- **Likely**: the code reads that way, but it depends on something not checked (a device, a provider's behaviour, a library's internals).
- **Unsure**: worth a look before spending time on it.

Tests to run after a change:

```sh
blood test phoneapp --all-reaching --timeout 5   # screens and behaviour
blood test liste                  # list core
blood test tvlist                 # list core as the Mi Box uses it
core/native/test.sh               # storage and corrupt files
(cd box && ./utest.sh)            # Mi Box app
appletv/test.sh                   # rules of the Apple TV app
phone/native/test.sh              # the server that feeds a TV
```

Write a failing test first for every bug below; most of them have none.

---

## Part 1: Bugs

Ordered by priority. P1 can get the subscription blocked or crash the app; P2 is something a person sees go wrong; P3 is small.

### P1: one connection, and load on the provider

#### B1. The Mi Box reconnects by itself without waiting — Read
- **Where:** `box/app/src/main/java/ev/iptv/box/play/Player.kt:71-74` (`patience`), used at `:84`.
- **What:** `patience` makes only an HTTP error code before the first picture final. Every other load error (socket reset, read timeout, connect error) falls through to Media3's `DefaultLoadErrorHandlingPolicy`. According to the audit's reading of Media3 1.11.2 that policy waits `min((errorCount-1)*1000, 5000)` ms, so the first retry is immediate, with 3 retries (6 for progressive live), and the count starts again whenever a load made progress.
- **Shows as:** a stream that delivers a little and drops is reconnected at 0 ms without limit. The app's own ladder in `Retry.kt` (1, 2, 4, 8, 15 s) is never reached.
- **Fix:** return `C.TIME_UNSET` for every load error so that all retries go through `broke()` and `Retry.next()`. Check that a film still goes on from its buffer while the app waits: the comment at `:70` says that was the reason for leaving Media3's retry on. Verify the Media3 numbers before relying on them.

#### B2. Changing the channel opens a connection on every press — Read (box), Likely (others)
- **Where:** `box/.../Keys.kt:50-51`, `box/.../Remote.kt:182-190`, `box/.../play/Player.kt:119-131`; `appletv/core/Watch.swift:39,126-127`; on the phone `phone/app/own.blood` (next and previous).
- **What:** each UP/DOWN press, each `next`/`prev` from a phone and each swipe on the Apple TV opens a stream at once and cuts the one before. Seeking is debounced by 600 ms for this very reason; changing the channel is not.
- **Shows as:** five quick presses are five connections within about a second.
- **Fix:** show the new channel's name at once, open only after the presses have stopped for about 500 ms. Put the rule in one place (see C1) so that box, Apple TV and phone share it.

#### B3. The phone starts a list download while its stream is still closing — Reproduced
- **Where:** `phone/app/renew.blood:111-141` (`renew_list`), `:222` (`list_done`).
- **What:** `renew_list` decides from `s.link.state.phase` only. `own_stop` (`phone/app/own.blood:124`) resets that state at once, while `s.own.stage` is still `.Closing`. Also, a fetch that was stopped for a stream sets `wanted = true`, which skips the hourly `tried` guard, so the fetch is ordered again within about a second of the stream going idle, after every stream, until one download completes.
- **Shows as:** nothing on the screen; the provider sees two connections overlap and a request after each stream.
- **Fix:** treat `s.own.stage != .Shut` as moving in `renew_list`. For the stopped fetch do what the guide already does (`phone/app/guide.blood:190`, `halted`): try again after the usual hour, not after every stream.
- **Test:** `audit_list_fetch_again_after_every_stream` in `docs/audit/repro/phone_audit_tests.blood.txt`.

#### B4. A phone that left the box fetches its list or guide while the TV may be streaming — Likely
- **Where:** `phone/app/renew.blood:130-131`, `phone/app/guide.blood:117-128`.
- **What:** when `!on_box()` only the phone's own player is checked, never what the TV plays.
- **Fix:** if a box is paired and reachable, ask it (or use the last known `tv_on`) before a scheduled fetch; if it cannot be reached, decide with the owner whether to fetch or to wait.

#### B5. Retries pile up in three layers when a film goes to a Chromecast — Likely
- **Where:** `phone/native/repack.c:508-522`, `phone/native/serve.c:218-219`, `phone/app/cast.blood:15` (`CAST_AGAIN_MS`, first value 0).
- **What:** for a film any failure, also HTTP 403/404 on the re-dial, is retried at 0.5, 1, 1.5, 2, 2.5, 2.5 … s for 40 s: about 18 requests. `serve_whole` has its own loop above it, and `cast.blood` retries six more times, the first at once. For a channel, `breaks` starts again after 20 s of a steady line (`repack.c:515`), so a line cut every 20+ s is dialled again after 0.5 s for ever.
- **Fix:** one owner of the retry rule. Tell a refusal (403, 404) from a dropped line and stop at once on a refusal. Give channels a budget over a longer time, not only a count that resets.

#### B6. A live stream on the box is retried for ever — Likely
- **Where:** `box/.../play/Player.kt:217-222`, `box/.../play/Retry.kt:16`.
- **What:** a clean end of a live stream counts as a break and is retried after 1 s; `attempt` goes back to 0 after 10 s of steady play. A provider that closes the stream every 10+ s (for example because a phone took the one connection) makes the box reconnect without end and never reach FAILED.
- **Fix:** a budget over time, such as at most N reopenings in ten minutes, then FAILED with the "in use on another device" text.

#### B7. `OneConnection` cuts HLS's own requests — Likely, only if the provider serves `.m3u8`
- **Where:** `box/.../play/OneConnection.kt:15`, `box/app/build.gradle.kts:40` (HLS is bundled).
- **What:** every `newCall` cancels the call before it, answered or not. HLS loads playlists and segments on separate loaders and separate sound and picture in parallel, so they cancel one another; with B1 that makes a stream of retries.
- **Also:** `Player.kt:189` starts live at position 0, which for HLS is the oldest segment of the window and not the live edge.
- **Fix:** find out first whether any list in use has `.m3u8` addresses. If so, cut only on a new item (`cut()` is already called from `Player.cut()`), not on every request, and start live at the default position.

#### B8. Pictures are loaded in parallel, outside the one-connection rule — Unsure
- **Where:** `box/.../ui/Pictures.kt:28,67-73` (four threads), `appletv/app/Pictures.swift:8` (six per host), six in parallel on both phones.
- **What:** harmless if posters and logos are on another host. If they are on the provider's own host, scrolling a grid is a burst there.
- **Fix:** check, on local data only, which hosts the pictures of a real list come from. If it is the provider's host, limit to one at a time for that host.

#### B9. The Apple TV asks again every five minutes when it has no list — Read
- **Where:** `appletv/core/Renewal.swift:56`.
- **What:** with no list on disk and a failing fetch the floor is 60 s, so the 300 s beat fetches every 5 minutes for as long as the provider says 403 or 429. The box waits an hour.
- **Fix:** the same hour as the box. See C2: the rule should exist once.

#### B10. Small ones about connections
- **A live stream paused by the system keeps its connection for three minutes** — Read. Only `pause()` parks it; audio focus loss and HDMI "becoming noisy" do not. `box/.../play/Player.kt:104,137`.
- **A due list download starts in each 10 s gap before the next episode and is aborted** — Read. `box/.../data/Renewal.kt:67`, `box/.../BoxService.kt:77`.
- **Android phone: STOP and then a new fetch does not stop the first download** — Likely. FETCH sets `stopped = false` at once, so a job between redirects runs to its end and the new one downloads again. `phone/android/app/src/main/java/ev/iptv/app/Lists.kt:48-54`.
- **`Own.m:504` retries a 401/403 twice, at 1 s and 2 s** — by design; decide whether a refusal should be retried at all.
- **A stream can open after the app went to the background** — Unsure. `own_sleep` returns when the stage is `Closing`; a channel tapped just before still has `own.then` and opens when `closed` arrives. `phone/app/own.blood:292-293`.

### P1: crashes and states with no way out

#### B11. Use after free in the phone's server for the TV — Reproduced (AddressSanitizer)
- **Where:** `phone/native/serve.c:245` (`serve_film`) → `serve_flow` `:155-157` → `repack_start` `phone/native/repack.c:644`, `repack_turn`.
- **What:** `serve_film` gives the lock up several times (`:229-242`, one of them a wait of a second at `:241`) and then calls `serve_flow` without looking at `stop` or `state` again. Meanwhile the worker may have run `repack_close(r)` (`:74`), and `s->r` points at freed memory. The worker waits only for `s->raws` (readers of `serve_whole`) before it closes; readers in `serve_flow` are not counted.
- **Shows as:** a crash or a corrupted heap. Trigger: a Samsung TV plays a film through `film.ts` and makes its range request at 90 % (it does this when seeking), and the person stops or switches within that second.
- **Same flaw, narrower:** `:155-157`, a request for a stream without a table waits in `pthread_cond_wait` and then calls `repack_turn(s->r)` after a stop.
- **Fix:** count every reader that uses `s->r` (make `raws` a count of all readers, or add one) so that the worker waits for them, and check `s->state == SERVE_READY && !stop` each time the lock is taken again before touching `s->r`.
- **Test:** `docs/audit/repro/serve_uaf.c`, built with `-fsanitize=address` against the unchanged sources; add it to `phone/native/test.sh`.

#### B12. The player stays in "Opening" for ever after choosing another TV — Reproduced
- **Where:** `phone/app/casting.blood:49-64` (`use_cast`), `:122-130` (`cast_fresh`), `phone/app/cast.blood:420`, `phone/app/own.blood:203-206`.
- **What:** `own_on(None)` → `own_stop()` sets `own.stage = .Closing` and sends close to the old TV. Then `cast_warm()` → `cast_fresh()` puts a new `Cast` in `s.cast`, whose `turn` is 0. The shell's `dropped` for the old turn fails `turn == c.turn`, so `own_told(None)` never runs, and that is the only place that sets `.Shut`. Nothing times `Closing` out.
- **Shows as:** a film on Chromecast A ends or fails, the person picks Chromecast or Samsung B, and every Play after that shows "Opening" for ever: on B, on the phone itself and through the box. Only restarting the app helps.
- **Fix:** let the old cast finish closing before it is replaced (keep its turn, or set `.Shut` when the cast it was waiting for is thrown away), and add a timeout to `Closing` so that a lost `closed` or `dropped` can never lock the player.
- **Test:** `audit_switching_tv_after_the_film_ended`.

#### B13. The lock screen buttons do nothing while the iPhone is locked — Likely, not tried on a device
- **Where:** `phone/ios/Lock.m:81-83` reads with `vault_get`; the item is stored with `kSecAttrAccessibleWhenUnlockedThisDeviceOnly` (`phone/ios/BoxLink.m:48`).
- **What:** with a passcode the read fails soon after locking, so `lock_press` answers `done(nil)`.
- **Fix:** store the pairing with `kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly`, and move items already stored. Try it on a locked phone.

#### B14. A film that is shorter than its file says fails instead of ending — Likely
- **Where:** `box/.../play/Retry.kt:16` (`cutShort`), `box/.../play/Player.kt:218`.
- **What:** an end more than 15 s before the stated length counts as cut short: up to five full reopenings, each fetching the index again, then FAILED.
- **Shows as:** no countdown to the next episode (`box/.../Remote.kt:140`), and the film is never marked as watched.
- **Fix:** after a reopening that ends at the same place again, take it as the end.

#### B15. Android TVs newer than Android 9: a phone's "play" cannot bring the app to the front — Likely, store build only
- **Where:** `box/.../Awake.kt:13`, used at `box/.../BoxService.kt:145`.
- **What:** starting an activity from a service is blocked from Android 10 on. Sound plays over the other app for 15 to 45 s, then FAILED. The Mi Box itself (Android 9) is fine.
- **Fix:** needed before the app goes to a store: a full-screen intent notification, or refuse `play` with a clear text while the app is not in front.

### P2: the list and the guide

#### B16. A large guide gives no guide at all — Reproduced
- **Where:** `core/guide.blood:161-165` (`GUIDE_ROOF` = 8 MB, `:10`), `:535`; `core/native/guide_store.c:124`.
- **What:** once the 48 hours that are kept weigh more than 8 MB, `full` is set and `take` answers `GUIDE_TOO_BIG`: everything is thrown away. The weight counts every channel of the guide, not only those in the list, and one oversized later source also throws the earlier good one away.
- **Shows as:** no "now and next" anywhere. Reproduced with 3,000 channels of 48 programmes each (18 MB of XML).
- **Fix:** keep only channels that the list has (match while reading), and when the roof is reached keep what is there and stop, instead of discarding it.

#### B17. The episode number is lost for the commonest name shape — Reproduced, but a test expects today's behaviour
- **Where:** `core/title.blood:90-104` (`cut`), effect in `core/shows.blood:78-96`; `core/title_tests.blood:19` fixes the present result.
- **What:** `Dizi (2020) TR S01 Dizi S01E05` stops at the first `S01`: season 1, no number, rest `Dizi S01E05`.
- **Shows as:** on the local sample list 39,035 of 71,683 episodes are of this shape; they have no episode number, show the repeated tag as their name, and are in the provider's order.
- **Fix:** when a second tag with the same season follows, take the number from it. **Ask the owner first**, since the test says the present result was wanted.

#### B18. Shapes of series names that are not recognised — Reproduced
- **Where:** `core/title.blood:90-104`; consequence in `core/shows.blood:34-47` and `core/parse.blood:217`.
- **Not found at all:** `Show 1x02`, `Show 1. Sezon 2. Bölüm`, `Show Sezon 1 Bölüm 2`, `Show - 5. Bölüm`, `Show Season 1 Episode 2`, `Show S01E02E03`.
- **Season but no number:** `Show S01.E02`, `Show S1 Ep2`.
- **Wrong hit:** `Ocean's11` is read as season 11.
- **Shows as:** with `/series/` addresses each such episode becomes a show of its own; with file addresses it becomes a film.

#### B19. What follows the address breaks its kind — Reproduced
- **Where:** `core/parse.blood:192-207` (`is_file`), `:135-147` (`number_id`).
- **What:** `http://h/films/a.mp4|User-Agent=Mozilla/5.0` is taken for a live channel with id 5 (from `/5.0`); `c.mkv#t=1` is live as well. The suffix stays in the stored address.
- **Fix:** cut the address at the first `|` and at `#` before judging it, and keep what follows `|` as headers for the player (see F5).

#### B20. `#EXTINF` attributes that lose the group or the name — Reproduced
- **Where:** `core/parse.blood:83-99`, `:104-126`.
- A tab between attributes, or values in single quotes: the group becomes "Diğer".
- `group-title="A"tvg-name="x"` without a space: the group becomes `A"tvg-name="x`.
- `tvg-name="Hello "World", again" group-title="X",Hello`: the name becomes `again" group-title="X",Hello`.

#### B21. Search does not fold case outside ASCII, Latin-1 and Turkish — Reproduced
- **Where:** `core/fold.blood:36-62`.
- **What:** `нтв` does not find `НТВ Россия`; Greek and `æ`/`Æ` fail the same way.
- **Fix:** fold Cyrillic and Greek as well; mind the speed, which is the point of this search.

#### B22. The result depends on how a long line falls into the buffer — Reproduced
- **Where:** `core/parse.blood:273-291`.
- **What:** `#EXTINF`, then a line of 70 KB, then an address: fed whole the entry is kept, fed with a 70,000-byte buffer it is dropped. So the TV's piece-by-piece path and the C store's whole-file index can disagree on record numbers. Any `#EXTINF` over 64 KB (for example with a `data:` logo) is dropped together with its address.

#### B23. Lists that are refused outright — Reproduced
- **Where:** `core/parse.blood:303`.
- Entries whose address has no `://` (relative paths) are skipped.
- A plain list of addresses without `#EXTINF` gives no entries, so "not a list".

#### B24. The day page of the guide shows another channel after the list was renewed — Reproduced
- **Where:** `phone/app/browse.blood:117-123` (`remember` keeps `.Day { rec }` as `.Other`); `own.day` (`phone/app/own.blood:49`) is not mapped again in `attach`.
- **Shows as:** the "rest of the day" page or the player's panel is open while a renewed list with shifted numbers arrives: it shows the day of another channel.
- **Fix:** map it by key like everything else in `attach`, or close the page.
- **Test:** `audit_day_page_after_a_new_list`.

#### B25. Small ones in the guide — Reproduced
- **Where:** `core/guide.blood:187-190`, `:209-230`.
- A programme whose first `<title>` is empty is dropped even when a second one has text.
- Named time zones (`EET`) are read as UTC.
- 30 February is accepted.

### P3: small

- **Changing the channel past the first or the last one says "There are no more episodes"** — Read. `phone/app/own.blood:191`.
- **The subtitle size in Settings and on the tracks page can disagree while on the box**: one reads `house.size`, the other `link.state.size` — Read. `phone/app/settings.blood:22`.
- **A finished film of unknown length is saved at its end**, so the next play resumes at the end — Likely. `box/.../Remote.kt:212`, `box/.../play/Positions.kt:34`.
- **Android phone: timers pile up**, every `onCreate` starts another endless `minute()` chain — Read. `phone/android/app/src/main/java/ev/iptv/app/BoxLink.kt:106,163`.
- **A range in the last 500 KB with an explicit end gets headers and no body**, and `bytes=-N` gets 416 — Unsure; harmless if the Samsung never sends them. `phone/native/serve.c:233-236`, `:195`.
- **Apple TV: `ListFile` is changed off the main thread** while the main thread reads it, without a lock — Likely, rare. `appletv/app/Fetch.swift:22-31,41-44`.
- **Apple TV: starting playback while the `Watching` screen is still closing** may leave a stream without a player screen — Unsure. `appletv/app/Watching.swift:35`.
- **`targetSdk = 34`** may be below what Google Play asks of TV apps; 35 would forbid starting the playback service from `BOOT_COMPLETED` (`box/.../BootReceiver.kt:13`) — Unsure, check before a release. `box/app/build.gradle.kts:18`.
- **Favourites: at most 2000 on phone and box, 500 on the Apple TV** — reported by the audit, the Apple TV number was not confirmed. `phone/app/shared.blood:55,77`, `box/.../data/Shared.kt:62`, `appletv/core/House.swift`.
- **`Tv.text(KEPT_KEYS)` scans the whole list once for each favourite** — not measured. `tv/lib.blood:430-438`.

### Found correct, no work needed

So that nobody audits these again: the LAN server of the box (TLS with the certificate's fingerprint in the QR code, one-time pairing key, hashed tokens, limits on frames and on strangers); list downloads on every platform (a non-200 answer, a cut body or a much shorter list never replaces a good list; temp file, then swap); the stores in C (bounds, checksums, atomic writes; sanitizer and kill tests pass); resume rules (under 60 s, from 95 %, live); remapping of favourites, recents, places and pages by key after a new list; guide now/next at its boundaries; Turkish İ/I/ı/i in search; BOM, CRLF and lines between `#EXTINF` and the address; one stream at a time on next/previous, next episode, cast to phone, phone to cast and phone to box; no address or title in any log; all 404 text keys present in `en.json` and `tr.json`.

---

## Part 2: Missing features

Compared with TiviMate, Sparkle TV, UHF, iPlayTV, IPTVX, Televizo, iMPlayer, OTT Navigator and Kodi's IPTV Simple. The comparison rests on store pages and documentation; Reddit could not be read, so what users complain about comes from store reviews. Order: what most players have and people miss first.

### F1. Xtream Codes login — the largest gap
Host, user name and password instead of an M3U address. Most of the players looked at have it.
- Entry: `GET /player_api.php?username=&password=` gives `user_info` (expiry, connections allowed) and `server_info` (time zone).
- Lists: `&action=get_live_categories | get_vod_categories | get_series_categories | get_live_streams | get_vod_streams | get_series`.
- Detail, only when a title is opened: `get_vod_info&vod_id=`, `get_series_info&series_id=` (seasons, episodes, plot, cast, poster).
- Guide: `get_short_epg&stream_id=` (title and description are base64), or `/xmltv.php?...` for the whole.
- Addresses: `/live/U/P/<id>.ts`, `/movie/U/P/<id>.<ext>`, `/series/U/P/<episode>.<ext>`.
- Panels answer loosely: numbers as strings, booleans as `"0"`/`1`, a field as a string or an array. Read leniently.
- The API has no official documentation. Mind the request rule: one call per section, and detail only on demand.

### F2. A full programme guide
Today only now and next. Every player compared has a grid of channels by time. Needs F3's fields to be worth it. The 8 MB roof (B16) has to be solved first.

### F3. More of the guide's data
`desc`, `sub-title`, `category`, `icon`, `episode-num` are thrown away (`core/guide.blood`). Also not read: the title's language, encodings other than UTF-8.

### F4. Catch-up
Watching what was on earlier, from the guide. Not read from the list today: `catchup`, `catchup-source`, `catchup-days`, `catchup-correction`, `timeshift`, `tvg-rec`. Kinds: `default`, `append`, `shift`, `flussonic`, `xc`. With Xtream: `tv_archive` and `tv_archive_duration`, address `/timeshift/U/P/<minutes>/<YYYY-MM-DD:HH-MM>/<id>.ts`, where the start is in the server's own time.

### F5. Headers for a stream
`#EXTVLCOPT:http-user-agent=`, `#EXTVLCOPT:http-referrer=`, `#EXTHTTP:{json}`, and `address|User-Agent=x&Referer=y` are ignored. This is the usual cause of "it plays in another app but not here". Goes together with B19. The headers must reach all four players: Media3 on the box and the Android phone, mpv on iOS, Mac and Apple TV, FFmpeg in `phone/native/source.c`.

### F6. A lock for groups — parental PIN
A PIN on chosen groups and on Settings. Six of the players compared have it. Hidden groups exist already; this is a lock on showing them again.

### F7. More than one list
Several lists, one at a time or merged. Not looked at in depth: a keyword search found no sign of it.

### F8. Attributes of the list that are not read
- `tvg-chno` (channel numbers, and choosing a channel by number on the remote).
- `tvg-shift` (the guide's time for one channel), and a shift for the whole guide in Settings.
- `#EXTGRP`, several groups as `A;B`, `radio`, `tvg-country`, `tvg-language`.
- `tvg-url=` on `#EXTM3U` (only `url-tvg` and `x-tvg-url` are read).
- A gzip'd M3U.
- `#KODIPROP` (DRM): leave it out unless asked for.

### F9. Smaller things many players have
Not looked at one by one in the code; check before building.
- Backup and restore of settings and favourites.
- Sleep timer.
- Choosing the guide's channel by hand when the match is wrong.
- Showing the subscription's expiry (`user_info`, or `billed-till` in the list's header).
- Order of episodes (newest first), a mark for watched episodes.
- Buffer size and decoder as settings; a page with the stream's numbers.
- Subtitles from a file, their delay and look.
- Picture in picture; Android TV "Play next" row; Apple TV Top Shelf with content.
- More languages than English and Turkish (one file each in `phone/words/`).

### Strong points, to keep
Casting to a Chromecast and a DLNA TV together with the phone as the remote: few of the players compared do both. Speed with large lists. Collecting no data.

---

## Part 3: Unnecessary complexity

Ordered by what it costs today. Sizes are lines of code as counted by the audit.

### C1. The household rules are copied, also within Blood
- **Where:** `tv/lib.blood` (564) repeats `going_on`, `next_up`, `resolve`, `show_key`, `GLANCE_MS`, `OFF` from `phone/app/house.blood` (425), `detail.blood` and `remote.blood`. The resume rule (60 s, 95 %) is there a third and fourth time in `box/.../play/Positions.kt` and `appletv/core/House.swift`.
- **Do:** move these functions into `core/`, which both packages already depend on. The debounce for channels (B2) and the retry rule (C6) belong there too. Risk: low, both sides have tests.

### C2. "Is this list whole?", the guide file and the renewal timing exist three times
- **Where:** list: `core/native/list_store.c` (349) with `judge` in `core/renew.blood`; `box/.../data/ListFile.kt` (125); `appletv/core/ListFile.swift` (76). Guide: `guide_store.c` (147), `GuideFile.kt` (114), `GuideFile.swift` (59). Timing: `phone/app/renew.blood` (394), `Renewal.kt` (94), `Renewal.swift` (75).
- **Already apart:** the core asks on `odd_end`, the Swift copy does not; B9 is the timing copies drifting.
- **Do:** export `judge` and the count from `tv/lib.blood`, which box and Apple TV already link. Risk: medium; the 32-bit box must keep streaming the list, not load it whole.

### C3. The UI toolkit's host is tracked whole: about 28,700 lines for about 560 lines of local changes
- **Where:** `phone/ios/host/`, `phone/droid/`, `phone/android/.../org/bloodlang/ui`. Compared with toolkit 0.0.23 everything is identical except eight files: `BloodViewController.m/.h`, `vulkan_android.c`, `quad.frag`, `quad.vert`, `shaders_spv.h`, `image_store.h`, `BloodView.java`, `BloodAccessibility.java`.
- **Twice in the tree:** `ui_clips.h`, `ui_icons.h`, `ui_host_abi.h`, `ui_host_abi_gen.h`, `mac/ui_types.h`.
- **Built by nothing:** `vulkan_android_test.c` (3,133).
- **Do:** track only the changed files and copy the rest from the package cache when building, as `phone/run.sh` already does for `list_store.c`; or send the changes upstream. Risk: medium, the build then depends on the cache's layout. `metal_mac.m` (7,098) and `native_activity.c` (2,446) are upstream code: do not split them.

### C4. Casting is about 17 % of the project's own code
About 4,000 lines of code and 2,600 of tests and tools. **Each of these is the owner's decision; ask before removing anything.**
- **Samsung DLNA** — candidate to remove. 546 lines and 334 of tests, about 40 branches in `cast.blood`, `Cast.m`, `Cast.kt`, `serve.c`, and the Matroska byte patching in `repack.c` (`only_chosen`, `as_it_is`), for one TV of 2014. B11 lives in this path.
- **Slides on an idle Chromecast** — candidate to remove. 414 lines and 289 of tests in three languages, and the app has to be open.
- **Several phones on one TV** — simplify. 211 lines against 458 of tests means many edge cases; "show it and ask before replacing" is enough.
- **`repack.c`** — split. In 687 dense lines: remux, sound transcoding, picture re-encoding with deinterlacing, cp1254/ASS to WebVTT, EBML patching.

### C5. The Apple TV app has only run in the simulator
`appletv/` is 1,851 lines of Swift and ObjC and holds the Swift copies of C1 and C2. Every change of a rule or of the protocol pays for it. Freeze it or move it to a branch until there is a device; or do C1 and C2 first, which makes it cheap to keep.

### C6. The retry rule is written twice, and the phone's copy has no test
`box/.../play/Retry.kt` is tested. The same waits and "refused: two tries" are typed again in `phone/ios/Own.m:9,504`, a file of 606 lines without tests that the Mac and the Apple TV use too. Put the rule in Blood (`own.blood` or `core/`), and let the shells only carry it out. B1, B5 and B6 are then fixed in one place.

### C7. `State` holds everything
`phone/app/app.blood`: one struct with about 89 fields, a `Msg` enum with about 79 variants, 264 `fn State.*` methods in 25 files, so a file is not a module. Give `cast`, `guide`, `renew` and `own` structs of their own with narrow entries. B3 and B12 are both of the kind this causes: one part reading another part's state at the wrong moment. Risk: medium; 462 tests help.

### C8. The phone shells have the same network code in ObjC and in Kotlin, untested
`Lists.m` (313) and `Lists.kt` (226): list and guide transfer in pieces, SHA check. `BoxLink.m` (249) and `BoxLink.kt` (195). Move the transfer's state machine to C in `phone/native/`, where `serve.c` already is; leave TLS in the shells.

### C9. Dead or odd
- **Referenced nowhere:** `stores/foreground-service.mp4` (414 KB), `tools/shade.py`, `tools/castctl.py`, `tools/fakecast.py`, `tools/fakelist.py`, `tools/feature.py`, `tools/readqr.swift`, `tools/real.py`, `tools/test_link.py`, `tools/test_play.py`, `tools/listmeasure/`. Check with the owner: some are run by hand.
- **`tools/check_core.py`** has the core's rules once more, in Python.
- **`phone/app/words.blood`** is generated and yet tracked; 16 of 66 commits touch it.
- **Protocol commands `phones` and `numbers`** are used by tools only.
- **One text key is unused:** `choose_the_m3u_file_from_your_provider`.
- **Names that mean different things:** `Tongue` is the app's language on the phone and the choice of track on the box; `desk` is the address finder in `phone/native/desk.c` and the command handlers `ListDesk`/`GuideDesk` on the box; `House` is three different types.
- **Tests named by when a bug was found** (`review_tests`, `review6_tests`, `late_tests`, `ends_tests`) and not by what they cover.

### C10. Release automation for apps that are in no store
`stores/*.py`, `release.sh`, `docs/releasing.md`: 720 lines; the document says "Not tried yet". Small and on hold: keep it, add nothing until the first real release.

### Leave alone
They look complex and are worth it: the WebAssembly-to-C route for the 32-bit box (174 lines); the box's own LAN protocol (718 lines; pinned TLS and JSON frames are simpler here than a standard); the stores in C; the texts pipeline (`en.json` is the one source, checked when building); `tools/macplatform.py`; FFmpeg remux and sound transcoding (a Chromecast plays nothing without them); the two Gradle wrappers.

---

## Suggested order

1. **B11, B12** — a crash and a locked player; both small and reproduced.
2. **B1, B2, B3** — the provider rule; do C6 with B1 so the retry rule exists once.
3. **B5, B6, B4, B9, B13, B14.**
4. **B16, B17 (ask first), B19 with F5, B18, B20, B24.**
5. **C1, C2** — before any new feature that adds a rule, or it will be written three times again.
6. **F1 (Xtream), then F3 and F2 (guide), F6, F8.**
7. **C3, C4, C5, C7** as decisions with the owner.

## What was not looked at

- `phone/app`: `keys`, `lock`, `screen`, `scroll`, `posters`, `language`, `groups`, most of `watch_view`, the Samsung seek state machine in depth, races between two phones on one Chromecast.
- `box`: `ui/Stage.kt` from line 250, `IdleView`, `InfoBar`, `AviMp2`, `Said`.
- `appletv`: `Shelves`, `Groups`, `Detail`, `Settings`, `Cell`, `Stage.m`, `core/Core.swift`.
- `core`: `billing.blood`, the channel matching of the guide (`plain_name`, `land_*`) for wrong matches, whether the shells reuse a `Tv` handle after an interrupted `feed`.
- Native: how Blood builds SOAP/DIDL and Cast JSON (escaping of titles and addresses), `Bars.m`, `Words.m`, `phone/macos/*`, thread sanitizer runs.
- Nothing was run on a device, and no behaviour was checked on a real TV or against a real provider.
- By design but worth knowing: stream fetches do not verify TLS (`phone/native/source.c:51`, `repack.c:77`).

## Reproductions

They have become tests: B11 `a_tv_that_looks_ahead_is_let_go` in `phone/native/serve_test.c`, the phone's in `casting_tests`, `renew_tests` and `guide_tests`, the core's in `title_tests`, `parse_tests`, `guide_tests` and `search_tests`. The files themselves are in the commit that added this document.
