# Contour EQ

A system-wide media equalizer for Android 9+ that follows your audio output: Bluetooth headphones, USB DACs/dongles, the 3.5 mm jack and the phone speaker each get their own profile, switched automatically.

## Features
- **Per-device profiles**: assign a profile to a specific device ("Galaxy Buds2", "Apple USB-C dongle") or to a whole output type (all Bluetooth, all USB, wired, speaker), plus a fallback default.
- **10-band graphic EQ + unlimited parametric bands** (peak, low/high shelf, low/high pass with frequency, gain, Q).
- **AutoEQ**: paste or open any `ParametricEQ.txt` / `GraphicEQ.txt` from autoeq.app. **7Hz Salnotes Zero** (oratory1990) is built in. Export any profile back to Equalizer APO format.
- **Effects**: preamp with auto-headroom, balance, bass boost, treble, volume-aware loudness compensation, limiter, virtualizer.
- Presets: Flat, Bass Boost/Reducer, Treble, V-Shape, Vocal, Rock, Electronic, Hip-Hop, Acoustic, Podcast, Gaming: Footsteps, Late Night.
- **AutoEQ search**: search 8,800+ measured headphones and apply a correction in one tap.
- **Per-app profiles**: a game or app gets its own sound while it's open (needs Usage access).
- **Hearing test**: six tones per ear build a gentle left/right correction.
- **Live spectrum analyzer** behind the curve, **drag-on-curve** parametric editing, **hold-to-compare** A/B.
- **Bass enhancer** (punch-range lift + low-band compression) and **volume leveler** (multiband compression).
- **Quick Settings tile** and **home-screen widget** (on/off, next preset).
- **Backup and restore** of everything to a JSON file.
- Appears as the "Equalizer" option inside Spotify, YouTube Music, Poweramp etc.

## How it works
All processing runs through Android's `DynamicsProcessing` effect: input gain/balance → 2-band compressor (leveler, bass enhancer) → a 96-band EQ per ear (the whole curve, compiled from graphic + parametric + tone + loudness filters) → limiter. Android applies effects *before* the audio is routed, so the same chain works over Bluetooth, USB and wired. No root needed.

It attaches in two ways:
1. **Global mode** (session 0): covers all apps, including games and browsers. Most phones support it; the Effects tab shows whether it attached.
2. **App sessions**: players that announce their audio session (Spotify, YouTube Music, Poweramp, most music apps) are picked up automatically.

## Build
**Option A, no PC:** push this folder to a GitHub repo. The included workflow (`.github/workflows/build.yml`) runs the tests and builds the APK; download it from the run's *Artifacts*.

**Option B, Android Studio:** open the folder and click Run. JDK 17 is used.

## Notes
- Allow the notification on first launch: the EQ runs as a small foreground service so Android doesn't stop it.
- If another EQ (Wavelet, Samsung Sound/Dolby, etc.) is active, turn it off. Effects fight over the same audio.
- Bluetooth codecs (LDAC/aptX) are unaffected: the EQ runs before encoding.
- The virtualizer depends on the phone's audio driver. Some phones only apply it to wired/USB output.
