# Liftr

An Android app that turns your phone camera into a barbell-tracking coach. Uses on-device computer vision (MediaPipe Pose) to count reps, measure bar velocity, score rep quality, and flag form issues after each set — no wearables or sensors required.

## Features

- **Rep counting and phase detection** per exercise, on recorded video or (optionally) live while recording
- **Supported exercises:** back squat, front squat, air squat, bench press, deadlift, clean, snatch, vertical jump, loaded jump, approach jump
- **Velocity-Based Training (VBT):** bar velocity, power, velocity zones and velocity-loss tracking; jump height and flight-time metrics for the jumps
- **Video and slow-mo:** record in the app (including high frame rates) or import a video or slow-motion clip; analysis runs in a background service
- **Plate tracking:** follows the plate on side-view barbell lifts where it hides the joints
- **Per-rep quality scoring and form feedback:** form issues come from the post-set analysis, not from live coaching
- **Annotated video** with the pose overlay and bar path, plus bar-path visualization and replay
- **English and Italian**, on screen and in the **voice cues**, a **rest timer** and a **tempo training mode**
- **Manual logging** of sets, and **export** of your data
- **Offline-first:** all vision processing runs on-device; no video leaves your phone
- **Analytics:** volume, tonnage, estimated 1RM, velocity trends, quality score history

## Tech stack

- **Kotlin** + **Jetpack Compose**
- **CameraX** + **MediaPipe Pose Landmarker** for vision
- **Hilt** for dependency injection
- **Room** for local persistence
- **DataStore** for preferences
- **MPAndroidChart** for analytics visualization
- Clean Architecture: `:domain` module (pure Kotlin JVM, no Android) → `data/` + `vision/` → `ui/` in `:app`

## Build

Requires Android Studio Meerkat or newer (the project uses Android Gradle Plugin 8.9) with JDK 17.

```bash
./gradlew assembleDebug            # Build debug APK
./gradlew installDebug             # Install on connected device
./gradlew :domain:test testDebugUnitTest  # Run unit tests (domain + app)
./gradlew jacocoTestReport         # Coverage report
```

### Release signing

Release builds are signed with the Play upload key. Copy `keystore.properties.example`
to `keystore.properties` (gitignored) and fill it in, or set `LIFTR_KEYSTORE_FILE`,
`LIFTR_KEYSTORE_PASSWORD`, `LIFTR_KEY_ALIAS` and `LIFTR_KEY_PASSWORD`. Then:

```bash
./gradlew bundleRelease            # Signed AAB for Google Play
```

Without either, release builds are produced unsigned.

### Project layout

- `:domain`: pure Kotlin/JVM (no Android imports): exercise strategies, rep analysis, calculators, validation, use cases and repository interfaces.
- `:app`: Android code under `app/src/main/java/com/liftr/`: `data/` (Room, DataStore), `vision/` (CameraX, MediaPipe, video decode and recording), `service/` (video analysis), `ui/` (Compose), `di/` (Hilt).

Run `./gradlew :domain:test` for the fast domain tests and `./gradlew :domain:test testDebugUnitTest` for domain plus app unit tests. `scripts/check.sh` runs the full gate (tests, lint, detekt, coverage verification, debug and release builds); run it before opening a pull request.

## License

Liftr is licensed under the **GNU Affero General Public License v3.0** (AGPL-3.0).

See [`LICENSE`](./LICENSE) for the full text.

**TL;DR:**
- You are free to use, study, modify, and redistribute this software.
- Any modified version — including one offered as a network service — must also be released under AGPL-3.0, with complete source code made available to its users.
- This repository is **open source**, not public domain: the copyleft terms are enforceable.

### Commercial licensing

If you want to use Liftr (or derivative works) in a closed-source product, internal deployment, or any context where AGPL-3.0 obligations are not acceptable, a **commercial license** is available.

Contact: **luca.bonura@gmail.com**

### Contributing

Contributions are welcome. Please read [`CONTRIBUTING.md`](./CONTRIBUTING.md) before opening a pull request — in particular, all commits must be signed off under the Developer Certificate of Origin (`git commit -s`).

---

Copyright © 2025–2026 Luca Bonura. All rights reserved under AGPL-3.0.
