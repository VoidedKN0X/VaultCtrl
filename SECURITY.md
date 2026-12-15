# Security policy

Thank you for helping keep VaultCtrl and its users safe.

## Reporting a problem

**Please don't report security problems in a public issue.** Report them privately instead:

1. Go to the [Security tab](https://github.com/VoidedKN0X/VaultCtrl/security) of this repo.
2. Click **Report a vulnerability** and describe what you found, how to reproduce it, and which version of VaultCtrl you used.

Only the maintainer can see the report. I'll reply as soon as I can, work on a fix, and credit you in the changelog if you'd like.

## Supported versions

Only the latest release gets security fixes. Please update before reporting, and check the [changelog](CHANGELOG.md) to see whether it's already fixed.

## What counts

VaultCtrl holds your password vault, so anything that weakens it counts, for example:

- Decrypting data whose MAC doesn't check, accepting MAC-less (type 0) data with a normal key, or anything else that lets changed data through
- A server (or someone in the middle) that can make VaultCtrl weaken the KDF, send secrets in the clear, open non-https addresses, or read the vault
- Keys, master password, PIN or decrypted items ending up on disk unsealed, in logs, in backups, or in memory after the vault locks
- Ways around the lock, the PIN limit (one check at a time, 5 tries), the fingerprint's 72-hour rule, or the master password re-prompt
- Autofill offering a login to an app or website it doesn't belong to
- Another app being able to read VaultCtrl's data, send it a `bitwarden://` link that does something, or make it do something you didn't ask for
- Copied secrets that aren't marked sensitive or aren't cleared

## How releases are protected

Every release is built from this repo by GitHub Actions and signed with the same release key. Its SHA-256 certificate fingerprint is:

```
C8:46:CB:A1:65:7A:AF:F2:08:F3:12:87:2E:A4:5D:2F:B5:45:05:D6:C3:1B:81:26:41:44:07:6D:20:3E:C3:58
```

The key never meets the build: the job that runs Gradle (and with it every plugin and library) has no secrets and produces an unsigned APK. A separate job that checks out nothing and runs no build code signs that APK, then refuses to pass it on unless it is signed by exactly this certificate and its contents are unchanged.

The [CtrlF-Droid repo](https://voidedkn0x.github.io/CtrlF-Droid/) only accepts APKs signed with this key.
