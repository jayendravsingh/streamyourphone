# StreamYourPhone

Android app that mirrors or casts your phone screen onto an Android Auto display, with view-only Android Auto Action Strip controls and voice commands.

## Features
- **Mirror mode (`FULL_MIRROR`)**: Captures the full phone display using `MediaProjection` (`MediaProjectionConfig.createConfigForDefaultDisplay()` on Android 14+).
- **Cast mode (`APP_CAST`)**: Uses Android 14+'s user-choice capture dialog (`MediaProjectionConfig.createConfigForUserChoice()`) so you can cast a single app to the car display. Falls back to full-display capture on Android 13 and below.
- **GPU Scaling & Rotation**: OpenGL ES 2.0 `FrameRenderer` (`SurfaceTexture` + `EGL14`) with **Fit** (letterboxed) / **Fill** (center-crop) scaling and 90° clockwise rotation.
- **Android Auto Touch Controls (View-Only)**: Action Strip buttons on the car screen for **Start/Stop**, **Mirror/Cast mode**, **Rotate 90°**, **Voice command (Mic)**, and **Fit/Fill** (`MapActionStrip` on Car API 2+). No `AccessibilityService` required.
- **Voice Commands**:
  - In-app `SpeechRecognizer` via the Mic button on phone or car screen.
  - Supported phrases: *"start mirroring"*, *"start casting"*, *"stop"*, *"rotate"*, *"fit screen"*, *"fill screen"*, *"switch mode"*.
  - Google Assistant App Actions / shortcuts (`res/xml/shortcuts.xml`) with deep links `streamyourphone://command/<feature>`.

## Project Structure
- `app/src/main/java/com/streamyourphone/capture/` — `CaptureMode`, `ScaleMode`, `StreamState`, `StreamStateRepository`, `ViewportTransform`, `FrameRenderer`, `MirrorCaptureService`
- `app/src/main/java/com/streamyourphone/car/` — `StreamCarAppService`, `StreamSession`, `MirrorScreen`, `MirrorSurfaceCallback`
- `app/src/main/java/com/streamyourphone/control/` — `VoiceCommandHandler`, `VoiceCommandRunner`
- `app/src/main/java/com/streamyourphone/ui/` — `MainActivity`
- `app/src/test/` — JUnit unit tests for viewport math, voice command parsing, and state transitions

## Local Setup & Building

This project requires:
1. **JDK 17 or 21** (OpenJDK 25 is too new for current AGP versions).
2. **Android Studio** or **Android SDK Command-line Tools** with:
   - `platforms;android-35`
   - `build-tools;35.0.0`
   - `platform-tools` (`adb`)
   - `extras;google;auto` (Desktop Head Unit / DHU)

Once installed, open this folder in Android Studio (it will generate/fetch `gradlew` or sync Gradle 8.11.1 automatically), or run:

```bash
export JAVA_HOME=/path/to/jdk-17
export ANDROID_HOME=~/Library/Android/sdk
gradle wrapper --gradle-version 8.11.1
./gradlew testDebugUnitTest assembleDebug
```

## Testing on Desktop Head Unit (DHU)
1. Enable **Developer Options** and **USB Debugging** on your Android phone.
2. Install the debug APK: `adb install -r app/build/outputs/apk/debug/app-debug.apk`.
3. On your phone, open **Settings → Apps → Android Auto**, tap **Version** 10 times to unlock Developer Mode, open the `⋮` menu → **Developer settings**, enable **Unknown sources**, and start the **Head unit server**.
4. On your Mac:
   ```bash
   adb forward tcp:5277 tcp:5277
   ~/Library/Android/sdk/extras/google/auto/desktop-head-unit
   ```
5. Open **StreamYourPhone** on the DHU and tap **Start** (approve the `MediaProjection` prompt on your phone).

## Important Platform Notes
- **Google Play Policy**: Android Auto prohibits arbitrary screen mirroring/video apps for driver distraction reasons; this app is intended for personal/sideloaded DHU and parked/passenger experimentation.
- **Navigation vs. Weather Category**: Currently registered as `CATEGORY_NAVIGATION` for broad Car API 1+ compatibility. To keep Google Maps active alongside it on newer head units (Car API 7+), switch the manifest category to `androidx.car.app.category.WEATHER`, replace `NAVIGATION_TEMPLATES` with `MAP_TEMPLATES`, and swap `NavigationTemplate` for `MapWithContentTemplate`.
- **Android 14+ Consent**: `MediaProjection` tokens cannot be reused across sessions; Android prompts for approval each time a new stream starts.
- **DRM Content**: Apps marked `FLAG_SECURE` (e.g., streaming video and banking apps) render black frames by OS design.
