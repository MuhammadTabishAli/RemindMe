# RemindMe2

Voice-first smart reminder app for Android. Speak in Urdu, Roman Urdu, or English and RemindMe2 uses Gemini AI to extract clean tasks with priorities, categories, and exact reminder times -- delivered as silent vibrating notifications.

## Features

- **Voice-first task creation** -- tap the mic and speak naturally; Gemini AI parses your words into structured reminders
- **Multilingual** -- understands Urdu, Roman Urdu, mixed Urdu-English, and broken English
- **Silent vibrating reminders** -- discreet vibration-only alerts at the exact scheduled time
- **Snooze & complete from notification** -- Done, +10 min, +1 hour buttons right on the notification
- **Recurring reminders** -- daily and weekly repeat schedules
- **Morning summary** -- daily notification listing your pending tasks
- **Manual task entry** -- type tasks or use the full form editor
- **Survives reboot** -- reminders are rescheduled after device restart
- **Cloud sync** -- tasks stored in Firebase Firestore, synced across devices
- **Google Sign-In** -- secure authentication via Firebase Auth

## Tech Stack

- Kotlin + Jetpack Compose (Material 3)
- Firebase: Firestore, Auth, App Check, Firebase AI (Gemini)
- Gradle 9.3.1, AGP 9.1.1, Kotlin 2.4.21
- Min SDK 24 (Android 7.0), Target SDK 36

## Building

### Prerequisites

- JDK 21
- Android SDK with API 36 installed

### Build debug APK

```bash
# Generate a debug keystore (one-time)
keytool -genkeypair -alias androiddebugkey -keypass android \
  -keystore debug.keystore -storepass android \
  -dname "CN=Android Debug,O=Android,C=US" -keyalg RSA -keysize 2048 -validity 10000

# Copy the env template
cp .env.example .env

# Build
./gradlew assembleDebug
```

The APK is generated at `app/build/outputs/apk/debug/app-debug.apk`.

### Gemini API key (optional)

The app uses Gemini AI for voice task parsing. You can:
1. Paste your own Gemini API key in the app's Settings screen (saved on-device)
2. Or set `GEMINI_API_KEY=your_key` in `.env` before building

## Download & Install

### From GitHub Releases (recommended)

1. Go to the [Releases page](../../releases)
2. Download the latest `RemindMe2-vX.X.X.apk`
3. On your Android phone, open the downloaded APK
4. If prompted, go to **Settings > Install unknown apps** and allow your browser
5. Tap **Install**

### From GitHub Actions

1. Go to the [Actions tab](../../actions)
2. Click the latest successful "Build APK" run
3. Download the **RemindMe2-debug** artifact (ZIP containing the APK)
4. Extract and install the APK on your phone

## Permissions

- **Microphone** -- voice recording for task creation
- **Notifications** -- silent vibrating reminder alerts (Android 13+)
- **Exact alarms** -- precise reminder scheduling (Android 12+)
- **Internet** -- Firebase sync and Gemini AI
- **Boot completed** -- reschedule reminders after device restart

## License

All rights reserved.
