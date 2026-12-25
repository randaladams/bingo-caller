# Bingo Caller

An Android app that calls 75-ball bingo numbers out loud and keeps track of them.

**[Download the latest APK](https://github.com/randaladams/bingo-caller/releases/latest/download/bingo-caller.apk)** (Android 8 or newer)

- **Start / Stop:** calls a random number at your chosen interval. Stop keeps the numbers called so far.
- **Bingo!:** pauses the game and shows every called number. Confirm the bingo, or continue; calling resumes after 3 seconds.
- **Settings:** 5 to 30 seconds between numbers (when a number is said twice, there is a 3 second pause between the two), voice (woman, man, robot or animals), voice speed, say each number twice, keep the screen on.

Speech comes from the phone's own text-to-speech engine. "Speech Services by Google" gives the best choice of voices.

## Building

Every push to `main` runs the tests, tries the app on an emulator and publishes a new release. To build it yourself, run `gradle assembleRelease` with JDK 17 and the Android SDK.

Fonts: Abril Fatface and Jost, under the SIL Open Font License (see `licenses/`).
