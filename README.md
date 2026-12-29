# VaultCtrl

**A native password manager for your Bitwarden or Vaultwarden vault.**

[![Latest release](https://img.shields.io/github/v/release/VoidedKN0X/VaultCtrl?label=download)](https://github.com/VoidedKN0X/VaultCtrl/releases/latest) ![Android 15+](https://img.shields.io/badge/Android-15%2B-3DDC84?logo=android&logoColor=white) [![License: GPL-3.0](https://img.shields.io/badge/license-GPL--3.0-blue)](LICENSE) ![Telemetry-free](https://img.shields.io/badge/telemetry-none-brightgreen) [![Sponsor](https://img.shields.io/badge/sponsor-GitHub-ea4aaa?logo=githubsponsors&logoColor=white)](https://github.com/sponsors/VoidedKN0X)

VaultCtrl speaks the Bitwarden client protocol itself: your master password, PIN and keys stay on the phone, and everything is encrypted and decrypted there, exactly as the official Bitwarden apps do it. It works with Bitwarden's US and EU cloud and with self-hosted Bitwarden or Vaultwarden servers.

Part of the [Ctrl series](#the-ctrl-series) by VKNXWorks. It's the Android version of [VaultCtrl for Linux phones](https://github.com/VoidedKN0X/VaultCtrl-Linux), with the same features where Android allows, and Android's autofill on top.

VaultCtrl is not made by or affiliated with Bitwarden Inc. or the Vaultwarden project.

<a href="https://apps.obtainium.imranr.dev/redirect?r=obtainium://add/https://github.com/VoidedKN0X/VaultCtrl"><img src=".github/assets/badge_obtainium.png" alt="Get it on Obtainium" height="80"></a> <a href="https://voidedkn0x.github.io/CtrlF-Droid/"><img src=".github/assets/badge_ctrlf-droid.png" alt="Get it from our F-Droid repo" height="80"></a>

## Screenshots

<p>
<img src=".github/assets/screenshots/1-vault.png" width="200" alt="Vault">
<img src=".github/assets/screenshots/2-item.png" width="200" alt="Item">
<img src=".github/assets/screenshots/3-folders.png" width="200" alt="Folders">
<img src=".github/assets/screenshots/4-vault-light.png" width="200" alt="Vault light">
</p>

## Features

**Account**
- bitwarden.com, bitwarden.eu or your own server (Vaultwarden or self-hosted Bitwarden)
- Log in with e-mail and master password (PBKDF2-SHA256 and Argon2id with your account's settings, checked against Bitwarden's minimums and maximums), or with a personal API key
- Two-step login: authenticator app (TOTP), e-mail code (send again), YubiKey OTP, Duo (opens in the browser; the answer comes back through a `bitwarden://` link, or paste it), "remember me"
- Bitwarden's new-device verification (e-mailed code, send again)
- Refresh tokens: the session renews itself; sync on unlock and by hand; an offline copy of the vault when the server can't be reached
- Organisations and collections (the organisation keys arrive RSA-encrypted and are opened with your private key)

**Vault**
- Laid out like the Bitwarden mobile app: search, favourites, item types with counts, verification codes, folders, collections, trash
- Every item type: logins (username, password, authenticator key, websites with their match detection, passkeys kept intact), cards, identities, secure notes, SSH keys; newer types (bank account, driver's licence, passport) are shown and their fields can be edited
- Custom fields (text, hidden, checkbox, linked), password history, master password re-prompt, item keys
- Create, edit, clone, favourite, move to the trash, restore, delete for good; a changed password goes into the password history; organisation items with their collections, and changing an item's collections
- Attachments: download (decrypted on the phone), add, delete
- Verification codes (TOTP: SHA-1/256/512, 1-10 digits, any period, Steam Guard) with a countdown ring
- Copy buttons everywhere; copied secrets are marked sensitive (so keyboards and the clipboard preview don't show them) and cleared after the time you choose (never, 10 s … 5 min), and when the vault locks
- Optional website icons from your server's icon service
- Folders: add, rename, delete

**Autofill** (Android's autofill service, which you choose in Settings): logins are offered for their own website (as reported by a known browser whose signing certificate checks out (a browser VaultCtrl has no record of asks you once), and only into fields of that website, not another site's frame), or for an app through an `androidapp://` website (matched by package name); **Search VaultCtrl** unlocks if needed and fills any login you pick. Protected items ask for the master password first.

**Send**: new text or file Send with Bitwarden's options (deletion date, expiry, maximum views, password, hide the text, hide my e-mail, private notes, disable), edit, remove the password, delete, copy the link. Links work with the official apps and the web.

**Generator**: passwords (5-128 characters, A-Z, a-z, 0-9, !@#$%^&*, minimum numbers and special characters, avoid ambiguous characters), passphrases (EFF's long word list, 3-20 words, separator, capitalise, include a number), usernames (random word, plus-addressed e-mail, catch-all e-mail); history until the vault locks; also from the item editor.

**Vault health**: weak passwords (a zxcvbn-like estimate), reused passwords, exposed passwords (Have I Been Pwned with k-anonymity: only the first 5 characters of each password's SHA-1 leave the phone), websites on plain http://; check one password from the item.

**Locking**: master password, PIN (Bitwarden's PIN unlock: the user key wrapped by a key your account's KDF makes from the PIN; optionally only after the master password was used once since VaultCtrl started; one PIN is checked at a time and after 5 wrong PINs the master password is needed) and fingerprint (strong biometrics only, checked by the phone's secure hardware; needs the master password or PIN after the phone restarts and every 72 hours). Vault timeout: immediately, 1-30 minutes, 1 or 4 hours, when VaultCtrl restarts, or never; lock or log out when it runs out; lock when the screen turns off.

**Launcher shortcuts** (long-press the icon): search the vault, new login, generator, lock vault. Each unlocks first.

**Series features**: settings backup and restore (JSON, the same file as VaultCtrl for Linux, never your vault), You page, Hide in screenshots and Hide in recent apps (both on by default), colour from wallpaper, reduce transparency, short vibrations on tabs, switches and the PIN (Android's own touch feedback, which has its setting in Android), English, Dutch, French and German following your phone's language, the Ctrl look (VaultCtrl's colour is blue).

## Requirements

- Android 15 or newer, on a 64-bit ARM phone
- A Bitwarden account, or your own Vaultwarden or Bitwarden server reachable over **https**
- **Google-free and de-Googled:** no Google Play services, Firebase or other Google libraries, and the app never contacts Google.

## Install

1. Open the [latest release](https://github.com/VoidedKN0X/VaultCtrl/releases/latest) on your phone, scroll down to **Assets** and tap the file that ends in `.apk` (for example `VaultCtrl-v0.1.0.apk`).
2. Open it on your phone. Android may ask you to allow installing apps from your browser or file manager.
3. Updates install over the old version. Your account and settings are kept.

**Automatic updates:** on your phone, tap one of the buttons above (Obtainium, or the [CtrlF-Droid repo](https://voidedkn0x.github.io/CtrlF-Droid/) in F-Droid, Droid-ify or Neo Store).

**A self-hosted server with a certificate from your own CA:** install the CA on the phone (Settings > Security > Encryption & credentials > Install a certificate > CA certificate); VaultCtrl uses the phone's trust store (for a self-hosted server only: Bitwarden's own cloud and Have I Been Pwned are only accepted with the phone's built-in CAs, so an installed CA can't intercept them). Plain `http://` is only accepted for this phone itself (127.0.0.1).

## Is it safe to install?

- **Open source.** All of VaultCtrl's code is in this repo, under the GPL-3.0 licence.
- **Built by GitHub, not on a personal computer.** Every release is built by [the build workflow](.github/workflows/build.yml) on GitHub Actions, straight from the code in this repo. Each build runs the unit tests and checks the app's permissions and that it has no Google libraries. One job builds the APK without any secrets; a separate job that runs no code from this repo signs it and checks the signature.
- **Always signed with the same key.** The SHA-256 fingerprint of VaultCtrl's signing certificate is:

  ```
  C8:46:CB:A1:65:7A:AF:F2:08:F3:12:87:2E:A4:5D:2F:B5:45:05:D6:C3:1B:81:26:41:44:07:6D:20:3E:C3:58
  ```

  Advanced users can check it with [AppVerifier](https://github.com/soupslurpr/AppVerifier).

**Check a download:** the release notes end with the APK's SHA-256 checksum, and each release APK has a signed build provenance attestation: `gh attestation verify VaultCtrl-vX.Y.Z.apk -R VoidedKN0X/VaultCtrl`.

**Permissions.**

| Permission | What VaultCtrl uses it for |
| --- | --- |
| Full network access | Your Bitwarden or Vaultwarden server; Have I Been Pwned and the icon service only when you ask. |
| Use biometric hardware | Optional fingerprint unlock. |
| Hide other apps' floating windows | While the login, lock or PIN screens and confirmations show, other apps' overlays are hidden over them. No prompt. |
| App-internal broadcasts (`com.vknxworks.vaultctrl.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`) | Added by AndroidX so only VaultCtrl can send to its own internal receivers. Nothing to grant. |

No camera, storage, location, contacts or notification permission. Files for attachments and Sends come from Android's file picker.

## Getting started

- **Log in:** pick US, EU or Self-hosted, then your e-mail and master password. If Bitwarden's cloud asks for a captcha, use **Log in with an API key** (web vault > Settings > Security > Keys).
- **Autofill:** Settings > Autofill service, then choose VaultCtrl in Android's list.
- **Unlock faster:** Settings > Unlock with PIN, and Unlock with fingerprint.
- **Duo:** VaultCtrl opens Duo in your browser; after you approve, the browser hands the answer back. If it doesn't, paste the address the browser ended on.

Settings and About are behind your profile picture at the top right of every tab.

## Privacy

**Telemetry-free.** No analytics, crash reporting or tracking. VaultCtrl talks only to your Bitwarden or Vaultwarden server, Have I Been Pwned (when you check passwords: only 5 characters of each SHA-1 hash leave the phone) and the icon service (when you turn website icons on). It's left out of Android's cloud backup and phone-to-phone transfer.

## Security

- **Cryptography as in the Bitwarden SDK:** AES-256-CBC with HMAC-SHA256 cipher strings (the MAC is checked in constant time before anything is decrypted; the old MAC-less type 0 only with an AES-only key, as the SDK does), HKDF-stretched keys, RSA-2048-OAEP for organisation keys, encrypted attachments and Send files. PBKDF2 and Argon2id are checked against Bitwarden's limits before any work is done, so a hostile server can't weaken them or exhaust the phone. The SDK's test vectors and the RFC vectors (Argon2id, PBKDF2, BLAKE2b, TOTP, Ed25519) are part of the unit tests.
- **Keys** are overwritten when the vault locks, and locking drops the decrypted vault and closes every screen. (Text the JVM has shown on screen can't be wiped that way, which is why locking closes everything.)
- **At rest** (the app's private storage, never in backups) everything is sealed with AES-256-GCM under a key wrapped by the Android Keystore: the account (its keys still encrypted with your master key, as on the server), the tokens, the offline copy (still encrypted with the vault's keys) and the PIN-, fingerprint- and never-lock-wrapped keys. A file that can't be opened is set aside, never overwritten.
- **The fingerprint key** is a Keystore key that only works right after a strong biometric match, for each single use, and stops working for good when a fingerprint is added.
- **Duo hand-back:** `bitwarden://` links are only accepted while a Duo login is waiting; the link handler is switched off the rest of the time. Duo's page only opens when it's an https:// address.
- **Network:** https only (the phone's trust store, including CAs you installed), except 127.0.0.1. No secrets are ever logged.

Found a security problem? Please don't open a public issue: [report it privately](https://github.com/VoidedKN0X/VaultCtrl/security/advisories/new). [SECURITY.md](SECURITY.md) says what counts, which versions get fixes and how releases are built and protected.

## What VaultCtrl can't do on Android

- **Passkeys and FIDO2/WebAuthn two-step login:** passkeys stored with your logins are kept intact, but VaultCtrl isn't a passkey provider and can't use security keys for two-step login. Use an authenticator app or e-mail.
- **Saving new logins from autofill:** VaultCtrl fills logins but doesn't offer to save what you type in other apps (add them in VaultCtrl).
- **Inline autofill suggestions in the keyboard:** suggestions show as Android's drop-down list.
- **SSO, "log in with device" and key-connector accounts**, and **Bitwarden's new "v2" account encryption** (COSE, XChaCha20-Poly1305): not supported, as on Linux. Such accounts get a clear message.
- **Live sync (push):** VaultCtrl syncs when it unlocks and when you ask.
- **Multiple accounts at once:** one account at a time (log out to switch).
- **Username forwarding services** (SimpleLogin, addy.io and others) aren't part of the generator.
- **Clipboard clearing after VaultCtrl was closed by Android:** the timer runs while VaultCtrl's process lives; Android itself also clears the clipboard after an hour.
- **Theme choice:** the Android series follows the phone's dark theme; VaultCtrl for Linux's theme setting is kept in backups but not shown.

## How VaultCtrl is made

VaultCtrl is a one-person project by VoidedKN0X (VKNXWorks). Much of the code is written with the help of AI (Claude, by Anthropic). I decide what the app does, review the changes and use the app myself. Every change is listed in the [changelog](CHANGELOG.md).

## Build from source

You need JDK 17 and the Android SDK (or Android Studio).

```bash
git clone https://github.com/VoidedKN0X/VaultCtrl.git
cd VaultCtrl
./gradlew assembleDebug testDebugUnitTest
```

The unit tests include a small mock Bitwarden server (`app/src/test/.../mock/MockBitwarden.kt`, 127.0.0.1 only, synthetic accounts) that the whole protocol runs against.

**Dependency verification.** Every library and build plugin download is checked against `gradle/verification-metadata.xml`; the build fails on any mismatch.

## Support the project

VaultCtrl is free and open source. If it's useful to you, you can support development on [GitHub Sponsors](https://github.com/sponsors/VoidedKN0X). Please report bugs and ideas with the [issue forms](https://github.com/VoidedKN0X/VaultCtrl/issues/new/choose).

## The Ctrl series

Native apps for self-hosted services and everyday tools, all with the same design. Most of them exist for Android and for Linux phones (postmarketOS / Phosh). The Android apps install from their Releases page or the [CtrlF-Droid](https://github.com/VoidedKN0X/CtrlF-Droid) F-Droid repo, the Linux apps with apk from the [Ctrl apk repository](https://github.com/VoidedKN0X/ctrl-apk).

| App | What it's for | Android | Linux |
| --- | --- | --- | --- |
| AdCtrl | Control your AdGuard Home DNS server | [AdCtrl](https://github.com/VoidedKN0X/AdCtrl) | [AdCtrl-Linux](https://github.com/VoidedKN0X/AdCtrl-Linux) |
| ArrCtrl | Radarr, Sonarr, Prowlarr, Bazarr, qBittorrent, autobrr and Cleanuparr in one app | [ArrCtrl](https://github.com/VoidedKN0X/ArrCtrl) | [ArrCtrl-Linux](https://github.com/VoidedKN0X/ArrCtrl-Linux) |
| AskCtrl | Chat with Claude, OpenAI and your own AI servers, with your own keys | [AskCtrl](https://github.com/VoidedKN0X/AskCtrl) | [AskCtrl-Linux](https://github.com/VoidedKN0X/AskCtrl-Linux) |
| AuthCtrl | Offline two-factor authenticator with an encrypted vault | [AuthCtrl](https://github.com/VoidedKN0X/AuthCtrl) | [AuthCtrl-Linux](https://github.com/VoidedKN0X/AuthCtrl-Linux) |
| BeamCtrl | TV remote for phones with an IR blaster | [BeamCtrl](https://github.com/VoidedKN0X/BeamCtrl) | – |
| BinCtrl | Waste collection calendar for Belgium, with reminders | [BinCtrl](https://github.com/VoidedKN0X/BinCtrl) | [BinCtrl-Linux](https://github.com/VoidedKN0X/BinCtrl-Linux) |
| CallCtrl | Phone app: dialer, call history and in-call screen | [CallCtrl](https://github.com/VoidedKN0X/CallCtrl) | – |
| CameraCtrl | Private camera with RAW (DNG) on every lens | [CameraCtrl](https://github.com/VoidedKN0X/CameraCtrl) | [CameraCtrl-Linux](https://github.com/VoidedKN0X/CameraCtrl-Linux) |
| ChatCtrl | Matrix chat client for matrix.org and self-hosted Synapse | [ChatCtrl](https://github.com/VoidedKN0X/ChatCtrl) | [ChatCtrl-Linux](https://github.com/VoidedKN0X/ChatCtrl-Linux) |
| ClockCtrl | Alarms, timers, stopwatch and world clock | [ClockCtrl](https://github.com/VoidedKN0X/ClockCtrl) | [ClockCtrl-Linux](https://github.com/VoidedKN0X/ClockCtrl-Linux) |
| ContactCtrl | Contacts: browse, edit, import and export | [ContactCtrl](https://github.com/VoidedKN0X/ContactCtrl) | – |
| CordCtrl | Unofficial, native Discord client | [CordCtrl](https://github.com/VoidedKN0X/CordCtrl) | [CordCtrl-Linux](https://github.com/VoidedKN0X/CordCtrl-Linux) |
| CraftyCtrl | Manage Minecraft servers on Crafty Controller | [CraftyCtrl](https://github.com/VoidedKN0X/CraftyCtrl) | [CraftyCtrl-Linux](https://github.com/VoidedKN0X/CraftyCtrl-Linux) |
| DateCtrl | Calendar for the calendars on your phone and your accounts | [DateCtrl](https://github.com/VoidedKN0X/DateCtrl) | [DateCtrl-Linux](https://github.com/VoidedKN0X/DateCtrl-Linux) |
| DiagCtrl | Offline phone tests and reports | [DiagCtrl](https://github.com/VoidedKN0X/DiagCtrl) | – |
| DocCtrl | Private, offline viewer for PDFs, e-books and comics | [DocCtrl](https://github.com/VoidedKN0X/DocCtrl) | [DocCtrl-Linux](https://github.com/VoidedKN0X/DocCtrl-Linux) |
| FilesCtrl | File manager with NFS, SMB, SFTP, FTP and WebDAV | [FilesCtrl](https://github.com/VoidedKN0X/FilesCtrl) | [FilesCtrl-Linux](https://github.com/VoidedKN0X/FilesCtrl-Linux) |
| FluxCtrl | Native Fluxer chat client with voice and video calls | [FluxCtrl](https://github.com/VoidedKN0X/FluxCtrl) | [FluxCtrl-Linux](https://github.com/VoidedKN0X/FluxCtrl-Linux) |
| FrigateCtrl | Watch and review your Frigate NVR cameras | [FrigateCtrl](https://github.com/VoidedKN0X/FrigateCtrl) | [FrigateCtrl-Linux](https://github.com/VoidedKN0X/FrigateCtrl-Linux) |
| GalleryCtrl | Private, offline gallery with an encrypted vault | [GalleryCtrl](https://github.com/VoidedKN0X/GalleryCtrl) | [GalleryCtrl-Linux](https://github.com/VoidedKN0X/GalleryCtrl-Linux) |
| HomeCtrl | Native app for your Home Assistant | [HomeCtrl](https://github.com/VoidedKN0X/HomeCtrl) | [HomeCtrl-Linux](https://github.com/VoidedKN0X/HomeCtrl-Linux) |
| ImmichCtrl | Photos and backup for your Immich server | [ImmichCtrl](https://github.com/VoidedKN0X/ImmichCtrl) | [ImmichCtrl-Linux](https://github.com/VoidedKN0X/ImmichCtrl-Linux) |
| JellyCtrl | Movies, shows, music and Live TV from Jellyfin | [JellyCtrl](https://github.com/VoidedKN0X/JellyCtrl) | [JellyCtrl-Linux](https://github.com/VoidedKN0X/JellyCtrl-Linux) |
| LijnCtrl | Live De Lijn bus and tram departures | [LijnCtrl](https://github.com/VoidedKN0X/LijnCtrl) | [LijnCtrl-Linux](https://github.com/VoidedKN0X/LijnCtrl-Linux) |
| LinkCtrl | Connect your phone and computer (KDE Connect) | [LinkCtrl](https://github.com/VoidedKN0X/LinkCtrl) | [LinkCtrl-Linux](https://github.com/VoidedKN0X/LinkCtrl-Linux) |
| LumenCtrl | Private, offline photo and video editor | [LumenCtrl](https://github.com/VoidedKN0X/LumenCtrl) | [LumenCtrl-Linux](https://github.com/VoidedKN0X/LumenCtrl-Linux) |
| MailCtrl | Email for Gmail and Proton Mail | [MailCtrl](https://github.com/VoidedKN0X/MailCtrl) | [MailCtrl-Linux](https://github.com/VoidedKN0X/MailCtrl-Linux) |
| MapsCtrl | Private, offline maps and navigation | [MapsCtrl](https://github.com/VoidedKN0X/MapsCtrl) | [MapsCtrl-Linux](https://github.com/VoidedKN0X/MapsCtrl-Linux) |
| MemoCtrl | Notes on your Memos server | [MemoCtrl](https://github.com/VoidedKN0X/MemoCtrl) | [MemoCtrl-Linux](https://github.com/VoidedKN0X/MemoCtrl-Linux) |
| NaviCtrl | Music player for Navidrome servers | [NaviCtrl](https://github.com/VoidedKN0X/NaviCtrl) | [NaviCtrl-Linux](https://github.com/VoidedKN0X/NaviCtrl-Linux) |
| NtfyCtrl | Shared ntfy push service for the Ctrl apps, with topics and history | – | [NtfyCtrl-Linux](https://github.com/VoidedKN0X/NtfyCtrl-Linux) |
| PaperCtrl | Scan and browse documents on Paperless-ngx | [PaperCtrl](https://github.com/VoidedKN0X/PaperCtrl) | [PaperCtrl-Linux](https://github.com/VoidedKN0X/PaperCtrl-Linux) |
| PrintCtrl | Bambu Lab printers through Bambuddy, and Spoolman spools | [PrintCtrl](https://github.com/VoidedKN0X/PrintCtrl) | [PrintCtrl-Linux](https://github.com/VoidedKN0X/PrintCtrl-Linux) |
| ProxCtrl | Manage your Proxmox VE server | [ProxCtrl](https://github.com/VoidedKN0X/ProxCtrl) | [ProxCtrl-Linux](https://github.com/VoidedKN0X/ProxCtrl-Linux) |
| RecorderCtrl | Private, offline voice recorder | [RecorderCtrl](https://github.com/VoidedKN0X/RecorderCtrl) | [RecorderCtrl-Linux](https://github.com/VoidedKN0X/RecorderCtrl-Linux) |
| ReelCtrl | Video and music player for the files on your phone and network streams | [ReelCtrl](https://github.com/VoidedKN0X/ReelCtrl) | [ReelCtrl-Linux](https://github.com/VoidedKN0X/ReelCtrl-Linux) |
| RideCtrl | Offline maintenance, fuel and mod log for your vehicles | [RideCtrl](https://github.com/VoidedKN0X/RideCtrl) | [RideCtrl-Linux](https://github.com/VoidedKN0X/RideCtrl-Linux) |
| SeerrCtrl | Request movies and shows on Seerr / Jellyseerr | [SeerrCtrl](https://github.com/VoidedKN0X/SeerrCtrl) | [SeerrCtrl-Linux](https://github.com/VoidedKN0X/SeerrCtrl-Linux) |
| SendCtrl | Send files and text to nearby devices with LocalSend | [SendCtrl](https://github.com/VoidedKN0X/SendCtrl) | [SendCtrl-Linux](https://github.com/VoidedKN0X/SendCtrl-Linux) |
| ShutterCtrl | Remote control and photo transfer for Canon cameras | [ShutterCtrl](https://github.com/VoidedKN0X/ShutterCtrl) | – |
| SkyCtrl | Weather, air quality, pollen and warnings for your places | [SkyCtrl](https://github.com/VoidedKN0X/SkyCtrl) | [SkyCtrl-Linux](https://github.com/VoidedKN0X/SkyCtrl-Linux) |
| SoundCtrl | JBL headphones and speakers, without the account | [SoundCtrl](https://github.com/VoidedKN0X/SoundCtrl) | – |
| SumCtrl | Offline calculator, unit converter and work tools | [SumCtrl](https://github.com/VoidedKN0X/SumCtrl) | [SumCtrl-Linux](https://github.com/VoidedKN0X/SumCtrl-Linux) |
| SynapseCtrl | Administer your Matrix Synapse server | [SynapseCtrl](https://github.com/VoidedKN0X/SynapseCtrl) | [SynapseCtrl-Linux](https://github.com/VoidedKN0X/SynapseCtrl-Linux) |
| TalkCtrl | Cardo intercom settings, radio and updates | [TalkCtrl](https://github.com/VoidedKN0X/TalkCtrl) | – |
| TapoCtrl | Tapo plugs, bulbs and cameras on your home network | [TapoCtrl](https://github.com/VoidedKN0X/TapoCtrl) | [TapoCtrl-Linux](https://github.com/VoidedKN0X/TapoCtrl-Linux) |
| TextCtrl | Private SMS and MMS messaging | [TextCtrl](https://github.com/VoidedKN0X/TextCtrl) | – |
| TrueCtrl | Monitor and manage your TrueNAS server | [TrueCtrl](https://github.com/VoidedKN0X/TrueCtrl) | [TrueCtrl-Linux](https://github.com/VoidedKN0X/TrueCtrl-Linux) |
| TubeCtrl | YouTube without ads, with SponsorBlock, Return YouTube Dislike and DeArrow | [TubeCtrl](https://github.com/VoidedKN0X/TubeCtrl) | [TubeCtrl-Linux](https://github.com/VoidedKN0X/TubeCtrl-Linux) |
| **VaultCtrl** (this app) | Bitwarden and Vaultwarden password manager | [VaultCtrl](https://github.com/VoidedKN0X/VaultCtrl) | [VaultCtrl-Linux](https://github.com/VoidedKN0X/VaultCtrl-Linux) |
| WakeCtrl | Keep the screen awake, per app or while charging | [WakeCtrl](https://github.com/VoidedKN0X/WakeCtrl) | – |
| WrtCtrl | Manage your OpenWrt router | [WrtCtrl](https://github.com/VoidedKN0X/WrtCtrl) | [WrtCtrl-Linux](https://github.com/VoidedKN0X/WrtCtrl-Linux) |

## License

VaultCtrl is licensed under the [GNU General Public License v3.0](LICENSE). © VKNXWorks

The EFF long word list (`app/src/main/resources/eff-large-wordlist.txt`) is by the Electronic Frontier Foundation, CC BY 3.0. VaultCtrl uses your phone's own fonts; nothing is downloaded.
