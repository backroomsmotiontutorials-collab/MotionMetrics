# Motion Metrics (Meta Quest 3)

**Status: source only. It has not been built as an APK or run on a headset.**

## Get the APK

1. Create a GitHub repository and upload this folder's contents, including `.github/workflows/build.yml`.
2. Open the **Actions** tab, then the **Build APK** run.
3. When it passes, download `MotionMetrics-debug-apk` and unzip it to get `app-debug.apk`.

Or open the folder in Android Studio (JDK 17) and run `./gradlew :app:assembleDebug`.
The output is `app/build/outputs/apk/debug/app-debug.apk`.

## Install

Turn on developer mode for the headset, connect it to a computer, then:

    adb install -r app-debug.apk
    adb shell pm grant com.motionmetrics android.permission.READ_LOGS

Find the app under Unknown Sources in the headset's app library.

## Overlay feasibility

| Approach | Result |
|---|---|
| Third-party overlay drawn over immersive VR apps | No supported public route found. Not implemented. |
| `SYSTEM_ALERT_WINDOW` | Not used. It is not a VR overlay. |
| Separate 2D HUD window | Implemented. Moved and resized by Horizon OS. Not drawn over VR games. |
| Meta's OVR Metrics Tool persistent overlay | Works through Meta's own service. The app can only open the tool. |
| Background recording while a game runs | Implemented with a foreground service. Untested on Quest. |

Because the HUD is an ordinary window, the system decides its position and whether it is remembered.
Opacity applies to the HUD's contents, not to the window itself.

## Where readings come from

| Class | Metrics |
|---|---|
| Standard Android | RAM, battery level and temperature, panel refresh rate, uptime |
| Quest VR runtime log (needs the adb grant) | FPS, CPU and GPU usage, clocks, app GPU time |
| Often blocked for apps (shown as N/A) | CPU and GPU temperature, `/proc/stat`, sysfs clocks and load |

The log format is not a stable API, so an OS update can break it. Whether Horizon OS lets an app
keep reading it in the background needs testing on the headset.

## Not included

- Free-form graph placement (graphs reorder in a list).
- Pinch zoom (buttons instead).
- Start at headset boot.
- Saved history across app restarts (benchmarks and settings are saved).
