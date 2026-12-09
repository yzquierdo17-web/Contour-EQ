# Play Store release checklist

## Listing text

**App name:** Contour EQ: Equalizer & AutoEQ

**Short description (80 chars max):**
Equalizer for every output: Bluetooth, USB DACs and wired, with AutoEQ built in.

**Full description:**

Contour EQ gives every pair of headphones and every speaker its own sound, and switches automatically when you plug in or connect.

• Works system-wide: music, video and games
• Separate sound for Bluetooth, USB DACs, the headphone jack and the speaker
• AutoEQ built in: 8,800+ measured headphones, detected automatically over Bluetooth
• Your sound on top of the correction, with Harman, neutral, warm or bright targets
• 10-band graphic EQ plus unlimited parametric bands; drag them right on the graph
• Room correction for speakers using your phone's mic
• Hearing test that tunes each ear
• Per-app profiles, voice chat mode, smart suggestions
• Bass enhancer, volume leveler, loudness, limiter, virtualizer
• Live spectrum, 3D visualizer wallpaper
• Sleep timer, Quick Settings tile, home-screen widget, Wear OS tile
• Share profiles by QR code or link
• No ads, no account, no tracking

## Before submitting

1. **Signing:** create a private upload key and Play App Signing. Do not use `keystore/contour.jks` (it's public in this repo, fine only for sideloading). Point `signingConfigs` at a key stored in GitHub Secrets.
2. **Upload** `app-release.aab` from the CI artifacts (already built by the workflow).
3. **Privacy policy URL:** `https://github.com/yzquierdo17-web/Contour-EQ/blob/main/PRIVACY.md`
4. **Data safety form:** no data collected or shared. Microphone audio is processed on-device only.
5. **Sensitive permission declarations Google will ask for:**
   - `PACKAGE_USAGE_STATS`: Play restricts this. Explain per-app profiles; Google may still decline, in which case ship a Play build without per-app profiles and suggestions.
   - `FOREGROUND_SERVICE_SPECIAL_USE`: explain "system-wide audio effect must stay attached to playback sessions", and attach a short screen recording.
   - `RECORD_AUDIO`: spectrum + room correction, in-app only and user-started.
6. **Screenshots:** EQ tab with a curve, Devices tab with headphones, Effects tab, the AutoEQ search, the wallpaper. Use 1080×2400 phone shots, and add a 7" tablet shot to show the side-by-side layout.
7. **Content rating:** Everyone; questionnaire answers all "no".
8. **Wear OS:** upload the wear APK as a separate Wear form-factor release under the same app.
