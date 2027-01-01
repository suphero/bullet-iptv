# Releasing

One command on the Mac makes a release of every app:

```sh
./release.sh check          # tests and store packages; nothing leaves this Mac (about 3 minutes)
./release.sh status         # how the stores stand; reads only
./release.sh 1.2.3          # the release
./release.sh submit 1.2.3   # goes on where a release stopped after its upload
```

`--only ios mac tvos android tv` at the end limits any of these except `submit` to the apps named. The other apps can follow later with the same version: the tag and the release on GitHub then stay as they are. Without a version, the one in `VERSION` counts.

## For each release

1. Write what is new into `NEWS` in `stores/listing.py`, in English and Turkish. Each line names the apps it is true for. **An app without a line is left out of the release.** Google Play allows 500 characters. For the iPhone, also write it into `news` in `stores/languages.py`, in every language there; the command stops when one is missing.
2. If the descriptions change, change them in `stores/listing.py` and `stores/languages.py`, and by hand in the stores: the command sends only the news.
3. Commit, then run `./release.sh check`.
4. Run `./release.sh 1.2.3`.

## What the command does

1. Asks Apple whether a new version is possible. Apple takes none while another one waits for review or is in review; the command then stops before doing anything.
2. Checks that `main` is committed and has everything GitHub has.
3. Runs all tests, then builds the packages. One fault stops it.
4. Looks into each package: id, version, number and, for Android, the signature.
5. Commits `VERSION`, and `phone/app/words.blood` that carries it into the phones, if they changed.
6. Uploads: Apple's packages to App Store Connect, where TestFlight has them too, and Android's to the internal test track.
7. Waits until Apple has processed the builds, then fills in version, news and build.
8. **Shows everything and asks.** Only typing the version sends it for review. Any other answer ends the command; `./release.sh submit 1.2.3` asks again later.
9. Sends all apps for review, pushes `main` and the tag `v1.2.3`, and writes the release on GitHub.

The stores publish an approved version by themselves. How long a review takes is up to them. `status` shows Apple's answer; Google's is only in the Play Console and in its e-mails.

Logs and the state of a release are in `build/release/`, which Git ignores.

## Numbers

- The version is in `VERSION`, and every app takes it from there. The settings show it at their end.
- The build number is one higher than the highest number any store has. It is the same for all apps of a release.
- Google Play has one listing for phone and TV, so the phone's version code is 1000 + number and the TV's 2000 + number. A release of only one of them keeps the other's build.

## When something goes wrong

| What | Do |
|---|---|
| A test or a build fails | The end of its log is shown. Fix it, commit and start again |
| An upload fails | Start again; it takes a new build number |
| Apple is still processing after an hour | `./release.sh submit 1.2.3` later |
| Sending stops halfway | `./release.sh submit 1.2.3`; what was sent is not sent twice |
| Apple refuses a version | Fix it and release the next number; the refused version is used for it |
| "1.0 is waiting for review" | Wait, or release the others with `--only` |

## Keys

They stand in `phone/store.env`, which Git ignores. Keep a copy of the keys outside this Mac: without the upload key, Google has to be asked for a new one.

| Name | What |
|---|---|
| `ASC_KEY`, `ASC_KID`, `ASC_ISS` | App Store Connect key: file, id, issuer |
| `PLAY_KEYSTORE`, `PLAY_KEYSTORE_PASSWORD` | The upload key that signs the Android packages |
| `PLAY_SERVICE` | Google service account: path of its JSON file, outside the repository |

`PLAY_SERVICE` is made once:

1. In the [Google Cloud console](https://console.cloud.google.com), create a project, for example `bullet-iptv`.
2. Under *APIs & Services > Library*, enable **Google Play Android Developer API**.
3. Under *IAM & Admin > Service Accounts*, create an account named `release`. It needs no role in the project.
4. Open the account, then *Keys > Add key > Create new key > JSON*. Move the file to `~/.bullet-iptv/play-service.json` and run `chmod 600` on it.
5. In the [Play Console](https://play.google.com/console), under *Users and permissions > Invite new users*, enter the account's e-mail address. Give it access to Bullet IPTV only, with the permissions to view app information, to release to testing tracks and to release to production.
6. Add `PLAY_SERVICE=~/.bullet-iptv/play-service.json` to `phone/store.env`. `./release.sh check` then asks Google for its highest build number, which shows whether the key works.

## Not tried yet

The tests use made-up stores. Reading from Apple and building the packages have been done for real. Uploading with this command, filling in versions, sending for review, everything at Google and the GitHub release have not: watch the first release step by step.
