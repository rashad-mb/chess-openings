# Openings

An app for iPhone and Android that finds the mistakes in your chess openings from your chess.com games, and trains the right moves. Needs iOS 26 or Android 8.

- **Mistakes:** bad moves you keep repeating, and games where you left your repertoire, costliest first. The same mistake in different positions of an opening counts as one. Each comes with an explanation, plays out on the board, and can be practised. On iPhone also the first move that really hurt in each of your latest games and opponents' mistakes you didn't punish.
- **Tree:** every opening you have played, with your results for each move.
- **Repertoire:** the moves you want to play, and the replies you have no answer to yet.
- **Train:** pick White or Black. Puzzles ask for the best move where you went wrong before and in typical positions of your most played openings. Openings are trained from move 1 to move 12, including your opponents' other move orders. On iPhone you can also play on against the engine from where your lines end, until you have found eight good moves.

## Install on Android

1. On the phone, download [Openings.apk](https://github.com/rashad-mb/chess-openings/releases/download/android/Openings.apk). The link always has the newest version.
2. Open the file, and allow your browser to install apps if Android asks.

To update, install the new file over the old app. Your repertoire stays. A repertoire exported from the iPhone app can be imported on Android, and the other way round.

## Install on iPhone from Linux with iLoader

1. Download `Openings.ipa` from [the latest release](https://github.com/rashad-mb/chess-openings/releases/latest).
2. Install [iLoader](https://github.com/nab138/iloader/releases) and `usbmuxd` (often already there).
3. Connect the iPhone by cable, unlock it and tap Trust.
4. Open iLoader, sign in with your Apple ID, choose to import an IPA, and pick `Openings.ipa`.
5. On the iPhone, trust your Apple ID in Settings > General > VPN & Device Management, and turn on Settings > Privacy & Security > Developer Mode if iOS asks for it.

With a free Apple ID the app stops opening after 7 days. Install the IPA again over the old one, without deleting it, to keep your repertoire. You can also export it to a file from the account screen.

## Development

Every push to `main` runs the logic tests and publishes a new release. `swift test` runs the same tests on any machine. On a Mac, `xcodegen generate` makes the Xcode project. The "Simulator walkthrough" workflow runs the app and saves screenshots.

Test a new feature on Android first, which needs no Mac, then run one short walkthrough (`testQuick`) and merge. Releases are built on [Codemagic](https://codemagic.io) (`codemagic.yaml`, repository secret `CODEMAGIC_TOKEN`), or on GitHub's Macs when Codemagic can't do it. Codemagic has 250 free minutes a month, so keep them for releases: tests run on GitHub's Macs, unless their queue holds up something urgent and you choose `codemagic` as the runner.

The Android app is in `android/`, written in Kotlin. It uses the same engine, opening names and pieces, and its `core` package follows `Core/` file by file, so a change to one belongs in the other too. `./gradlew :app:testDebugUnitTest` runs its tests and `./gradlew :app:installRelease` installs it. Pushes to `main` that touch it update the `android` release, signed with the key in the repository secret `ANDROID_SIGNING_KEY`. Pull requests also run it on an emulator.

Evaluations come from the [Lichess cloud](https://lichess.org/api#tag/Analysis/operation/apiCloudEval) where it has the position, one request at a time, and otherwise from Stockfish on the phone. This needs no account. (iPhone only so far.)

## Licence

GPL v3, because the app contains [Stockfish 11](https://github.com/official-stockfish/Stockfish). Pieces by Colin M.L. Burnett (GPL v2+). Opening names from [lichess-org/chess-openings](https://github.com/lichess-org/chess-openings) (CC0).
