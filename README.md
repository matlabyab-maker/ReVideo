# ReVideo 1.0

Initial rebuild of ReVideo.

## Included in this stage
- Compact interface based on the supplied reference image.
- Multi-video import through Android document picker.
- Central video playback.
- Play/Pause, Restart, Forward 5 seconds, Back 5 seconds, Next Video.
- Playback speed presets.
- Vertical swipe on the left half of the player adjusts screen brightness.
- Vertical swipe on the right half adjusts media volume.
- Basic video list selector and remove-current-video action.
- Storyboard placeholder grid reserved for later editing stages.

## Build
Open the project in Android Studio with JDK 17, or run:

    gradle assembleDebug

The GitHub Actions workflow builds the debug APK on all branches and supports manual dispatch.

## Java/Kotlin targets
Java source and target compatibility are 17. Kotlin JVM target is 17.
