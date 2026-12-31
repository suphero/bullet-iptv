# The language between the phone and the box

This document describes what the box (`box/`) does today. The phone side is written from it. Sample client on the Mac: `tools/boxctl.py`.

## Connection

- TCP, port 27800, with TLS 1.2 on top. The box's certificate is self-signed. The client recognises the certificate **only** by its SHA-256 digest (DER, base64url, unpadded); date and name are not checked, because the box's clock may be wrong after a power cut.
- Each message: a 4-byte length (big-endian), then that many bytes of a UTF-8 JSON object. The `t` field gives the type.
- The box appears on the network as `_iptvbox._tcp`; the `i` in the TXT field is the box's identity. If the address changes, the phone finds the box by it.
- The phone sends `{"t":"ping"}` every 20 seconds and the box answers `{"t":"pong"}`. If nothing is heard for 60 seconds, the box closes the connection.
- One phone can have at most 2 connections, and all phones together 8; beyond that the oldest one is closed.
- The connection of a phone that stops reading is closed; when it reconnects it gets the current state.

## First message

A connection identifies itself within 10 seconds with a single message of at most 1 KB.

| Phone | Box |
|---|---|
| `{"t":"pair","k":"<key from the QR>","name":"iPhone"}` | `{"t":"paired","id":"…","token":"…"}` |
| `{"t":"hello","token":"…"}` | `{"t":"welcome"}` |
| anything else | `{"t":"no"}` after 1 second, then close |

QR text: `iptvbox://pair?h=<address>&p=<port>&f=<certificate digest>&k=<key>&i=<box identity>`. The key is valid for 5 minutes and single-use; the TV shows a new one in the last half minute, and the old one stays valid until it expires. `token` is secret and is kept in the phone's secure storage; the box stores only its digest. If the reply to `hello` is `no`, the pairing has been removed and you need to pair again.

## Commands

Every command has an `n` (integer) supplied by the client; the reply comes with the same `n`: `{"t":"ok","n":3}` or `{"t":"error","n":3,"why":"…"}`. On a paired connection the message limit is 1 MB. Times are in milliseconds.

| Command | Fields | Note |
|---|---|---|
| `play` | `items`, `index`, `from` | `items`: array of `{key, title, sub, url, live}` (for a series, the episodes to be watched). Without `from` it starts where it left off; with 0 it starts from the beginning. Comes to the front on the TV |
| `pause`, `resume` | | `resume` retries after an error, and at the end of a movie starts it from the beginning |
| `stop` | | The reply comes after the stream's connection has closed; only then does the phone open its own stream |
| `seek`, `skip` | `pos`, `delta` | `live` error on live |
| `next`, `prev`, `cancel_next` | | `end` error if the list is finished. `cancel_next` stops the countdown |
| `audio`, `subtitle` | `id` | For `subtitle`, -1 turns it off. The chosen languages are tried on later movies too |
| `speak` | `lang`, like `tr` | The language of the texts on the TV. The box keeps it, and tells it as `lang` in `state`; one that does not is older and does not know the command |
| `subsize`, `volume` | `size` 0-2, `level` 0-100 | |
| `positions` | `since` | `{"t":"positions","all":[{key,pos,dur,at,rev,watched}]}`. `at` is the time of day (ms). `rev` is the order of changes; the phone passes the largest `rev` it has seen as `since` in its next query. One reply holds at most 1,000 entries; if there are more, `"more":true` comes and the phone asks again with the new `since` |
| `place` | `key`, `pos`, `dur`, `at` | The position watched on the phone. If the `at` on the box is newer, nothing changes; the reply is `ok` in both cases. A `key` that starts with `-` is not something watched: `-KEY` says until when (`at`) that entry is off the "Devam et" row, `-` alone says it for the whole row; `-order` says how the household wants the episodes of a series shown, `pos` 1 for the newest first and 0 for the oldest. The box only keeps and passes them on, and goes by them on its own pages |
| `shared` | | `{"t":"shared","rev":n,"fav":[…],"recent":[…],"hidden":[{kind,name,on}],"picks":[{key,id}]}`. `picks` are the guide's channels chosen by hand; a box whose reply has no `picks` does not know of them, and the phone then does not offer the choice. The same message goes to all phones, without `n`, after every change, and also after a `place` whose `key` starts with `-`; the phone then asks for the `positions` too |
| `fav` | `key`, `on` | Adds to or removes from favorites; the newest is first (at most 2000) |
| `hide` | `kind` 0-2, `names`, `on` | Hides groups (`on` true) or deliberately shows them (`false`); a group that has not been touched is not in the list |
| `guide_pick` | `key`, `id` | The channel of the list takes its programme from the guide's channel with this `id`, on the box and on every phone; an empty `id` goes back to the one that fits by itself. An `id` that the guide in use does not have changes nothing and stays kept (at most 500) |
| `seen` | `key` | A channel watched on the phone. The box itself adds the channel playing on the box; the last 50 channels are kept |
| `unseen` | `key` | Takes a channel off the recent ones; an empty `key` takes all of them |
| `phones`, `unpair` | `id` | `{"t":"phones","phones":[{id,name,me}]}` |
| `invite` | | `{"t":"invited","link":"iptvbox://pair?…"}`: the QR text with a key of its own, for a device without a camera. Valid for 5 minutes and single-use; asking again ends the one before. `error` with `busy` while the box has no network |
| `numbers` | | For measurement: rendered and dropped frames, audio level, memory |

Error reasons: `unknown` (no such command), `bad` (field missing or wrong), `idle` (nothing is playing), `live`, `end`.

## State

Sent to all phones once on connecting, right after `paired` or `welcome`, on every change and, while playing, every 5 seconds:

`{"t":"state","seq":12,"phase":"playing","key":"…","title":"…","sub":"…","live":false,"pos":61000,"dur":5400000,"vol":40,"size":1,"lang":"en","audio":[{id,lang,name,on}],"subs":[…],"next":"…","countdown":10}`

- A phone that chose something before it had heard the first `state` waits for it. When another film or channel is on, it shows that one and asks the person before it sends `play`.
- `phase`: `idle`, `opening`, `playing`, `paused`, `waiting` (waiting for data; if there is a `why`, it is reconnecting), `ended`, `failed`.
- `why`: `no_network`, `refused` (the subscription may be open elsewhere), `unavailable`, `not_found`, `unsupported`, `behind` (from Android 10 on: another app is in front and this one may not come over it; nothing was opened).
- The `key` of a programme that is over and watched again is `past:FROM-TO:KEY`: its times in Unix seconds and the channel's key. To the box it is an entry like a film; whoever does not know the form takes it for no entry of the list.
- After some hours (3 unless the TV's settings say otherwise) without a key of the remote or a command that a person gives (`play`, `pause`, `resume`, `seek`, `skip`, `audio`, `subtitle`, `volume`, `next`, `prev`, `cancel_next`) the TV asks whether anybody still watches, and stops two minutes later. The phones are not told of the question; they see `idle` when it stops.
- When the TV is turned off, what plays becomes `paused` some ten seconds later and its connection is closed; what was only opening, or about to follow, becomes `idle`. The box can tell only with a TV that protects the HDMI link (HDCP) while it is on. What a phone starts while the TV is off goes on.
- `next` and `countdown` are sent only when they exist. The stream address is never included.

## List

The list is the household's single copy: the box refreshes it from the address, and the phones get it from the box. The address contains the subscription; the box does not give it back in any reply.

| Message | Fields | Reply |
|---|---|---|
| `list_info` | | `{"t":"list_info","version","size","sha","count","has_url","every","last","why","busy"}`; if a short list is awaiting approval, `asks` (number of entries). If the address is that of an account (`…/get.php?username=…&password=…`), `ends`: `{"known","at","asked","why","busy"}`, where `at` is in seconds and 0 when there is no end date, `asked` in milliseconds, and `why` one word when the last question got no answer (`refused`, `odd`, `not_found`, `no_network`, `unavailable`, `io`). A box that cannot ask leaves it out, and then a phone does not offer it. The same message goes to all phones, without `n`, on every change. If there is no list file on the box, `version` is 0 |
| `list_url` | `url` (optional), `every` 0, 12, 24 or 168 hours | `ok`, `bad`, `failed`. Without `url` only the interval changes |
| `list_refresh` | | `ok`, `no_url`, `playing` |
| `list_ends` | | Asks the provider once when the subscription ends; the answer comes with the next `list_info`. `ok`, `none` (the address is not that of an account), `playing`, `soon` (less than a minute after the last time), `busy` (something is being fetched). The box never asks by itself |
| `list_forget` | | Deletes the address; the list stays |
| `list_accept`, `list_discard` | | Uses or deletes the pending short list |
| `list_get` | `from` | `{"t":"list","version","size","sha"}`, followed by raw chunks (at most 256 KB, each preceded by its length) |
| `list_put` | `size`, `sha` | `go`; the phone sends the raw chunks; then `ok` or `error` (`cut`, `ask`, `not_a_list`, `empty`, `too_big`, `busy`, `io`) |

A separate connection is opened (with `hello`) for `list_get` and `list_put`. That connection closes when the transfer is done and carries no notifications in the meantime. The box does not download the list from the address while it is playing a stream.

A list that a device downloaded from an account's address has the covers of its series behind its last line, one `#X-SERIES-COVER:<address> <name>` each, from one `get_series` request after the download. They are part of the file: `size` and `sha` include them, and whoever gets the list gets them too. Other players skip them as comments.

### Several lists

The box can keep up to five lists. One is in use: `list_info`, `list_get`, `list_refresh`, `list_url`, `list_forget` and the guide are always about that one. The others wait with their address, their last file and their small guide, so changing to one that was there before needs no request to a provider; each is refreshed by its own time, and only while it is in use. Favourites, places, recent channels and hidden groups belong to the household, not to a list: what the list in use does not have is not shown and not forgotten.

| Message | Fields | Reply |
|---|---|---|
| `lists` | | `{"t":"lists","use":1,"next":2,"lists":[{"id":1,"name":"…","count":97794,"has_url":true,"last":0,"why":""}]}`. The same message goes to all phones, without `n`, on every change. `next` is there while a list that has no file yet is being fetched. An older box answers `unknown`, and the phone then shows no lists |
| `lists_add` | `name`, `url`, `guide` (optional) | `ok` with `id`, `bad`, `full`, `failed`. `guide` is the address of a guide that belongs to this list alone, as an account has one; it goes before a guide that the list names itself and before the common ones, and is deleted with the list, or when the address of the list is changed or forgotten. It is fetched as soon as nothing plays and is in use from the moment it has arrived and is a list; until then, and if it fails, the one before stays in use |
| `lists_use` | `id` | `ok`, `none`, `playing`. With a file it is in use at once; without one as in `lists_add`, but its address is asked at most once a minute |
| `lists_name` | `id`, `name` | `ok`, `none`, `bad`. A name has 1 to 40 characters |
| `lists_drop` | `id` | `ok`, `none`, `used` (the one in use cannot go). Its address, its file and its guide are deleted |

`list_put` with a `name` gives the box a new list instead of the file of the one in use. An `id` is never used again. `version` in `list_info` also grows when another list comes into use. A list is judged short (`asks`) against its own last file only. Addresses are never given back.

## Programme guide

The box makes one small guide out of the XMLTV files at its addresses, once a day and never while something plays, and the phones get it from the box. Every six hours it asks the entered addresses, not one that the list names, whether a file changed (`HEAD`, then `ETag` or `Last-Modified`), and fetches them anew only then; `last` is when it last knew that it was up to date. Its form is that of `core/guide.blood`; times in it are Unix seconds. An address may hold the subscription; the box does not give it back in any reply.

| Message | Fields | Reply |
|---|---|---|
| `guide_info` | | `{"t":"guide_info","version","size","sha","from_list","has_url","last","why","busy"}`. The same message goes to all phones, without `n`, on every change. `version` is 0 without a guide. `from_list`: the list names its own guide, which goes before entered addresses. With several addresses `why` can name what kept one of them out of a guide that was made |
| `guide_urls` | `urls`: 0 to 4 addresses, the first ones going first | `ok`, `bad`, `failed`. An empty array forgets them |
| `guide_refresh` | | `ok`, `no_url`, `playing` |
| `guide_get` | | `{"t":"guide","version","size","sha"}`, followed by raw chunks as for `list_get`, on a connection of its own |

## What the box says on its own

`{"t":"note","why":"full"}`: There is no space left on the box, and the last change could not be saved. It goes to all phones and expects no reply.
