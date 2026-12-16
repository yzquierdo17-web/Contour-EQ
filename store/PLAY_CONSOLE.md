# Publishing Contour EQ on Google Play

Everything the Play Console asks for, ready to paste.

## 1. The file to upload
Every green build attaches **ContourEQ-Play-<version>.aab** to the GitHub release. That's the Play build: same app, without the GitHub self-updater (Play doesn't allow apps to update themselves).

**Upload key (do this before your first upload).** The repo's keystore is public, so don't use it for Play.
1. On a computer: `keytool -genkeypair -v -keystore upload.jks -alias upload -keyalg RSA -keysize 2048 -validity 10000`
2. In GitHub → repo → Settings → Secrets and variables → Actions, add:
   - `UPLOAD_KEYSTORE_B64`: the output of `base64 -w0 upload.jks`
   - `UPLOAD_STORE_PASSWORD`, `UPLOAD_KEY_ALIAS` (upload), `UPLOAD_KEY_PASSWORD`
3. Keep `upload.jks` somewhere safe. With Play App Signing, Google holds the real signing key.

## 2. Store listing
- Text: `fastlane/metadata/android/<language>/` (title, short and full description) for English, Spanish, Portuguese (Brazil) and French
- App icon (512×512) and feature graphic (1024×500): `fastlane/metadata/android/en-US/images/`
- Phone screenshots: download the **store-screenshots** artifact from the latest GitHub Actions run (Android 15 emulator)
- Category: Music & Audio. Tags: Equalizer, Audio

## 3. Privacy policy URL
Turn on GitHub Pages (repo → Settings → Pages → Branch: main, folder: /docs). The URL will be:
`https://yzquierdo17-web.github.io/Contour-EQ/privacy`

## 4. Data safety form
- Does your app collect or share user data? **No**
- (Audio is processed on the device in real time and never stored or transmitted. Crash reports are only sent by the user, through an app they choose.)
- Is data encrypted in transit? Not applicable (nothing is transmitted). Local Wi-Fi sync uses a pairing code.
- Can users request deletion? Uninstalling deletes everything.

## 5. Permission declarations Play will ask about
| Permission | What to say |
|---|---|
| Foreground service: specialUse | Keeps the system-wide equalizer attached to audio output while other apps play. Subtype: "audio equalizer" |
| Foreground service: mediaProjection | Optional Pro engine: captures other apps' audio to apply effects Android's built-in effects can't do. Started only when the user taps Start and approves Android's capture prompt |
| RECORD_AUDIO | Live spectrum, level meter and room correction, all analyzed on the device and never recorded |
| Usage access (PACKAGE_USAGE_STATS) | Optional per-app profiles: detect which app is open |
| Notification listener | Optional genre switching: reads the playing track's genre via media sessions |
| QUERY_ALL_PACKAGES (if flagged) | Not requested |
| REQUEST_INSTALL_PACKAGES | Removed from the Play build |
| BLUETOOTH_CONNECT | Identify connected headphones for per-device profiles and AutoEQ |

Expect the mediaProjection and specialUse declarations to need a short video. Record: Effects → Pro engine → Start → Android's prompt → audio changing.

## 6. Content rating
Questionnaire: Utility/Productivity. No violence, sexual content, gambling or user-generated content → rated Everyone.

## 7. Target audience
18+ or 13+ (not designed for children).
