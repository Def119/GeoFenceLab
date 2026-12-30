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

## Recorder session storage

The recorder checks precise and background location, the system location switch and Google Play services before starting. A trial interrupted by process loss is marked interrupted when the app next opens. Tap **Stop trial** to retry fence cleanup before starting another trial.

Room keeps completed trials and their callback batches for 30 days. The same retention period applies to notification observations. Expiry runs when the recorder opens or starts a trial and leaves open trials available for cleanup. Timestamps distinguish wall time from elapsed time since boot.

## Edit and import fences

Use **Fence editor** to place a circle on the offline coordinate grid or enter its latitude and longitude directly. Edit its radius, transitions, initial triggers, dwell, expiry and requested responsiveness. Save a named preset in Room or import a UTF-8 JSON file through Android's file picker. A successful import replaces the current draft. The app snapshots the settings when you register so later preset edits leave the trial evidence intact.

The coordinate grid works offline and shows relative positions and radius. It has no street or terrain imagery. The three-fence fixture remains available for the physical feasibility trial.

Preset version 1 accepts up to 100 fences with unique labels and a file size up to 64 KiB. Each fence requires a label, latitude and longitude. The transition masks use Enter = 1, Exit = 2 and Dwell = 4. An initial-trigger mask of 0 disables initial triggers.

~~~json
{
  "version": 1,
  "fences": [
    {
      "label": "Synthetic fixture",
      "latitude": 0.02,
      "longitude": -0.02,
      "radiusMeters": 150,
      "transitions": 7,
      "initialTriggers": 0,
      "dwellSeconds": 60,
      "expiryMinutes": 30,
      "responsivenessSeconds": 30
    }
  ]
}
~~~

## Record location during a trial

After registering fences, choose **Start passive recording** or **Start high accuracy recording** from the visible trial screen. Passive recording receives fixes that are already being generated. High accuracy requests updates at a two-second interval and can consume more battery. Android can deliver fixes at different intervals, so the trial shows the observed interval, fix count, and latest horizontal accuracy.

The location foreground service can keep saving fixes to Room when the screen is off. Allow recording notifications to use **Stop trial** from the notification, or stop from inside the app. Stop ends location collection, saves pending fixes and removes the trial's fences. If Android interrupts the app, reopen it to review the saved fixes and stop the interrupted trial. Recording does not restart automatically.

## Observe notifications during a trial

With a trial active, grant Android notification access, choose a launchable app or enter an exact package name, then tap **Observe for this trial**. Capture starts only after this opt-in. Trial Stop, permission revocation, or listener disconnection ends coverage. If the app process is interrupted, coverage shows that its end time is unknown and requires a fresh opt-in.

Open **Logs** and choose **Fences**, **Fixes**, or **Notifications** to review the latest trial. The history timeline also supports source filters. Notification entries include package, event type, session-local identity and timestamps. The app drops unrelated packages before reading notification identity. A notification entry does not establish that the target received a geofence callback. Fence registration and location recording remain available without notification access.

## Review a stopped trial

Tap the floating **History** button and select a stopped trial. The offline map shows fence circles, a sampled location trail and markers for the current page of events. Select a timeline row to see its details and highlight its location or associated fence. Tap a map marker to focus its timeline row. Events are ordered by receipt or observation time. The callback totals count raw batches, so one callback naming two fences counts as one batch. Notifications and fixes have separate totals.

Use **Delete trial** and confirm to remove the saved trial, locations, fence evidence and trial notification metadata. Open trials must be stopped before they can be deleted. Standalone notification observations and saved fence presets are kept.


The recorder has five tabs. Use **Trial** for the three-fence fixture and recording controls, **Fences** for the editor and presets, **Mock** for a single injected point, **Alerts** for notification capture, and **Logs** for current trial evidence. Event rows show time and seconds from trial start when available. Tap **!** to see exact millisecond timing.
