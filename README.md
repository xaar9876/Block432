# Block 432

Android call blocker. Rejects incoming calls from the area codes you choose, unless the number is saved in your contacts.

- **Map tab:** tap a state to block all or some of its area codes, or type a code to block it.
- **Calls tab:** every screened call with date/time, number, state, caller ID name, contact name, number-verification result, and why it was blocked or allowed. Can be shared as a CSV.
- **Report tab:** top area codes, numbers and states calling you (7 / 30 days / all), with one-tap Block.
- **Settings tab:** repeat-caller pass-through (2nd call within 3 min rings), block private/hidden, block spoofed, Always-allow and Always-block lists, daily summary + Sunday weekly report notifications, health alerts, backup/restore, debug log.
- **Home:** status, blocked counts, and "Test a number" (dry run of the exact same rules real calls use).

Rule order: switched off → private/hidden → saved contact (always rings) → Always-allow → Always-block → blocked area code or failed spoof check (repeat callers within 3 min let through).

Data safety: updates keep everything (fixed signing key). An automatic backup (settings + call history) is written to Download/Block432/block432-backup.json on every settings change and daily, so it survives uninstall; Restore reads it back.

Defaults on first run of v2: all Texas area codes blocked.

Download: https://github.com/xaar9876/Block432/releases/download/latest/Block432.apk

Builds run on GitHub Actions on every push. `app/block432.jks` is the fixed signing key so updates install over the previous version.
