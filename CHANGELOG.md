# Changelog

## 0.1.0 — unreleased

First version.

- Wakes only when Android reports "Wi-Fi needs sign-in"; no background service, no polling.
- Accepts click-through login pages: forms, continue links, script buttons, gateway disclaimers.
- Reads gateway disclaimers whose terms box sits outside the form and whose buttons pass the choice to a script, such as FortiGate's `sb('1')`.
- Never submits pages asking for passwords, personal details, codes or payment; never ticks marketing boxes.
- Skips a button whose script sets a field from a value it can't read, since the page's default may mean "decline".
- Asks once per new login page (or accepts new pages automatically, if you choose).
- Learns how long sessions last and signs in again as soon as one ends.
- One screen that says what is happening: signed in (and until when), needs you, watching or paused.
- Follows your wallpaper colours on Android 12+, light and dark.
- English and Simplified Chinese; the app's language can be chosen separately on Android 13+.
