# آخرین کار — ReVideos 1.7

## تغییرات این نسخه
- ارتفاع هر کاشی استوری‌بورد متناسب با عرض ستون و تعداد ستون‌ها محاسبه می‌شود؛ در تعداد ستون زیاد، کاشی‌ها دیگر با ارتفاع ثابت 92dp به شکل نوارهای بسیار باریک و بلند درنمی‌آیند.
- تصویر بندانگشتی در لایه زیرین حفظ شده و نشانگر Play به‌صورت لایه نیمه‌شفاف روی آن قرار می‌گیرد.
- Video Info اکنون اطلاعات تمام ویدیوهای واردشده را در کارت‌های ستونی و قابل اسکرول نشان می‌دهد.
- اطلاعات قابل نمایش شامل Date، Creators، Tag، Part، Duration، Resolution، Frame rate، Bitrate، Format، File size، Rotation و Location است؛ مواردی که در منبع موجود نباشند با Not available مشخص می‌شوند.
- نسخه برنامه به 1.6 و versionCode به 7 ارتقا یافت.

## موارد نیازمند آزمایش
- نمایش واقعی تصاویر در گوشی با تعداد ستون‌های 6 تا 15.
- خواندن متادیتا از چند نوع فایل و ارائه‌دهنده مختلف؛ همه فایل‌ها Creator، Tag، Date یا Frame rate داخلی ندارند.
- بیلد واقعی اندروید و آزمایش روی دستگاه در این محیط اجرا نشده است؛ Gradle در محیط حاضر نصب نیست.

## محدودیت‌های حفظ‌شده از نسخه قبل
- خروجی بدون تغییر کدک فعلاً برای اسلایدهای یک ویدیوی منبع و قالب‌های پشتیبانی‌شده توسط MP4 Muxer است.
- شروع برش در حالت Stream Copy ممکن است به فریم کلیدی قبلی محدود شود؛ برش کاملاً دقیق فریم‌به‌فریم به رمزگذاری مجدد نیاز دارد.
- خروجی Re-encode هنوز پیاده‌سازی نشده است.


## اصلاح نام‌گذاری خروجی — نسخه 1.7
- پیش از بازشدن پنجره انتخاب محل ذخیره، پنجره ویرایش نام فایل نمایش داده می‌شود.
- فیلد نام فقط نام پایه را نشان می‌دهد؛ پسوند `.mp4` در فیلد قابل ویرایش نیست.
- نام پیشنهادی از نام ورودی (بدون پسوند) به‌علاوه تاریخ با قالب `yyyy-MM-dd` ساخته می‌شود.
- هنگام تأیید ذخیره، برنامه پسوند `.mp4` را خودکار به نام پایه اضافه می‌کند و از پسوند تکراری جلوگیری می‌کند.
- بیلد واقعی Gradle و آزمایش روی دستگاه در این محیط انجام نشده است.

## 2026-12-31 — Version 1.8 source update

Implemented in this source update:
- Added Android VIEW, SEND and SEND_MULTIPLE intent filters for external video opening/sharing, plus incoming URI handling while the app is running or newly launched.
- Added Share and Open With controls for the currently selected slide's source video (or active video).
- Changed storyboard thumbnails to FIT_CENTER and adjusted tile height responsively to prevent the image from being cropped/hidden in dense column layouts.
- Automatically creates up to 120 initial storyboard segments across imported videos and starts the existing three thumbnail workers immediately.
- Added long-press group-toggle selection mode; subsequent taps toggle slides, allowing group selection and group unselection.
- Kept output filename editing extension-free; `.mp4` is appended by the app when saving.

Not implemented / not verified in this update:
- Writing arbitrary user tags into exported MP4 metadata is not supported by the current Android MediaMuxer implementation.
- Subtitle tracks are not muxed by the current stream-copy code (it currently maps video/audio tracks only).
- Re-encode export remains unimplemented; therefore preservation of all audio/subtitle tracks in re-encode is also outstanding.
- No real Gradle build or device test was run in this environment. Storyboard layout should still be verified on-device at 6–15 columns.


## 2026-12-31 — Version 1.9

Implemented in this source update:
- Replaced the fading system scrollbar with a dedicated, always-visible yellow storyboard scrollbar and rounded handle on the right edge.
- The handle size and position follow the RecyclerView's real scroll range and visible extent.
- The handle can be dragged to navigate through storyboard rows; tapping the track jumps toward that position.
- Storyboard thumbnails use center-crop so each image fills its complete equal-sized tile without letterboxing or distortion.
- Version updated to 1.9 / versionCode 10.

Verification:
- Source-level implementation completed.
- A real Android Gradle build and on-device interaction test have not yet been run in this environment.


## 2026-12-31 — Version 1.10

- Added an explicit Group Select control to the storyboard toolbar.
- Tap Group Select to enable/disable multi-slide selection mode; while enabled, tapping slides adds/removes them from the current selection.
- Long-press the Group Select control to retain and activate the existing two-tap Range Select behavior.
- Inverse Selected toggles selection for every real slide currently visible in the storyboard, while leaving filtered-out selections unchanged.
- Select All, Inverse Selected and Unselect All cancel pending range selection and exit group-selection mode.
- Version updated to 1.10 / versionCode 11.
- Android Gradle build and device verification are still required.


## 2026-12-31 — Version 1.11

- Added a small pink FIRST badge at the upper-left corner of the first remaining storyboard piece for each source video. The badge is calculated from the current segment list, so it moves to the next remaining piece after deletion.
- Changed slide number and time labels to compact, corner-sized translucent backgrounds rather than full-width overlays. Selection mark remains a small corner badge.
- Disabled the large built-in Media3 controller overlay and moved compact Back 5s, Play/Pause, Forward 5s and Speed controls into a short strip directly below the player frame.
- Added in-player vertical swipe controls: swipe upward/downward on the left half to adjust screen brightness, and on the right half to adjust media volume. A simple tap toggles playback.
- Version updated to 1.11 / versionCode 12.
- Android Gradle build and on-device gesture/layout verification are still required.


## 2026-12-31 — Version 1.12

- Separated player-only picture brightness from Android device screen brightness: vertical swipe on the left half now changes a black dimming overlay above the video only.
- Separated player-only audio volume from Android device/media volume: vertical swipe on the right half now changes the active ExoPlayer instance's volume only.
- Swipe up increases the respective player value; swipe down decreases it. A simple tap toggles playback.
- Kept the FIRST pink badge on the first remaining storyboard segment of each source video and compact text-sized overlays; moved the selection checkmark to bottom-right so it does not overlap the timestamp.
- Version updated to 1.12 / versionCode 12.
- Build and on-device verification are still required.


## Version 1.13 — source corrections

- Removed the in-app Share and Open With buttons and their actions. External VIEW/SEND/SEND_MULTIPLE video intake remains in AndroidManifest and incoming-intent handling.
- Added a dedicated clickable Play overlay on each real storyboard tile. Tapping the play symbol starts the corresponding source video at that segment's start time; tapping the rest of the tile retains the existing selection behavior.
- Version updated to 1.13 / versionCode 13.

Not completed in this source update: writing the shared Auto Tag into exported MP4 metadata, subtitle-track muxing, and real Re-encode. The current MediaMuxer path cannot write arbitrary MP4 metadata tags or subtitle tracks. These must not be reported as implemented.

Build status: source update only; Android Gradle build and device verification have not been run in this environment.


## Version 1.14 — storyboard tile sizing correction

- Replaced per-bind height calculations based on screen/RecyclerView width with a dedicated `StoryboardTileView` that derives its measured height from the exact width assigned to that cell by `GridLayoutManager`.
- All tiles now use the same 0.68 height-to-width ratio, including after changing the storyboard column count from 1 through 15.
- The grid explicitly requests layout after a column-count change. Image content continues to fill each tile using `CENTER_CROP`.
- This is a source-level correction. Android Gradle build and on-device verification have not yet been run; do not mark the issue confirmed fixed until tested on the device, especially at 6, 8, 10 and 15 columns.
- Version updated to 1.14 / versionCode 14.

## 2026-12-31 — ReVideos 1.15 (partial selection UI stage)

### Implemented in source
- Removed the `Group Select` and `Inverse Selected` toolbar buttons; retained `Select All` and `Unselect All`.
- Removed the per-slide Play glyph and the special selection checkmark.
- A tap on a valid storyboard tile now toggles its selected state.
- Tapping a storyboard tile starts playback of that segment only after the user has activated a player Play/Pause button.
- Removed the old long-press group-selection shortcut.

### Not yet implemented / not verified
- Dragging across a range of slides to select/deselect the full interval is not yet implemented.
- The compact 12dp summary (total size, selected slide count, total duration) is not yet implemented.
- Mixed-source stream-copy joining has not yet been changed.
- No APK build or device test was run in this environment. Do not treat this partial source stage as a completed release.

## Version 1.16 — اصلاح پخش با لمس اسلاید
- شرط فعال‌سازی قبلی دکمه Play/Pause از مسیر لمس اسلاید حذف شد.
- لمس هر اسلاید واقعی اکنون مستقیماً ویدیوی منبع همان اسلاید را از زمان شروع آن پخش می‌کند؛ منطق انتخاب/لغو انتخاب اسلاید در Adapter حفظ شده است.
- نسخه برنامه به 1.16 و versionCode به 16 ارتقا یافت.
- سورس اصلاح شد؛ بیلد Gradle و آزمایش روی دستگاه در این محیط انجام نشده است.


## 2027-01-01 — ReVideos 1.18

- Removed all visible text overlays from storyboard slides: slide number, time range, FIRST text, and the thumbnail-loading ellipsis.
- Preserved the pink marker at the upper-left of the first remaining slide for each source video; it is now a small blank pink bar.
- Updated version to 1.18 / versionCode 18.
- GitHub Actions issue remains under investigation: the supplied 1.17 archive contains a workflow configured for pushes to all branches (`**`) and manual dispatch. The archive does not contain GitHub Actions run logs or the missing 1.18 run, so the exact cause cannot be established from this source alone.
- Build and device verification are pending.
