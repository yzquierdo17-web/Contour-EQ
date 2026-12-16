# Publishing Contour EQ on Google Play

Everything the Play Console asks for, ready to paste.

## 1. The file to upload
Every green build attaches **ContourEQ-Play-<version>.aab** to the GitHub release. That's the Play build: same app, without the GitHub self-updater (Play doesn't allow apps to update themselves).

**Upload key.** Your private upload key is kept outside the repo (never commit it). Add it as one GitHub secret named `PLAY_UPLOAD_KEY` (value: `<password>:<base64 of upload.jks>`). After that, every build signs the Play bundle with it. Keep a backup of the key file. If it's ever lost, Google can reset it (Play Console → App integrity).

## 1b. Contour Pro (the paid unlock)
The Play build sells a one-time unlock with product ID **`contour_pro`**. Free: EQ, AutoEQ, per-device sound, music player. Pro: Pro engine, dynamic EQ, convolution, effects inside the player, smart switching, Wi-Fi sync. GitHub builds are always fully unlocked (developer/tester channel).

1. Play Console → **Setup → Payments profile**: create a merchant account (needed to get paid).
2. Upload `ContourEQ-Play-<version>.aab` to **Testing → Internal testing** (Play only lets you create products after a build with billing is uploaded).
3. **Monetize → Products → One-time products → Create**: Product ID `contour_pro` (exactly), name "Contour Pro", price (suggested $4.99), then **Activate**.
4. **Setup → License testing**: add your Gmail, so you can test buying without being charged.
5. Install from your internal testing link, open Effects → Pro → Unlock, and buy with the test card.

## 2. Store listing
- Text: `fastlane/metadata/android/<language>/` (title, short and full description) for English, Spanish, Portuguese (Brazil) and French
- App icon (512×512) and feature graphic (1024×500): `fastlane/metadata/android/en-US/images/`
- Phone screenshots: download the **store-screenshots** artifact from the latest GitHub Actions run (Android 15 emulator)
- Category: Music & Audio. Tags: Equalizer, Audio

## 3. Privacy policy URL
`https://github.com/yzquierdo17-web/Contour-EQ/blob/main/docs/privacy.md`
(Optional: turn on GitHub Pages → main /docs for a nicer URL: `https://yzquierdo17-web.github.io/Contour-EQ/privacy`)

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
