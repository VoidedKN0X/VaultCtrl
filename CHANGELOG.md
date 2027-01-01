# Changelog

What changed in each VaultCtrl release. Every release on the [Releases page](https://github.com/VoidedKN0X/VaultCtrl/releases) also lists the exact changes in that build.

To publish a new version: bump `versionCode` and `versionName` in `app/build.gradle.kts`, add a section here, and push to `main`. Pushes without a version bump only build; they don't make a release.

## v0.1.13 (2027-01-01)

Checked before this release was published, with a made-up vault server, with builds shrunk like the released one, and without a crash. **On a Samsung Galaxy S9:** updated from 0.1.12, where a wrong password was refused and the right one opened the vault. Also there: the list "Vault timeout", in six text sizes on its side and in three upright: opened, an entry tapped, scrolled to its last line and closed with Back. Not tried: a real server and a real fingerprint.

### Fixed
- **A panel that fills almost the whole screen reacts to taps.** In two of the Ctrl apps, such a panel took no tap and didn't close with Back, with the phone on its side or with large text. VaultCtrl has the same kind of panel; a narrow strip above it stays free now.

## v0.1.12 (2026-12-31)

Checked before this release was published, with a made-up vault on a computer and without a crash of VaultCtrl. **On a Samsung Galaxy S9,** with a copy shrunk like the released one that could reach nothing else: updated from 0.1.11 with a PIN; a wrong PIN was refused, and the right one opened the vault, also after VaultCtrl had been ended. **On an Android emulator, for the changed encryption key:** the key was changed while the vault was open and a note was being typed: at the next sync the vault locked, said why and offered no PIN any more; the master password opened it, every item could be read, and the next note was saved under the new key. The typed note was gone and nothing of it had been sent. The same happened when the key had changed while VaultCtrl was closed, with a PIN, with a stand-in for the finger, and with "Never" as timeout; afterwards a PIN, the finger and "Never" could be set up again and worked after a restart. A key that can't be read locked nothing. The page was looked at in English, German, French and Dutch with the largest text, upright and on its side: the whole text and "Log out" can be reached. When the server no longer accepted the login, VaultCtrl said so and logging out worked. In 0.1.11 all items became unreadable after such a change, and a new note was saved under the old key. **Also there:** "Remove password" with other fields typed in but not saved, the separator, and an item that can't be read. That a save under way isn't sent under the old key was tested with a made-up server only, not by hand. **Not tried:** a real Bitwarden or Vaultwarden server, and a real finger.

### Fixed
- **When the encryption key of your account was changed on another device, VaultCtrl notices it.** It locks at the next sync, says why and asks for your master password; your PIN and fingerprint, which held the old key, are turned off and can be set up again. Before, it went on with the old key: your items couldn't be read, and what it saved could be opened by no other device. Something that is just being saved at that moment isn't sent under the old key either.
- "Remove password" on the page of a Send keeps what you typed there and didn't save yet. It put the Send's saved values back.
- A new word separator in the generator takes the place of the one before. The field ignored what was typed after the first sign.
- The page of an item that can't be read has no "More" any more: there was nothing in it.

## v0.1.11 (2026-12-31)

Checked before this release was published, with a made-up vault on a computer and without a crash of VaultCtrl. **On a Samsung Galaxy S9,** with a copy shrunk like the released one that could reach nothing else: updated from 0.1.10 with a PIN: a wrong PIN was refused, and the right one opened the vault, also after VaultCtrl had been ended. The questions for the master password and for a new PIN were used on their side with the keyboard open, in English with normal text and in German with the largest: what was typed stayed in sight, also in the second field, and so did "The PINs don't match"; for the password, one swipe brought the buttons; a PIN set that way opened the vault after a restart. Both questions stayed closed to other apps' windows. **On an Android emulator:** a login, a card, an identity, a note, an SSH key, a text Send and a file Send were made with their fields filled in and their switches and choices changed, a login was changed in every field, and a Send only in its notes and one switch. What arrived at the made-up server was opened with the password: every value was right, the file was the same, and the old password was in the history. After a restart everything was still there. In 0.1.10 the same text Send arrived without its text, its notes and its switches. A Send and an item that can't be read showed the warning and no way to save. The lowest field of an item, of a Send and of the panel for an API key was typed in with the keyboard open, upright and on its side: the text stayed in sight. Settings and the options of the generator were changed one by one and were still changed after a restart; a backup of the settings held them and was put back. **Not tried:** a real Bitwarden or Vaultwarden server, and a real finger.

### Fixed
- **What you type in a Send is kept.** Only the name was taken over: the text, the private notes and the switches (hide the text, hide your e-mail address, disable) stayed as they were, both in a new Send and in one you edited.
- **Locking in the very moment something is being saved can't make that unreadable any more.** The key could be overwritten while it was still in use, and an item or a Send could reach the server so that nothing can open it. It was a very short moment; found by reading the code, and repeated in a test that saves and locks all the time.
- A Send that can't be read is shown as such and can't be edited, so that nothing is saved over it. Items already were.
- **With the phone on its side and the keyboard open, the field you type in stays in sight,** also the second one when you set a PIN. The buttons come after it, one swipe further. In 0.1.10 the buttons stood above the keyboard and took the field's place, so you typed without seeing it.
- **While you type on a page, the field stays above the keyboard.** Before, a field low on the page of an item or a send, or in the panel for an API key, was behind it, so you typed without seeing it.

## v0.1.10 (2026-12-31)

Checked before this release was published, with a made-up vault on a computer and without a crash of VaultCtrl. **On a Samsung Galaxy S9,** with copies shrunk like the released one that could reach nothing else: updated from 0.1.9 with a PIN: a wrong PIN was refused, and the right one opened the vault, also after VaultCtrl had been ended. The PIN was turned off, and after a restart the master password opened the vault. The questions for the master password and for a new PIN were opened with the keyboard open, upright and on their side, with normal and with the largest text: the buttons stood above the keyboard, and a PIN was set that way. Both questions stayed protected from screenshots and other apps' windows the whole time. The list of items was looked at with the largest text. **On an Android emulator:** every page was opened in German on its side, with normal and with the largest text, and measured: no button was off the screen or covered. On its side, the panels for a new item, a new Send, an item's menu, copying, the generator's history and the vault timeout were scrolled to their last line. **Not tried:** a real Bitwarden or Vaultwarden server, a real finger, and login with a code sent by email.

### Fixed
- With large text, the names of vault items, their usernames and what stands under the title of a page get more lines instead of ending in dots.
- **A question with a field stays above the keyboard.** With the keyboard open, the buttons of such a question were behind it: with large text, with the phone on its side, and on some phones also with normal text.
- **With the phone on its side, a panel at the bottom scrolls to its last line.** Before, "SSH key", the last kind of a new item, stood below the screen and couldn't be reached.
- The question about settings that can't be read looks like the other questions, and with large text or on its side it scrolls as a whole.
- Leaving the login page while a code is being sent by email isn't taken for an error any more. (Found by reading the code.)

## v0.1.9 (2026-12-30)

Checked before this release was published, with a made-up vault on a computer, with test copies shrunk like the released one that could reach nothing else, and without a crash of VaultCtrl. **On a Samsung Galaxy S9:** updated from 0.1.8 with a PIN: a wrong PIN was refused, and the right one opened the vault, also after VaultCtrl had been ended. The questions for the master password and for a new PIN were opened in French and Dutch with the largest text, upright and on their side, with the keyboard open: both could be read to their last word, and the buttons stood whole on the screen. The icon was looked at in the list of apps and on the home page, by day and by night, and in Android's themed icons. **On an Android emulator:** an item was opened and its attachment saved. A new folder was still there after VaultCtrl had been ended. Every page was opened with the largest text in German and French, and in German also on its side, and measured: no name of a setting was cut any more, and no button was off the screen or covered. The page for a vault that the server calls empty could be read to its end. The questions for the master password, for a new PIN and for a new folder were opened with normal and larger text in English and with the largest text in German, upright and on their side, also with the keyboard open: they could be read to their end. The questions for the password and the PIN stayed hidden from screenshots. **Not tried:** a real Bitwarden or Vaultwarden server, a real finger, and other home screens than the one of the test phone.

### Fixed
- With the phone on its side, or with large text, a question uses more of the screen and scrolls as a whole, so that a long one can be read to its end. Buttons that don't fit beside each other stand under each other.
- While a list is open at the bottom of the screen, the letters of the status bar follow a change between light and dark.
- The app's icon is a little smaller, so that all of it has room inside the round shape that Android cuts out.
- The names of settings and their explanations get the lines they need. Before, a long one ended in dots, mostly with large text. With large text, the title of a page may take two lines, and the kinds in the generator stand under each other.

## v0.1.8 (2026-12-27)

Checked before this release was published, on a Samsung Galaxy S9 with a made-up vault on a stand-in server. In builds like the released one: updated from 0.1.7 with a PIN, a wrong PIN refused and the right one accepted; the PIN page on its side in German with large text, also with digits typed before the phone was turned; Vault, Send, Generator and You; "Sync now" on the You page and on the Vault page, in order, with a server error, after the session ended and without a server, one message each time. In test builds: the settings page in light and dark, also with large text; a refused login, which went out once at the first unlock, not at the next two, and once for each tap on Sync; a proxy's page, after which no new login was needed; logging in again after a refusal; "Never" and other vault timeouts, saved, not saved, and with damaged settings, with "Try again" and "Start over"; a switch that couldn't be saved; the settings saved to a file after Android had ended VaultCtrl behind the page for choosing it, and with settings damaged by then, which left no new file and an earlier good one as it was; and a pretended fingerprint and "Never" set in 0.1.7, which both still opened the vault, with the master password asked before the fingerprint was turned on again. **Not tried:** a real server or a real proxy, a real fingerprint, a server that really blocks an address, and a phone with full storage.

### Changed
- **A login the server refused isn't sent again by itself.** After such a refusal VaultCtrl tried the same login again at every unlock and every sync of its own, and a server that blocks an address after some wrong tries could lock you out. Now it waits until you tap Sync, log in again, or start VaultCtrl anew: one try each time. The vault on this phone stays open to you, as before.
- **The PIN page with the phone on its side:** the digits are beside the dots, so all of them can be reached without scrolling.
- Newer versions of the libraries VaultCtrl is built with.

### Fixed
- **A damaged settings file no longer looks like settings of your own.** VaultCtrl went on with the standard settings and said nothing. Now it says so once the vault is open, changes nothing, and lets you try again or start over; the damaged file is kept. Until then the vault locks as soon as you leave the app.
- **A setting that couldn't be saved is said**, for example on a full phone. The switch only jumped back, and a restored settings file was reported as restored. A vault timeout or "Never" that couldn't be saved is no longer half set.
- The PIN keys keep their background while the PIN is checked.
- An export that can't happen because your settings can't be read no longer leaves an empty file behind.
- "Sync now" on the You page says how it went. Only the one on the Vault page did.
- In Settings, the rows with a switch have the same icon tile as the other rows.

## v0.1.7 (2026-12-26)

Checked before this release was published, on a Samsung Galaxy S9, with builds shrunk like the released one that could only reach a stand-in server, and a made-up vault: updating from 0.1.6 with a PIN; the master password asked before a fingerprint, a longer timeout, "Never", "Lock" instead of "Log out" and a new PIN, with a wrong and the right one, and not asked for stricter choices; five wrong ones in a row, the last after a restart, after which only the master password opened it; an empty vault from the server, with the saved copy opened, still there after a restart, and gone once the items were back; a server that refused the login, with what the log-out question says then; "Log out" as the timeout with a saved copy or a refused login, which locked instead, also after a restart in the first case; logging out and in again. **Not tried on a phone:** a real server, a real fingerprint (the build said there was one), using the server's empty vault for good, a copy from before a changed master password, attachments, and two-step login.

### Added
- **An empty vault from the server no longer costs your last copy.** When a sync says that the vault is empty and this phone still has items, VaultCtrl keeps them aside, sealed, before it takes over the empty vault: the server may have lost its data. The Vault page says so. You can look at the saved copy and copy things from it, or use the server's vault; that is asked again, for it deletes the copy. A copy from before your master password changed opens with the one you had then. Logging out says that the copy goes too. The copy goes by itself only when every item is back on the server, not older, not in the trash and with its attachments.

### Security
- **Making the vault easier to open asks for your master password first.** Someone with your open vault in their hands could set a PIN of their own, turn on fingerprint unlock, or choose a longer vault timeout or "Never", and get in again later. The same goes for changing "Log out" to "Lock" and for turning off "Lock with the phone". It works without a server. Making it stricter asks nothing, and what you had already set stays as it is.
- **After five wrong master passwords in a row the vault locks,** where the open vault asks for it (these settings, and protected items). Then only the master password opens it, not the PIN, the fingerprint or "Never". Nothing is deleted. A password that couldn't be checked doesn't count.
- **A vault timeout with "Log out" no longer deletes what may be your last copy.** While there is such a saved copy, or after the server refused this login, it locks instead. Then only the master password opens the vault, not the PIN, the fingerprint or "Never", also after a restart.
- **After logging out, a late answer from the server brings nothing back.** A sync that was still under way could write the account to the phone again.

### Fixed
- **A sync only takes over a whole vault, and only this account's.** An answer without items could pass as a vault and empty the copy on this phone. An empty vault is also refused while the copy on this phone can't be read.
- **The settings export waits until the settings are read.** Right after a start it could save the standard ones as if they were yours. When they can't be read, nothing is saved and an existing file you picked stays as it was.
- When an attachment can't be downloaded or saved, no empty or half-written file stays behind.
- **Logging out says when it may delete your last items.** When the server refused this login, or answered with another account's vault, it may have been set up again. The question no longer says that your vault stays on the server, but that the items on this phone may be the last copy.
- A server that is starting, or a proxy's page, no longer says that your session ended and that you have to log in again.
- Sync errors about the vault itself are now shown in your language.

## v0.1.6 (2026-12-25)

Checked before this release was published, on a Samsung Galaxy S9 with a stand-in server and a made-up vault: updating from 0.1.5 with a PIN, with a wrong PIN still counted, a new start, no server, and the master password after five wrong PINs; a new note whose answer got lost, with and without a sync that worked, saved again from the same page, and with that page closed, VaultCtrl locked or ended in between; a web page as the answer to a new note, which was not in the list afterwards; typed text kept with the phone turned. **Not tried on a phone:** a web page or a lost answer for a deleted item, a folder, a Send or an attachment (only in automatic tests on a PC, and an attachment there only with a file that did not arrive), a real server, a fingerprint, the autofill window, and a vault with two-step login.

### Fixed
- **A change only counts as done when the server says so.** When a proxy in front of the server answered with a web page, such as its sign-in page, VaultCtrl took that for "done": an item, a folder or a Send left the list although it was still on the server, and a Send's link kept working. Now it says that a web page came back, and the item stays.
- **A lost answer is no longer "couldn't reach the server".** When a change went out and no answer came, VaultCtrl syncs and looks. If the change is there, it's done; if not, it says that it isn't known and what you typed stays. Until a sync works, no other change is sent. Saving again from the same open page changes what that page made itself; it never writes over another item, also not one with the same name. You can still end up with two when you closed the page in between, or when the server was still busy with the first one: delete the one you don't need.
- **Every change goes out once.** The phone's own network code can send some requests again by itself.
- **No empty attachment or Send stays** when its file couldn't be uploaded: the entry goes again and VaultCtrl says so.
- The name of a folder that couldn't be saved comes back in the same box.

## v0.1.5 (2026-12-24)

Checked before this release was published, on a Samsung Galaxy S9 with a stand-in server, a made-up vault and made-up failures of the secure key: updating from 0.1.4 with a PIN, a login and the offline copy, also without a server; ending the app at three steps of the key's move; the key not answering, gone, and back again, with no file changed and the wrong PINs still counted; logging in again after a lost key, ended halfway twice; logging in when the key was lost while logged out, and while it did not answer, with "Try again"; logging out with files set aside; "Never" as vault timeout with its key failing; a damaged account, PIN file and offline copy; a new item, a changed one and a text Send with a shortcut opened over them, and a new item and a Send with the phone turned. **Not seen on a phone with the separate security chip or a fingerprint:** the S9 has no such chip, and no fingerprint was set up. Also not tried: a real server, the autofill window, and a vault with two-step login.

### Fixed
- **Files the phone can't open for a moment are never taken for empty.** VaultCtrl seals what it keeps on the phone with a key in the secure hardware. If that didn't answer, or the key stopped working after a phone update, VaultCtrl could write a nearly empty state over the one with your PIN and fingerprint. Now nothing is written over: VaultCtrl says whether the phone didn't answer, the key is gone or a file is damaged, and it keeps trying. The autofill window says the same instead of "not logged in".
- **When the key is really gone,** you log in again and your vault comes back from the server. You set the PIN and fingerprint again. The old files stay on the phone, set aside, until you log out; an earlier set stays too.
- **A login is saved again after the key was lost while you were logged out.** VaultCtrl couldn't save anything then and asked you to log in at every start.
- When a login can't be saved, VaultCtrl says so and why, and lets you try again. Until then it lasts until VaultCtrl closes.
- Logging out also deletes the files of the account that were set aside earlier.
- **A wrong PIN always counts.** When VaultCtrl can't read or write the number of wrong tries, it doesn't check the PIN and asks for the master password.
- A save that fails halfway no longer costs the last good copy of the file.
- With "Never" as vault timeout, a key that stopped working is made again after you unlock with the master password.
- **Turning the phone keeps the page you were on,** with what you typed. It started again when the phone was turned on its side or back.
- **What you're typing in an item stays** when a launcher shortcut opens search, the generator or another new item. "New item" did nothing while an item was open.

### Security
- The key that seals VaultCtrl's files, and the one for "Never" as vault timeout, are no longer made in the separate security chip but in the phone's ordinary secure hardware, and the old ones move over by themselves. Keys in that chip can stop working after a phone update. This gives up some protection: someone who has the phone and can break into its ordinary secure hardware, but not into that chip, could take the keys out and open the files. With "Never" as vault timeout that opens the vault. With a PIN that also works after a restart, every PIN could then be tried away from the phone, without the limit of 5. Without those two, the vault still needs your master password. The fingerprint's key never was in that chip.
- The files' key is now kept twice, with two separate keys, and either one opens it. An old one is only replaced after the new one was read back and opened.

## v0.1.4 (2026-12-23)

Checked before this release was published, with test builds on a Samsung Galaxy S9 and a stand-in server with a made-up vault: updating from 0.1.3 with a PIN set keeps the account and the vault; unlocking with the PIN and with the master password after the update; opening a login, leaving the app and coming back; going back to the top on Vault and Generator (Send had too little to scroll). Not tried: fingerprint unlock, because that phone has no screen lock, and a real server.

Checked right after the release, with a test build of the same code: a made-up login's verification code and its seconds were the same as a code computed on a PC, across the change to the next code, after more than a minute in another app, and after locking and unlocking. The list of all codes was not opened.

### Fixed
- **Tap the tab you're on to go back to the top** of its page. Until now that did nothing.
- **Verification codes** only count down while they're on screen.

## v0.1.3 (2026-12-16)

### Security
- **Autofill checks the browser itself.** Before VaultCtrl believes which website a browser shows, it checks the browser's signing certificate (33 well-known browsers are built in; a browser that came with the phone counts too). An app that only carries a browser's name gets no website logins. A browser VaultCtrl has no record of asks once, in the autofill screen: "Is this your browser?"
- **A server can't quietly weaken your master password's protection.** VaultCtrl remembers the key-stretching settings of your account. If the server later asks for less, logging in stops with an explanation before anything is sent; "I changed it myself" goes on.
- An account below Bitwarden's default (PBKDF2 600,000 or Argon2id) gets an advice after logging in, with where to raise it.
- The keyboard is asked not to learn from what you type in VaultCtrl. Words it already knows are still suggested.
- Releases are signed with APK Signature Scheme v3 as well as v2, with the same key: updates install as before.

### Fixed
- Single-line texts end in an ellipsis or shrink instead of being cut off.

## v0.1.2 (2026-12-15)

### Fixed
- An app shortcut tapped after Android had closed VaultCtrl in the background is no longer ignored.
- **Phone on its side:** screens keep clear of the navigation buttons and the camera cutout at the left or right edge.
- **Large text:** the bottom bar shows the selected tab's name only when it fits whole (no "Vi…"); a switch's explanation in Settings is never cut short.

## v0.1.1 (2026-12-15)

### Changed
- The **bottom bar** sits lower, closer to the bottom edge, like the other Ctrl apps.

### Fixed
- **Another password manager's autofill** (Bitwarden, a browser's) no longer offers to save VaultCtrl's master password or the passwords and codes in your items: VaultCtrl's screens are closed to other autofill services.
- **"Synced 0 minutes ago"** right after a sync now reads "Synced just now".
- **Large text:** the seconds in a code's countdown ring stay inside the ring, and the bottom bar's tabs always fit (the selected tab's name shortens if it must).
- **Back** tapped twice quickly could close the main screen too and leave an empty screen.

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
