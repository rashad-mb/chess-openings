# Patzer

An app for iPhone and Android that finds the mistake you keep making in your chess.com games, lets you fix it on the board, and shows in your next games that it's gone. Needs iOS 26 or Android 8.

- **Fix:** your usual mistake plays itself with what it costs, you find the way out, and your plan follows as arrows.
  **All holes** under the board lists all mistakes that keep coming back, costliest first, with every real game in which you fell in or stayed out. `Core/Holes.swift` explains the rules that find them.
- **My games:** how the opening went in your latest games, with an evaluation bar. Filter for mistakes or clean openings, and set how strict that is.
- **Lines:** every line you play and meet as a tree with its names, your games and how many you won. Train any branch.

## Install on Android

1. On the phone, download [Openings.apk](https://github.com/rashad-mb/chess-openings/releases/download/android/Openings.apk). The link always has the newest version.
2. Open the file, and allow your browser to install apps if Android asks.

To update, install the new file over the old app.

## Install on iPhone from Linux with iLoader

1. Download `Openings.ipa` from [the latest release](https://github.com/rashad-mb/chess-openings/releases/latest).
2. Install [iLoader](https://github.com/nab138/iloader/releases) and `usbmuxd` (often already there).
3. Connect the iPhone by cable, unlock it and tap Trust.
4. Open iLoader, sign in with your Apple ID, choose to import an IPA, and pick `Openings.ipa`.
5. On the iPhone, trust your Apple ID in Settings > General > VPN & Device Management, and turn on Settings > Privacy & Security > Developer Mode if iOS asks for it.

With a free Apple ID the app stops opening after 7 days. Install the IPA again over the old one, without deleting it, to keep your games.

## Development

Both apps share the version number in `VERSION`. Describe a new version in `CHANGELOG.md` first: that section becomes the notes of its release. Pushing a new number to `main` tests and releases both, so the same number always means the same features; other pushes release nothing. `swift test` runs the same tests on any machine. On a Mac, `xcodegen generate` makes the Xcode project. The "Simulator walkthrough" workflow runs the app and saves screenshots.

Test a new feature on Android first, which needs no Mac, then run one short walkthrough (`testQuick`) and merge. Releases are built on [Codemagic](https://codemagic.io) (`codemagic.yaml`, repository secret `CODEMAGIC_TOKEN`), or on GitHub's Macs when Codemagic can't do it. Codemagic has 250 free minutes a month, so keep them for releases: tests run on GitHub's Macs, unless their queue holds up something urgent and you choose `codemagic` as the runner.

The Android app is in `android/`, written in Kotlin. It uses the same engine, opening names, plans, pieces and places, and its `core` package follows `Core/` file by file, so a change to one belongs in the other too. `./gradlew :app:testDebugUnitTest` runs its tests and `./gradlew :app:installRelease` installs it. Each release also replaces the APK in the `android` release, whose link never changes, signed with the key in the repository secret `ANDROID_SIGNING_KEY`. Pull requests also run it on an emulator.

Evaluations come from the [Lichess cloud](https://lichess.org/api#tag/Analysis/operation/apiCloudEval) where it has the position, one request at a time, and otherwise from Stockfish on the phone. This needs no account.

## Licence

GPL v3, because the app contains [Stockfish 11](https://github.com/official-stockfish/Stockfish). The pieces in `Resources/pieces.txt` are drawn for this app. Opening names from [lichess-org/chess-openings](https://github.com/lichess-org/chess-openings) (CC0). Plans in `Resources/plans.tsv` are counted from public chess.com games between players rated 2300 or more, by `tools/make_plans.py`. The places in `Resources/places.txt` are drawn in `tools/places` and written by its `export.js`.
