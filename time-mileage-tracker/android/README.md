# Worklog — Android APK wrapper

A thin native shell that packages the web app (`../index.html`) into a real,
installable Android APK. On top of the plain web version it adds:

- **Greek (or English) voice input** through Android's built-in speech
  recognizer — the mic buttons in the app use it automatically.
- **GPS trip recording** with proper Android location permission prompts.
- **Exports saved to Downloads** (CSV / JSON backup) and a native file picker
  for restoring backups.

`index.html` is copied into the app automatically on every build, so the web
folder stays the single source of truth.

## Building the APK

The Android SDK could not be downloaded in the environment where this project
was generated, so the wrapper has not been compiled yet — expect the usual
first-build friction, but it is deliberately minimal (one activity, zero
third-party dependencies).

### With Android Studio (easiest)

1. Install [Android Studio](https://developer.android.com/studio).
2. **Open** this `android` folder as a project and let it sync (it downloads
   the SDK and Gradle bits it needs on first run).
3. **Build → Build App Bundle(s) / APK(s) → Build APK(s)**.
4. The APK lands in `app/build/outputs/apk/debug/app-debug.apk`. Copy it to
   the phone and open it to install (allow "install from unknown sources").

### From the command line

With the Android SDK installed and `ANDROID_HOME` set:

```sh
./gradlew assembleDebug
```

## Notes

- The debug APK is fine for personal use on your own phone. A Play-Store
  release would need a signing key (`Build → Generate Signed App Bundle`).
- App data lives in the app's WebView storage. Uninstalling the app deletes
  the data — take a JSON backup from the Data tab first.
- Speech recognition uses the phone's Google speech service; Greek works
  offline if the Greek language pack is downloaded in the phone's settings
  (Settings → System → Languages → Speech).
