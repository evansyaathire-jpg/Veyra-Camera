<p align="center">
  <img src="assets/icon/veyra-icon.png" width="112" alt="Veyra app icon" />
</p>

<h1 align="center">VEYRA</h1>

<h3 align="center">Capture once. Create in two perspectives.</h3>

<p align="center">
  A modern Android camera app that captures 9:16 and 16:9 photos and videos from a single camera session.
</p>

<p align="center">
  <img src="https://img.shields.io/badge/ANDROID-8.0%2B-3DDC84?style=for-the-badge&logo=android&logoColor=white" />
  <img src="https://img.shields.io/badge/CAMERA-Camera2-blue?style=for-the-badge" />
  <img src="https://img.shields.io/badge/RENDERING-OpenGL-orange?style=for-the-badge" />
  <img src="https://img.shields.io/badge/ENCODING-MediaCodec-purple?style=for-the-badge" />
  <img src="https://img.shields.io/badge/LICENSE-MIT-yellow?style=for-the-badge" />
</p>

<p align="center">
  <a href="#-overview">Overview</a> •
  <a href="#-showcase">Showcase</a> •
  <a href="#-features">Features</a> •
  <a href="#-technology">Technology</a> •
  <a href="#-requirements">Requirements</a> •
  <a href="#-license">License</a>
</p>

---

## 📌 Overview

**Veyra** is an Android camera application built around one central idea: capture a scene once and get two perspectives.

With **Dual Aspect Capture**, Veyra creates vertical (9:16) and horizontal (16:9) versions from the same camera frame in a single capture session. The horizontal output is created by cropping the center of the vertical frame.

Alongside dual-format capture, Veyra includes advanced photo and video controls, composition tools, a built-in gallery, and a customizable interface.

## 📸 Showcase

### Camera Interface

<p align="center">
  <img src="assets/screenshots/camera-interface.jpg" width="280" alt="Veyra camera interface" />
</p>

<p align="center"><sub>Main camera interface</sub></p>

### Settings & Customization

<p align="center">
  <img src="assets/screenshots/settings-1.png" width="220" alt="Veyra settings screenshot 1" />
  <img src="assets/screenshots/settings-2.png" width="220" alt="Veyra settings screenshot 2" />
  <img src="assets/screenshots/settings-3.png" width="220" alt="Veyra settings screenshot 3" />
</p>

<p align="center"><sub>Settings screens — add your three actual settings screenshots to the assets/screenshots folder.</sub></p>

---

## ✨ Features

### 🎬 Dual Aspect Capture

| Feature | Description |
|:--|:--|
| Vertical output | 9:16 |
| Horizontal output | 16:9 |
| Source | Same camera frame |
| Horizontal framing | Center crop |
| Save choices | Both formats, 9:16 only, or 16:9 only |
| File naming | Timestamp with `_9x16` or `_16x9` suffix |

Veyra provides four save arrangements: both outputs with 9:16 first, both with 16:9 first, vertical only, or horizontal only.

### 🎞️ Video Recording

| Setting | Options |
|:--|:--|
| Resolution | 360p, 480p, 720p, 1080p, 2K, 4K |
| Frame rate | 24, 30, 60, 120 FPS |
| Codec | H.264, HEVC |
| Quality | Standard, High, Max |
| Bitrate | 4–150 Mbps per output file |
| Stabilization | Off, OIS, EIS |
| Audio | AAC mono, 44.1 kHz |

Additional video capabilities:

- Pause and resume recording.
- Optional audio recording; audio captured during pause is discarded.
- Low-light boost.
- Recording timer and blinking recording indicator.
- Audio level meter.
- Optional start and stop sounds.
- Take a 9:16 photo while recording.
- Lighter preview processing during high-resolution recording.
- Constant-frame-rate output based on the selected frame interval.
- Optional GPS metadata.

### 📷 Photography

- PNG, JPEG (quality 95), and DNG RAW formats.
- Supported photo resolutions up to 32 MP, depending on the device.
- 9:16 and 16:9 outputs, with the horizontal image cropped from the center.
- EXIF metadata, including camera and exposure information.
- Optional GPS metadata.
- Background photo saving with a queue limited to two photos.
- Saving indicator and watchdog protection.
- Fallback to a lighter configuration if high-resolution or RAW capture fails.

### 🎛️ Camera Controls

- Front and rear camera switching.
- Flash: Off, On, and Auto; in video mode, flash acts as a flashlight.
- Zoom presets: 0.5×, 1×, 2×, and 5× when supported.
- Digital zoom up to 10×.
- Exposure compensation slider.
- Tap-to-focus and exposure metering.
- Focus and exposure lock.
- Self-timer: Off, 3, 5, and 10 seconds.
- Optional volume-button shutter.
- Front-camera mirroring.
- Pro controls for manual ISO, shutter speed, and white balance presets.
- Noise reduction and edge enhancement options.

### 📐 Camera Assist Tools

These overlays appear in the preview and are not added to captured photos or videos.

| Tool | Purpose |
|:--|:--|
| Composition grid | Thirds, center, golden spiral, and diagonal guides |
| Level | Helps align the horizon |
| Histogram | Shows brightness distribution |
| Zebra | Highlights overly bright areas |
| Focus peaking | Highlights sharp edges |
| Preview information | Displays resolution, FPS, ISO, and shutter information |

The level, histogram, zebra, and focus-peaking overlays appear on the 9:16 preview panel.

### 🖼️ Built-in Gallery

- Displays up to 80 of the latest Veyra media items.
- Browse photos and videos in their original aspect ratios.
- Custom video player with autoplay, loop, play/pause, and seeking.
- Share media using Android's share interface.
- View filename, type, resolution, file size, duration, and date.
- Open media in external applications.
- Delete media with confirmation.
- Camera screen thumbnail for the latest capture.

### 🎨 Interface & Customization

| Setting | Options |
|:--|:--|
| Theme | System, Dark, AMOLED, Light |
| Accent color | Custom hue and saturation |
| Panel corner radius | 0–32 dp |
| Liquid Glass | On/Off, with 0–100% intensity |
| Language | English and Indonesian |

The settings panel can be opened with an upward swipe gesture.

### ⚙️ Settings & Utilities

- Automatic settings persistence and value validation.
- Export and import settings as JSON.
- Reset settings to defaults with confirmation.
- Camera and OpenGL diagnostic information.
- Optional GPS metadata for photos and videos.
- Configurable shutter and recording sounds.

---

## 🛠️ Technology

| Technology | Role |
|:--|:--|
| Android Camera2 API | Camera access and capture configuration |
| OpenGL | Camera preview rendering |
| Android MediaCodec | Video encoding |
| SharedPreferences | Settings storage |
| Android Media Storage | Saving photos and videos |
| EXIF | Photo metadata |

## 🏗️ Capture Pipeline

```mermaid
flowchart TD
    A["Camera2 API"] --> B["Camera Session"]
    B --> C["OpenGL Preview"]
    B --> D["Frame Processing"]
    D --> E["9:16 Output"]
    D --> F["16:9 Center Crop"]
    E --> G["MediaCodec Encoder"]
    F --> H["MediaCodec Encoder"]
    G --> I["Veyra Media Storage"]
    H --> I

    style A fill:#facc15,color:#000
    style E fill:#facc15,color:#000
    style F fill:#facc15,color:#000
    style I fill:#222,color:#fff
```

---

## 📂 Media Storage

Veyra saves videos and photos in dedicated media folders.

```text
Internal Storage/
├── Movies/
│   └── Veyra/
│       ├── video_timestamp_9x16.mp4
│       └── video_timestamp_16x9.mp4
│
└── Pictures/
    └── Veyra/
        ├── photo_timestamp_9x16.png
        └── photo_timestamp_16x9.png
```

Actual filenames include timestamps and aspect-ratio identifiers. The selected photo format determines the photo file extension.

## 📱 Requirements

| Requirement | Details |
|:--|:--|
| Minimum Android | Android 8.0 Oreo |
| Minimum API | 26 |
| Camera | Camera2-compatible device |
| Microphone | Optional; needed for audio recording |
| Location | Optional; needed for GPS metadata |

Available resolutions, frame rates, stabilization modes, and camera controls depend on device hardware and camera capabilities. Unsupported options are shown as unavailable.

## 🛡️ Stability & Reliability

<details>
<summary><b>Storage monitoring</b></summary>

- Checks available storage before and during recording.
- Storage checks account for the selected bitrate.
- Stops and saves recording when storage becomes critically low.

</details>

<details>
<summary><b>Thermal protection</b></summary>

- Warns when the device becomes hot.
- Stops and saves recording under critical thermal conditions.

</details>

<details>
<summary><b>Camera and encoder fallback</b></summary>

- Handles camera disconnection and app background transitions.
- Falls back to 9:16 recording if dual encoding cannot be sustained.
- Uses a lighter capture configuration if a high-resolution or RAW photo request fails.

</details>

<details>
<summary><b>Audio and saving safeguards</b></summary>

- Video recording can continue without audio if microphone access fails or is denied.
- Photo saving uses a watchdog to avoid a permanently stuck shutter.
- A saved notification appears only after the media file has been created.

</details>

---

## 📊 Development Status

| Component | Status |
|:--|:--:|
| Dual aspect capture | 🟢 Implemented |
| Video recording controls | 🟢 Implemented |
| Photo and RAW capture | 🟢 Implemented |
| Pro camera controls | 🟢 Implemented |
| Camera assist tools | 🟢 Implemented |
| Built-in gallery | 🟢 Implemented |
| UI customization | 🟢 Implemented |
| Settings import/export | 🟢 Implemented |
| Manual focus interface | 🟡 Not exposed in UI |
| Audio meter toggle | 🟡 Not exposed in UI |

## 🗺️ Roadmap

- [x] Dual aspect ratio capture
- [x] Advanced video configuration
- [x] Photo and RAW support
- [x] Built-in gallery
- [x] Custom themes and accent colors
- [x] Settings import and export
- [ ] Further device compatibility testing
- [ ] Additional interface improvements
- [ ] Performance optimization

---

## 📜 License

Veyra is licensed under the **MIT License**.

You are free to use, copy, modify, merge, publish, distribute, sublicense, and/or sell copies of this software, subject to the conditions of the MIT License.

See the [`LICENSE`](LICENSE) file for the full license text.

<p align="center">
  <img src="https://img.shields.io/badge/License-MIT-yellow?style=for-the-badge" />
</p>

---

<p align="center">
  <img src="https://img.shields.io/badge/VEYRA-CAPTURE%20MORE-facc15?style=for-the-badge&labelColor=111111" />
  <br/><br/>
  <b>Capture more. Create freely.</b>
  <br/>
  Made with passion for mobile photography.
</p>
