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

## Try the capability probes

### Mock point

Enable Android Developer options and select **GeoFenceLab** as the mock location app. Grant precise location if you want to use **Check fused fix**. In **Mock point**, enter a synthetic point and tap **Inject mock point**. **Check fused fix** reports whether the fused provider returned a mock or non-mock fix. Use **Stop mock mode** to end early. The probe also attempts cleanup after 30 seconds or when the activity goes into the background.

A mock point can affect other apps that use fused location. If Stop cannot clear mock mode, retry it. If the app is interrupted and cannot finish cleanup, deselect GeoFenceLab in Developer options and verify normal location before relying on it.

### Optional notification metadata

Open Android notification access from the app, enable the GeoFenceLab listener and return to the app. Enter the target app's exact package name, then tap **Start notification observation**. Generate a notification from the selected app. GeoFenceLab records the package, event type, session-local ID and timestamps. Notification titles and text are excluded.

Use **Stop notification observation** to end capture. It also ends at 100 events, after 10 minutes, or on listener disconnection. Revoking notification access does not affect fence registration or the mock point probe.
