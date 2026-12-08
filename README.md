# Block 432

Android call blocker. Rejects incoming calls from the area codes you choose, unless the number is saved in your contacts.

- **Map tab:** tap a state to block all or some of its area codes, or type a code to block it.
- **Calls tab:** every screened call with date/time, number, state, caller ID name, contact name, number-verification result, and why it was blocked or allowed. Can be shared as a CSV.
- **Log tab:** debug log (rotates at ~256 KB). "Share log" sends it with app settings for troubleshooting.

Defaults on first run of v2: all Texas area codes blocked.

Download: https://github.com/xaar9876/Block432/releases/download/latest/Block432.apk

Builds run on GitHub Actions on every push. `app/block432.jks` is the fixed signing key so updates install over the previous version.
