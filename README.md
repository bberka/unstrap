<h1 align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/assets/logo-dark.png">
    <img src="docs/assets/logo-light.png" alt="unstrap" height="56">
  </picture>
</h1>

**Answers, not dashboards.**

> This is an independently developed fork of [sayed0am/unstrap](https://github.com/sayed0am/unstrap). Development continues here, and changes are not sent back upstream.

unstrap is an Android app for the **Amazfit Helio Strap**. Other apps hand you dashboards to read. unstrap tells you how you slept, how ready you are and what your day needs, in plain words. It replaces the Zepp app, syncs your sleep, heart rate, HRV, SpO₂, stress and workouts, and keeps everything on your phone.

<p align="center">
  <img src="docs/screenshots/today.png" width="19%" alt="Today in the morning: Recovery 77, and how your body looks against your normal">
  <img src="docs/screenshots/evening.png" width="19%" alt="Today in the evening: the day in one line, Energy and steps">
  <img src="docs/screenshots/recovery-detail.png" width="19%" alt="The Recovery page: the score, its last seven days and what drove it">
  <img src="docs/screenshots/sleep.png" width="19%" alt="Sleep: last night's stages and night vitals">
  <img src="docs/screenshots/workout-live.png" width="19%" alt="During a walk: the pace in dots, 142 bpm in zone 3">
</p>

<sub>The first four use the sample data debug builds can generate. The workout is a real walk with a real strap.</sub>

## Features

unstrap says what your day needs in a sentence, then shows the number, compared with your own normal. Today changes through the day, and every card opens the reasons behind it.

- Recovery each morning from HRV, resting heart rate and sleep
- Energy through the day: sleep fills it, effort and stress drain it
- Sleep stages, score, regularity, naps and night vitals
- Steps, active minutes, Heart points, Load and time to recover
- Phone workouts with live heart-rate zones, GPS maps and strap buzzes
- Live heart rate, alarms, health alerts and call or notification buzzes
- Find strap, restart, firmware updates and an off-body reminder
- CSV export and import, and Android Health Connect
- Two columns on foldables and tablets

Added in this fork: weight logging, more live workout stats, a heart rate broadcast switch, skin temperature in Health Connect, an opt-in [LAN API](docs/lan-api.md), a switch for strength set tracking and a Plain numbers setting.

It has been tested with one strap on one Android 16 phone. Other phones and firmware are untested. To report a problem, copy the log from **You → Diagnostics** and attach it to an [issue](https://github.com/bberka/unstrap/issues).

## Install

Download the APK from the [latest release](https://github.com/bberka/unstrap/releases/latest) and open it on your phone (Android 11 or newer). The app then offers new releases under **You → Updates**.

This fork's app ID is `io.github.bberka.unstrap`, so it installs beside upstream unstrap and starts empty. To move your history, make a backup in the old app and restore it here.

To pair, you need your strap's auth key:

1. **Link the strap in the Zepp app once**, with an email and password account. (Google or Apple sign-in won't work inside unstrap, but you can add an email to your Zepp account.)
2. **Put the strap on its charger** near the phone and force-stop Zepp. Don't unlink the strap in Zepp, because that wipes the key.
3. In unstrap, go to **You → your strap → Sign in with Zepp**, check the strap it finds, and tap **Pair this strap**.

Can't add an email? Get the key on a computer with the [Gadgetbridge guide](https://gadgetbridge.org/basics/pairing/huami-xiaomi-server/#on-a-computer), then tap **Enter it yourself**. Treat the key like a password.

## Privacy

No cloud for your health data, no analytics, no trackers. unstrap only goes online when you ask it to (to sign in with Zepp, to check for firmware, or to load map tiles for a GPS workout), and once a day to ask GitHub whether a new unstrap is out, which you can turn off. [privacy.md](docs/privacy.md) lists every request and every permission, and why.

## Good to know

- **The first pairing still needs Zepp.** The strap only accepts a first pairing Zepp's server has signed. After that, everything is local.
- **Scores won't match Zepp's.** unstrap uses its own model, written out in plain words in [calculations.md](docs/algorithms/calculations.md), with the research behind it in [evidence-review.md](docs/algorithms/evidence-review.md). Recovery needs about a week of nights before it shows a score, and settles over four weeks.
- **Android only.**
- **Not a medical device.** The scores are estimates for personal insight, not medical advice. If you're worried about a reading, talk to a health professional.

## For developers

The strap's protocol was worked out from the Zepp app by static analysis only, written up as specs in [`docs/protocol/`](docs/protocol), and every step checked on a real strap. The code is clean-room and uses no Gadgetbridge (AGPL) code. It was written with AI assistance. Pull requests go to this fork.

```bash
./gradlew :protocol:test :app:testDebugUnitTest :app:assembleDebug
```

You need JDK 21 and the Android SDK. `protocol/` is pure Kotlin (auth, encryption, sync and parsers) with a simulated strap for tests. `app/` is the Android app in Jetpack Compose. The design system is in [`docs/design/v2/`](docs/design/v2).

To try it without a strap, build a demo copy that installs beside the real app and fill it with three weeks of sample data:

```bash
./gradlew :app:installDebug -PdemoApp
```

```bash
adb shell am start -n io.github.bberka.unstrap.demo/org.openstrap.app.MainActivity --ez demo_data true
```

Pushing a `vX.Y.Z` tag runs the release workflow in CI ([`android.yml`](.github/workflows/android.yml)), which needs the signing secrets.

## License

[MIT](LICENSE-MIT) or [Apache-2.0](LICENSE-APACHE), your choice. Fonts are under the SIL OFL 1.1 ([licenses/](licenses)). unstrap is not affiliated with Zepp Health or Amazfit.
