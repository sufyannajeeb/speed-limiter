# Speed Alert

Android app that measures your speed with GPS and plays an alert sound when
you reach a configurable speed limit. It keeps tracking in the background via
a foreground service, including with the screen off or the app closed.

## Features

- Live GPS speedometer in km/h with accuracy indicator
- Configurable alert speed limit (5–300 km/h) from the in-app settings menu
- Alert audio: bundled `pari_4ePAuRkc.mp3` by default, or pick any audio file
  on the phone with the system file picker
- Plays on the alarm audio channel so the alert is heard on silent mode
- Optional vibration on alert
- Repeating alerts while you stay over the limit (every 5–60 s, or off for a
  single alert per crossing)
- Background tracking with an ongoing notification showing live speed
- High-priority heads-up banner notification while over the limit, shown even
  when the app is closed
- Full-screen red **OVERSPEED** warning drawn over other apps while you are
  over the limit (can be turned off in settings), with a Dismiss button
- Alert re-arms only after you drop below the limit (with hysteresis) so the
  first alert is not triggered repeatedly at the boundary

## Build

```powershell
.\gradlew.bat assembleDebug
```

APK output: `app\build\outputs\apk\debug\app-debug.apk`

Install on a connected device:

```powershell
adb install -r app\build\outputs\apk\debug\app-debug.apk
```

## Usage

1. Open **Speed Alert** and tap **Start tracking**.
2. Grant location permission (and notification permission on Android 13+).
3. Tap **Edit** (or the gear icon) to change the speed limit, alert repeat
   interval and audio file.
4. The speed is measured from GPS; when it reaches the limit the alert plays.
   Choose **Repeat while over limit** to keep alerting every 5–60 seconds while
   you remain over the limit; turn it off for a single alert per crossing.
5. A heads-up banner notification appears while you are over the limit, even
   when the app is in the background or closed.
6. When you go over the limit, a full-screen red **OVERSPEED** warning appears
   on top of whatever app is open. It hides automatically when you slow down, or
   tap **Dismiss** to hide it until the alert repeats (or until you next go over
   the limit if repeating is off).
7. The ongoing notification keeps the service alive in the background; use
   **Stop** there or in the app to end tracking.

## Notes

- The full-screen warning needs the **Display over other apps** permission,
  which Android grants separately. Use the menu item **Display over other apps**
  to enable it; the app also prompts for it when you start tracking.
- GPS must be enabled; the app shows a prompt if location is turned off.
- Location accuracy is best outdoors with a clear sky view.
- Some phones aggressively kill background apps. If tracking stops on its own,
  use the menu item **Battery optimization** and allow the app to run without
  restrictions (also allow "unrestricted" background usage in app settings).
- Custom audio files are accessed through Android's Storage Access Framework,
  so no storage permission is required.
# speed-limiter
