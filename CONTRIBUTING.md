# Contributing to VaultCtrl

Thanks for wanting to help. VaultCtrl is maintained by one person, so small, focused changes are the easiest to review and get in.

## Bugs and ideas

- **A bug:** open a [bug report](https://github.com/VoidedKN0X/VaultCtrl/issues/new/choose) with the app's version, your phone and the steps to see it.
- **An idea:** open a [feature request](https://github.com/VoidedKN0X/VaultCtrl/issues/new/choose). For anything bigger than a small fix, please ask in an issue before you write the code, so no work is wasted.
- **Security problems don't go in a public issue or pull request.** Report them privately: [Report a vulnerability](https://github.com/VoidedKN0X/VaultCtrl/security/advisories/new) (see [SECURITY.md](SECURITY.md)).

Issues and pull requests are public. Take server addresses, account names, tokens and anything else personal out of text, logs and screenshots first.

## Build and test

You need [Android Studio](https://developer.android.com/studio), or JDK 17 and the Android SDK. The README's [Build from source](README.md#build-from-source) section has the details.

```bash
git clone https://github.com/VoidedKN0X/VaultCtrl.git
cd VaultCtrl
./gradlew assembleDebug testDebugUnitTest
```

Please build and run the unit tests yourself before you open a pull request, and try your change on a phone or an emulator.

## Style

- Kotlin with Jetpack Compose; match the code around your change and keep it small. New dependencies need a good reason: the app has no Google libraries, no analytics and no ads, and that stays so.
- Text people see goes in `app/src/main/res/values/strings.xml` in plain English, with its translations in the other `values-*` folders.
- Every library and build plugin is checked against `gradle/verification-metadata.xml`. When you change a dependency, say so in the pull request: the file has to be updated with it.
- A new permission needs a reason people can read in the README.
- No test data that is real: no real server addresses, accounts, tokens, names or phone numbers in code, tests, screenshots or commit messages.

## Pull requests

- One change per pull request, with a short description of what it does and how you tested it.
- Say what people will notice, in one or two plain sentences: that becomes the release note.
- By sending a pull request you agree that your contribution is licensed under the project's licence, GPL-3.0 (see [LICENSE](LICENSE)).

## Releases

Releases are not made by hand. When `versionName` goes up on `main`, GitHub Actions builds the APK, signs it with the release key in a separate job that runs none of the app's build code, and publishes it; [SECURITY.md](SECURITY.md) has the details and the key's fingerprint. So please **don't change `versionCode` or `versionName` in a pull request** and don't attach APKs: the maintainer bumps the version and writes the changelog entry when releasing.
