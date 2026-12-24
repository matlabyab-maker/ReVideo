# ReVideo

ReVideo is an Android video-editor prototype.

## Current implementation
- Import multiple video files.
- Preview the selected video with play/pause, seek, restart, and next-video controls.
- Generate a selectable storyboard of video frames.
- Import and play an audio track.
- Load and display SRT subtitles.
- Show basic video metadata.

## Not implemented yet
- Export/rendering.
- Actual destructive clip/frame editing and timeline editing.
- Multi-track timeline editing.
- On-video text and visual effects (noise, blur, sharpen, color/light).
- Crop, resize, aspect-ratio conversion, and merge/join.
- Undo/redo and playback-speed controls.
- FFmpeg-based processing.

The visible controls for these items are currently placeholders; they do not perform the advertised editing operations.

## Build
The repository currently does not contain Gradle Wrapper files. GitHub Actions provisions Gradle 8.9 and builds Debug and Release APKs from the repository root. Both APK variants are signed for testing; the Release APK uses the Android debug signing key and is not suitable for Play Store publication. The launcher Activity is declared by its fully qualified Java class name to avoid a package-resolution crash.

Open the project with Android Studio, or run `gradle assembleDebug` in an environment with Gradle 8.9 and the Android SDK installed.
