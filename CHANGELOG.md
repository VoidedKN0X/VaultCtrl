# Changelog

What changed in each VaultCtrl release. Every release on the [Releases page](https://github.com/VoidedKN0X/VaultCtrl/releases) also lists the exact changes in that build.

To publish a new version: bump `versionCode` and `versionName` in `app/build.gradle.kts`, add a section here, and push to `main`. Pushes without a version bump only build; they don't make a release.

## v0.1.0 (2026-12-15)

The first Android version of VaultCtrl, the Ctrl series' Bitwarden and Vaultwarden password manager (until now only on Linux phones).

### New
- **Log in** to bitwarden.com, bitwarden.eu or your own Vaultwarden or Bitwarden server, with the master password (PBKDF2 or Argon2id, checked against Bitwarden's limits) or a personal API key; two-step login with an authenticator app, e-mail, YubiKey OTP or Duo; Bitwarden's new-device code.
- **The vault** like the Bitwarden app: search, favourites, types, verification codes, folders, collections and trash; every item type, custom fields, password history, attachments, master password re-prompt and organisation items.
- **Autofill** for apps and browsers: matching logins offered for their own website or app, and a search that unlocks first.
- **Send** texts and files with every option; **generator** for passwords, passphrases and usernames; **vault health** with Have I Been Pwned.
- **Locking** with the master password, Bitwarden's PIN unlock or your fingerprint, a vault timeout, lock or log out, and locking when the screen turns off.
- **Copied secrets** are marked sensitive and cleared after the time you choose and when the vault locks.
- Everything on the phone sealed with a key from the Android Keystore; an offline copy of the vault.
- **Settings backup** in the same format as VaultCtrl for Linux, **Hide in screenshots** and **Hide in recent apps** (on by default), launcher shortcuts.
- English, Dutch, French and German.
