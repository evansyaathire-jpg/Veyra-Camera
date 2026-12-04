# Veyra

An Android camera app where **one recording or photo produces two files**: a full **9:16** frame and a **16:9** center crop of that same frame. Both are shown live in two preview panes (9:16 on top, 16:9 below).

- Platform: Android 8.0+ (minSdk 26), Kotlin + Jetpack Compose, Camera2, OpenGL ES, MediaCodec
- Output folders: `Movies/Veyra` and `Pictures/Veyra`
- File names end with `_9x16` and `_16x9`

## Features

### Dual output
- One camera stream rendered in real time to four targets: two previews and two encoders (no cropping after the fact)
- 9:16 = full frame, 16:9 = center crop of the 9:16 frame
- Photo mode and video mode, switched with a small toggle
- Take a photo while recording

### Video
- Resolution: 360p, 480p, 720p, 1080p, 2K, 4K (default 1080p). Options the device cannot do are shown greyed out as "unavailable"
- Frame rate: 24, 30, 60, 120 fps (60/120 depend on device support; 120 fps uses the camera's high-speed mode)
- Frame rate is kept constant in the output file
- H.264 video (optional HEVC) + AAC audio, microphone on/off, live audio level meter
- Frame rate is exact: frames are placed on a fixed 1/fps grid, so 24 fps files are really 24 fps even if the camera runs at 30
- Tuned for stable recording at high resolutions (real-time encoders, reduced preview load while recording)

### Photo
- Formats: **PNG** (default), **JPEG**, **RAW (DNG)**
- RAW saves one full-sensor DNG plus 9:16 and 16:9 JPEG files (only on devices that support RAW)
- Selectable photo resolution
- Saved in the background, so the shutter is ready again right away
- EXIF data: make/model, date, exposure, ISO, aperture, focal length, dimensions
- Optional GPS location in photos and videos

### Camera controls
- Flash / torch
- Zoom: pinch gesture and 1x / 2x / 5x presets above the shutter
- Exposure (brightness) slider on the right side of the preview, tap the icon to reset
- Tap to focus: a circle and a padlock appear; tap the padlock (turns yellow) to lock focus on that object
- Front / back camera switch (not mirrored by default; Settings → Capture → "Mirror front camera" mirrors the preview, photos and videos)
- Grid overlay
- Self timer: off, 3, 5 or 10 seconds

### Interface and settings
- Minimal dark/light UI with a plain white shutter button (it becomes a small rounded square while recording, with a red dot next to the timer)
- Language: English (default) or Indonesian
- Theme: system, dark, AMOLED, light
- UI size: default / small / medium / large (Settings → Appearance), handy on tablets
- Settings: video resolution, frame rate, photo resolution, photo format, microphone, GPS, language, theme, camera info (diagnostics)

### Recording safety
- The screen stays on while the app is open
- Free storage is checked before recording (enough for about 45 s at the chosen bitrate) and during recording; recording stops and saves automatically when about 15 s of space is left
- If the microphone cannot be opened (or is taken by another app), the video is recorded without sound and you are told
- If the phone cannot encode both files at once, it falls back to 9:16 only
- Recording stops and saves automatically when the phone reports a critical temperature

## Known limitations
- Recording stops (and the file is saved) when the app goes to the background; there is no foreground service yet
- Brightness and image processing differ from the phone's stock camera app (no vendor HDR / night mode)
- Focus lock holds the focus distance; objects at other distances can become blurry
- 4K, 60 fps, 120 fps and RAW depend on what the device's camera and encoder support
- Debug build only; a release build needs your own signing keystore

## Build with GitHub Actions
1. Upload `project.zip` to the root of the repository.
2. Create `.github/workflows/build.yml` (the workflow unzips the project, builds with JDK 17 and Gradle 8.9, and runs `gradle assembleDebug`).
3. Open **Actions → latest run → Artifacts → Veyra-debug-apk** and download the APK.

## Permissions
Camera, microphone, location (optional, only for GPS tagging), and storage write on Android 9 and below.
