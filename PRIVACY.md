# Contour EQ privacy policy

_Last updated: December 9, 2026_

Contour EQ is an audio equalizer. It is built to work entirely on your device. It has no account, no ads, no analytics and no tracking, and it sends nothing about you to the developer or anyone else.

## What stays on your phone

- Your profiles, device and app assignments, headphone corrections and settings are stored in the app's private storage.
- If Android backup is on, Android includes that settings file in your own Google account backup so it can be restored on a new phone. The developer cannot access it.

## Permissions and why they're used

| Permission | Why |
|---|---|
| Modify audio settings | To apply the equalizer to your audio. |
| Notifications / foreground service | Android stops background apps unless they show a notification; this keeps the EQ running. |
| Nearby devices (Bluetooth) | To read your headphones' name, so each pair can have its own sound and AutoEQ match. |
| Usage access (optional) | To know which app is open for per-app profiles and suggestions. App names are only used on the device. |
| Microphone (optional) | Two uses: the live spectrum (Android requires this permission to read output levels; nothing is recorded), and room correction, where the mic listens to test tones for about 20 seconds. Audio is analysed on the phone and never stored or sent. |
| Camera (optional) | Only to scan a QR code that someone shared with you. |
| Internet | Only to download the public AutoEQ headphone database from GitHub (`raw.githubusercontent.com`). No data about you is sent. |

## Sharing

When you share a profile, its EQ settings are put into a link or QR code that you send yourself. It contains only the profile (name and EQ values).

## Wear OS

The optional watch tile talks only to your own phone over Google's Wear OS connection.

## Children

The app isn't directed at children and doesn't collect personal information from anyone.

## Contact

Questions: open an issue at https://github.com/yzquierdo17-web/Contour-EQ/issues
