# ReVideos 1.9

This update keeps the existing editor/player baseline and adds or adjusts:
- A visible `Save / Export` entry point for exporting selected storyboard slides.
- Original-codec stream-copy export remains the available export mode; it does not re-encode.
- Explicit two-tap range selection: arm `Range Select`, tap the first slide, then tap the last slide.
- Normal storyboard slides are selected or unselected with a single quick tap; long-press is not required.
- Three thumbnail workers continue processing three balanced storyboard partitions concurrently.
- A wider/taller yellow scrollbar thumb better matches the supplied reference.
- The two compact control columns remain beside the player, including `Video Info`.

Important export limitations:
- Stream-copy export is limited to selected pieces from one source video and to formats supported by Android's MP4 muxer.
- Since the codec is not changed, cut starts may snap back to the preceding keyframe. Frame-accurate arbitrary cuts require re-encoding and are not provided by this path.
- The re-encode export mode is not implemented.

Build configuration: Java 17, Kotlin JVM target 17, and GitHub Actions for all branches with manual dispatch.

Build and on-device verification are still required; this environment does not have the Android SDK/Gradle distribution or network access to run the Android build.


## Version 1.9 storyboard update
- Adds a dedicated always-visible yellow scrollbar and rounded draggable handle at the right edge of the storyboard.
- The handle tracks the actual scroll range and viewport; dragging it scrolls the storyboard and tapping the track jumps to the corresponding position.
- Storyboard thumbnails fill each equal-sized tile with center-crop, preserving image proportions without blank bands.
- Build and device verification remain required.


## Version 1.10 selection update
- Adds an explicit Group Select mode. Tap the control to enable/disable multi-slide selection; tap slides to add/remove them.
- Long-press Group Select to activate the existing two-tap range-selection behavior.
- Inverse Selected toggles every real slide visible under the current storyboard filter and leaves filtered-out selections unchanged.
- Select All, Inverse Selected and Unselect All exit active group/range modes.


## Version 1.11 player and storyboard update
- Adds a small pink FIRST badge to the first remaining slide of each source video.
- Makes slide number/time overlays compact and translucent, sized to their text.
- Moves compact playback controls below the video frame and removes the large overlay controller.
- Vertical swipe on the left half adjusts screen brightness; vertical swipe on the right half adjusts media volume; tap toggles playback.


## Version 1.12 player controls
- Left-half vertical swipe changes video-only brightness using an overlay; Android screen brightness is not changed.
- Right-half vertical swipe changes the active ExoPlayer volume; Android device/media volume is not changed.
- Swipe up increases and swipe down decreases the relevant player setting. Tap toggles playback.
- The pink FIRST badge and compact per-label overlays are retained.


## Version 1.13 source corrections
- Removed in-app Share and Open With controls while retaining external video intake.
- Made each storyboard Play glyph launch its source video at the segment start; tapping elsewhere on the tile retains selection behavior.
- Auto Tag metadata writing, subtitle muxing and true re-encode are still not implemented.
- Android build and device verification remain required.


## Version 1.15 storyboard sizing correction
- Storyboard tile height is now measured from the exact width assigned to each grid cell, using a consistent 0.68 height/width ratio.
- Supports dynamic column changes from 1 to 15 without relying on stale screen-width calculations.
- `CENTER_CROP` remains in place so thumbnail images fill their cells.
- Source change only; build and device verification are still required.
