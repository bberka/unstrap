<h1 align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/assets/logo-dark.png">
    <img src="docs/assets/logo-light.png" alt="unstrap" height="56">
  </picture>
</h1>

<p align="center">
  <a href="https://ko-fi.com/sayed0am"><img src="https://ko-fi.com/img/githubbutton_sm.svg" alt="Support unstrap on Ko-fi" height="32"></a>
</p>

**Answers, not dashboards.**

Wake up to how recovered you are. Train when your body is ready. Wind down when it's time.

unstrap is a calm Android app for the **Amazfit Helio Strap**. Other apps hand you dashboards to read. unstrap tells you how you slept, how ready you are and what your day needs, in plain words. It replaces the Zepp app, syncs your sleep, heart rate, HRV, SpO₂, stress and workouts, and keeps everything on your phone.

<p align="center">
  <img src="docs/screenshots/in-hand.jpg" width="100%" alt="A hand holding a phone with unstrap open: Recovery 81, slept 7 h 57, recovered enough for your usual training">
</p>

<p align="center">
  <img src="docs/screenshots/today.png" width="19%" alt="Today in the morning: Recovery 81, and how your body looks against your normal">
  <img src="docs/screenshots/evening.png" width="19%" alt="Today in the evening: the day in one line, Energy, steps and heart rate">
  <img src="docs/screenshots/recovery-detail.png" width="19%" alt="Recovery: the score, its last seven days and what drove it">
  <img src="docs/screenshots/sleep.png" width="19%" alt="Sleep: last night's stages and night vitals">
  <img src="docs/screenshots/workout-live.png" width="19%" alt="During a run: the pace in dots, splits, and 156 bpm in zone 4">
</p>

<sub>All pictures use sample data, not a real person's readings.</sub>

## What it feels like

Most health apps hand you a wall of numbers. unstrap tries to answer one question at a time, in plain words.

- **Today changes with your day.** The app has moments: waking up, midday, your usual workout time, after a workout, evening and night. Each one leads with what matters then. In the morning it's how you slept and how recovered you are. Before your usual run it's whether you're ready for effort. In the evening it's the day in one sentence and when to head to bed.
- **Sentences first, numbers second.** "Recovered enough for your usual training" comes before the 81. Every number is compared with your own normal, not a stranger's.
- **Calm by design.** Dark screens, soft light instead of charts where it can, one colour per metric and no nagging. Light that rises in a card is a level, like Energy filling up.
- **One tap to the why.** Every card opens a page with the reasoning, the last week, and what moved the number.

<p align="center">
  <img src="docs/screenshots/cards.jpg" width="49%" alt="Your body, in plain words: the Recovery, Sleep and Heart rate cards above an open hand">
  <img src="docs/screenshots/layers.jpg" width="49%" alt="Today, layer by layer: its cards lifted off the phone">
</p>

## Features

**Recovery and body**

- **Recovery** each morning from HRV, resting heart rate and sleep, with what drove it
- **Energy** through the day: sleep fills it, effort and stress drain it
- **Body signals** against your own normal: resting heart rate, HRV, blood oxygen, skin temperature, breathing rate and stress
- **Day, week, month and year** for each of them
- **Habit Age**, an estimate of how your habits are ageing you, and what moves it
- **Weight**, with its own page, a trend and a card on Today

**Sleep**

- Stages, sleep score, night vitals, regularity and sleep balance
- Hours asleep over the week, against your goal
- Naps, found on their own
- Change when you fell asleep and woke up, or delete a night, with undo

**Activity**

- Steps, active minutes, Heart points and distance
- Active calories, split into workouts, walking and everyday moving
- Load against your usual, time to recover and VO2 max
- Goals, bests, badges and a weekly recap

**Workouts**

- Start from the phone, a widget, an app icon shortcut or the quick settings tile, in dozens of sports
- Live heart rate with your zone, your time in it and a line of the session
- A buzz on the strap when you leave your target zone
- Runs, walks and rides with GPS, pace, splits and a map, and routes you can follow on roads and share as GPX
- Strength with sets, rest and a log, and intervals with presets or your own
- Workouts the strap finds on its own, to look at before you save
- Name, trim or delete a workout, and share it as a picture

**On the strap**

- Buzzes for calls, with their own length and pattern
- Buzzes for notifications, with a pattern for each app or only the apps you pick
- Quiet hours, alarms, a bedtime buzz and a move reminder
- Health alerts for high or low heart rate, high stress, low blood oxygen and irregular rhythm
- Share your heart rate with gym machines and other apps
- Find strap, restart, firmware updates and an off-body reminder

**Your phone**

- Today follows your day, and you choose its cards
- Five home screen widgets, each in three sizes
- Background sync about every 6 hours
- Foldables and tablets: two columns, with details opening beside the list
- English, Spanish and Simplified Chinese, kilometres or miles, and plain numbers if you don't like the dots

**Your data**

- Health Connect both ways: copy your days out, bring them back, and read your weight
- Automatic backups to a folder you choose, and CSV export and import
- Updates from inside the app

I use it every day with one strap on one Android 16 phone. Other phones and firmware are untested, so reports are welcome. Something not right? **You → Diagnostics → copy** captures a log to attach to an issue.

## Install

Download the APK from the [latest release](https://github.com/sayed0am/unstrap/releases/latest) and open it on your phone (Android 11 or newer). After that, unstrap tells you when a new version is out, shows what changed, and installs it from **You → Updates**. Updates keep your data.

If Play Protect blocks the install, it is because unstrap asks for notification access, which it uses to buzz the strap. Installing it with [Obtainium](https://github.com/ImranR98/Obtainium) instead of from the browser may avoid the block.

If it is still blocked, turn Play Protect off just for the install:

1. Open the **Google Play Store**, tap your profile icon, then **Play Protect**, then the gear icon.
2. Turn off **Scan apps with Play Protect**.
3. Install unstrap.
4. **Turn Scan apps with Play Protect back on right away.** It checks all your other apps too.

To pair, you need your strap's auth key:

1. **Link the strap in the Zepp app once**, with an email and password account. (Google or Apple sign-in won't work inside unstrap, but you can add an email to your Zepp account.)
2. **Put the strap on its charger** near the phone and force-stop Zepp. Don't unlink the strap in Zepp, because that wipes the key.
3. In unstrap, go to **You → your strap → Sign in with Zepp**, check the strap it finds, and tap **Pair this strap**.

Can't add an email? Get the key on a computer with the [Gadgetbridge guide](https://gadgetbridge.org/basics/pairing/huami-xiaomi-server/#on-a-computer), then tap **Enter it yourself**. Treat the key like a password.

## Privacy

No cloud for your health data, no analytics, no trackers. Weight is read from Health Connect only if you turn that on, and stays on the phone. unstrap only goes online when you ask it to (to sign in with Zepp, to check for firmware, or to load map tiles for a GPS workout), and once a day to ask GitHub whether a new unstrap is out, which you can turn off. [privacy.md](docs/privacy.md) lists every request and every permission, and why.

## Good to know

- **The first pairing still needs Zepp.** The strap only accepts a first pairing Zepp's server has signed. After that, everything is local.
- **Scores won't match Zepp's.** unstrap uses its own model, written out in plain words in [calculations.md](docs/algorithms/calculations.md), with the research behind it in [evidence-review.md](docs/algorithms/evidence-review.md). Recovery needs about a week of nights before it shows a score, and settles over four weeks.
- **Android only.**
- **Not a medical device.** The scores are estimates for personal insight, not medical advice. If you're worried about a reading, talk to a health professional.

## For developers

The strap's protocol was worked out from the Zepp app by static analysis, then tried on a real strap. [protocol.md](docs/protocol.md) explains it and says which parts have been seen working. The code is clean-room and uses no Gadgetbridge (AGPL) code. It was written with AI assistance.

```bash
./gradlew :protocol:test :app:testDebugUnitTest :app:assembleDebug
```

You need JDK 21 and the Android SDK. `protocol/` is pure Kotlin (auth, encryption, sync and parsers) with a simulated strap for tests. `app/` is the Android app in Jetpack Compose. The design rules are in [`docs/design/halo/`](docs/design/halo).

To try it without a strap, build a demo copy that installs beside the real app and fill it with three weeks of sample data:

```bash
./gradlew :app:installDebug -PdemoApp
```

```bash
adb shell am start -n org.openstrap.app.demo/org.openstrap.app.MainActivity --ez demo_data true
```

Pushing a `vX.Y.Z` tag publishes a signed release through CI ([`android.yml`](.github/workflows/android.yml)). [releasing.md](docs/releasing.md) has the steps.

## License

[MIT](LICENSE-MIT) or [Apache-2.0](LICENSE-APACHE), your choice. Fonts are under the SIL OFL 1.1 ([licenses/](licenses)). unstrap is not affiliated with Zepp Health or Amazfit.
