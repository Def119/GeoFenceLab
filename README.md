# GeoFenceLab

GeoFenceLab is a standalone Android project for geofencing experiments. The current prototype registers and observes a three-fence trial.

## Build

Install JDK 17 and Android SDK Platform 37 with Build Tools 37.0.0. Set `JAVA_HOME` to the JDK and `ANDROID_HOME` to the Android SDK. In Android Studio, open this repository and select JDK 17 for Gradle. The wrapper pins Gradle 9.4.1. The build pins Android Gradle Plugin 9.2.1 and the Kotlin Compose compiler plugin 2.2.10.

The app declares Android API 24 as its minimum and targets API 36. Use a device or emulator at API 24 or higher for the launch smoke test.

From the repository root on Windows:

~~~powershell
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug
.\gradlew.bat :app:connectedDebugAndroidTest
~~~

Use `./gradlew` on macOS or Linux. The connected test requires an unlocked, ADB-authorized Android device or a running emulator. The debug APK is generated at `app/build/outputs/apk/debug/app-debug.apk`.

## Run a three-fence trial

1. Use an Android device with Google Play services and location turned on. Grant precise location first, then background location.
2. Enter the coordinates for fence A and tap **Register three fences**. The app places B and C about 600 m and 1,200 m east of A. Each fence has a 150 m radius, a 60 s dwell threshold and a 30 min registration expiry. Initial triggers are disabled.
3. Check each registration result before entering the test area. Leave and reopen the app to review the latest trial and its callback batches. A callback can list multiple fences or have no triggering location.
4. Tap **Stop trial** after the observation window. If removal fails, check the reported result and retry. The latest trial remains available after Stop.

Registration results and callback timestamps are saved in an app-private Room database. The prototype displays the latest trial.
