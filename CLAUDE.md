# VaultCtrl

Native Bitwarden / Vaultwarden password manager in the VKNXWorks Ctrl series. The Android port of VaultCtrl-Linux (Rust/GTK, `~/VaultCtrl-Linux` on the dev PC): same features, strings and settings file format where Android allows, plus Android's autofill. Kotlin, Jetpack Compose, Material 3, manual DI (`AppContainer`), DataStore for settings, sealed files for everything else. Template: DocCtrl.

## Layout

- `data/bw/` is pure Kotlin (no Android imports), the port of VaultCtrl-Linux's `src/bw/`, tested on the JVM:
  - `Crypto.kt` (SymKey, Kdf limits, EncString with constant-time MAC check before decrypting, type 0 only with AES-only keys, type 7 refused, buffers, RSA-OAEP, Send keys), `Pbkdf2Sha256.kt` (byte-exact PBKDF2), `Argon2.kt` (Argon2id + BLAKE2b, RFC 9106).
  - `Api.kt` (HttpURLConnection client: prelogin, token, two-step, refresh, call, upload/download; https only except loopback), `Session.kt` (login, lock/unlock, PIN wrap, sync, every change), `Model.kt` (decrypt/encrypt items and Sends; unknown parts kept from `raw`), `Totp.kt`, `Generator.kt` (EFF list in `src/main/resources`), `Health.kt`, `Ssh.kt` (Ed25519 from RFC 8032), `UriMatch.kt` (autofill matching), `Json.kt`.
- `data/VaultManager.kt`: lock state, PIN guard (one check at a time, counted before checking, 5 tries), fingerprint (Keystore BIOMETRIC_STRONG key), vault timeout, screen-off lock, Duo hand-back (`.DuoCallback` alias enabled only while a Duo login waits).
- `data/VaultStore.kt`: account/tokens/vault/unlock sealed with `SealedFile` under the Keystore-wrapped data key; `data/Clipboard.kt`: EXTRA_IS_SENSITIVE + clearing.
- `autofill/`: `VaultAutofillService`, `AutofillParser`, `AutofillActivity` (unlock + pick).
- `ui/`: login, lock, vault (list, item, editor), send, generator, settings (You, Settings, folders, health, backup).

## Hard rules

- Keep the Linux crypto rules; never log secrets; never accept http:// except loopback; never accept `bitwarden://` unless a Duo login waits.
- Google-free. Every user-facing string in en/nl/fr/de: add new ones to `~/ctrl-android-tools/vaultctrl-strings.py` and run `android-strings.py` (translations from VaultCtrl-Linux's `data/i18n`).
- Settings open only from the profile picture. Backup format `{"app":"VaultCtrl","version":1,"settings":{…}}` stays compatible with VaultCtrl-Linux; security settings only get stricter on restore.
- Tests only against `MockBitwarden` (test sources, 127.0.0.1, synthetic accounts), never real servers or accounts.

## Tests

`./gradlew testDebugUnitTest`: crypto vectors (SDK, RFC), TOTP, generator, health, SSH, model, settings backups, and the protocol against the mock server. The mock also runs standalone for emulator checks (`MockBitwarden.main`, port as argument, reached through `adb reverse`).

## Build, signing, releasing

As DocCtrl: AGP 9.5.1, Gradle 9.9.2, Kotlin 2.4.21, compileSdk 37, minSdk 35, targetSdk 36; `build.yml` with an unsigned build job and a separate sign job checking `EXPECTED_CERT_SHA256` (must match README.md and SECURITY.md); a release only when `versionName` is bumped, with a CHANGELOG section.
