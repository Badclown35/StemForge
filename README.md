<div align="center">

![StemSplit Banner](banner.png)

# 🎚️ StemSplit

### *Separate any song into vocals, drums, bass & more — 100% offline, no internet needed*

[![Platform](https://img.shields.io/badge/Platform-Windows%20%7C%20Android-blueviolet?style=for-the-badge&logo=windows)](https://github.com/Adnanfreezy/StemSplit)
[![AI Engine](https://img.shields.io/badge/AI%20Engine-ONNX%20Runtime-00c7ff?style=for-the-badge&logo=onnx)](https://onnxruntime.ai/)
[![Model](https://img.shields.io/badge/Model-htdemucs-9d4edd?style=for-the-badge)](https://github.com/facebookresearch/demucs)
[![Offline](https://img.shields.io/badge/Works-100%25%20Offline-00e676?style=for-the-badge&logo=shield)](https://github.com/Adnanfreezy/StemSplit)
[![License](https://img.shields.io/badge/License-MIT-ff6b35?style=for-the-badge)](LICENSE)
[![Android](https://img.shields.io/badge/Android-API%2026%2B-3ddc84?style=for-the-badge&logo=android)](https://github.com/Adnanfreezy/StemSplit)

</div>

---

## ✨ What is StemSplit?

**StemSplit** is a professional-grade AI audio stem separator that splits any song into its individual components — **vocals, drums, bass, and melody** — entirely on your device. No cloud, no subscriptions, no internet required.

Powered by Meta's **HTDemucs** model running via **ONNX Runtime**, StemSplit brings studio-quality stem separation to both Windows desktops and Android phones.

---

## 💻 System Requirements

Because audio stem separation uses complex deep learning neural networks, it is resource-intensive. Please check the system requirements below:

### 🪟 Windows Desktop
* **OS**: Windows 10 or 11 (64-bit)
* **CPU**: Modern Intel or AMD processor with AVX2 support (required for ONNX Runtime CPU execution)
* **RAM**: 8 GB minimum (16 GB recommended)
* **GPU (Optional)**: 
  * Any DirectX 12 compatible GPU for **DirectML** acceleration (Intel, AMD, NVIDIA)
  * NVIDIA GPU with CUDA support for **CUDA** acceleration
  * Recommended: At least **4 GB VRAM** (e.g. NVIDIA GTX 1660 Ti / RTX 3050 or higher)
  * *Note: If your GPU runs out of video memory (VRAM) during chunk processing, StemSplit will automatically fallback to CPU execution without failing the separation.*

### 🤖 Android App
* **OS**: Android 8.0 (Oreo, API 26) or higher
* **RAM**: 4 GB minimum (6 GB or higher recommended)
  * *Note: Devices with less than 4 GB of RAM may experience out-of-memory (OOM) crashes due to the large memory footprint required for decoding MP3s and running ONNX model segments.*

---


## 🖥️ Platforms

<table>
<tr>
<td width="50%" valign="top">

### 🪟 Windows Desktop
Built with **Python + CustomTkinter**

- Dual theme support: Futuristic Cyberpunk Dark & Vision Pro Glass UI
- 🎚️ **Built-in Native Live Mixer** — real-time stem blending directly in-app
- 📊 Real-time animated audio spectrum visualizer
- 🔇 Mute & Solo controls per stem + Custom mix WAV export
- Real-time per-chunk progress with ETA
- GPU acceleration (CUDA / DirectML)
- Automatic GPU→CPU fallback on crash
- 2-stem, 4-stem, 6-stem modes
- FP16 / FP32 precision selection
- One-click output folder opener
- Packaged as standalone `.exe`

</td>
<td width="50%" valign="top">

### 🤖 Android App
Built with **Kotlin + Jetpack Compose**

- Material 3 dark/light theme
- Foreground Service — survives backgrounding
- Persistent notification with live progress
- Background process never killed
- 🎚️ **Live Mixer** — blend stems in real time
- Custom output folder picker
- Share stems directly from the app
- Supports Android 8.0+ (API 26)

</td>
</tr>
</table>

---

## 🎚️ Live Mixer (Windows & Android)

After separation, switch to the **Live Mixer** to blend your stems in real time:

| Feature | Detail |
|---|---|
| 🎛️ Per-stem volume sliders | Drag to blend 0–100% in real time |
| 🔇 Mute & Solo buttons | Silence or isolate any stem instantly |
| 📊 Dynamic Spectrum Visualizer | Live animated frequency bars synced to audio playback |
| 💾 Export Custom Mix | Save your blended stems directly as a high-fidelity WAV file |
| ⏮▶⏸⏹ Transport controls | Play, pause, stop, rewind |
| ⏱️ Seekbar | Jump to any position — all stems stay in sync |
| 🎨 Colour-coded channels | Vocals = Purple, Drums = Orange, Bass = Green, Other = Cyan |
| 🔁 Reset Mix | Restore all volumes to 100% in one tap |
| 🕶️ Vision Theme Toggle | Switch between Dark Cyberpunk and Apple Vision Pro frosted glass aesthetics |

---

## 🧠 AI Engine

| Property | Value |
|---|---|
| **Model** | Meta HTDemucs (`htdemucs`, `htdemucs_6s`) |
| **Runtime** | ONNX Runtime (CPU / CUDA / DirectML) |
| **Precision** | FP32 (high fidelity) or FP16 (faster) |
| **GPU Fallback** | Auto-switches to CPU if DirectML driver crashes |
| **Separation Modes** | 2-stem, 4-stem, 6-stem |
| **Output Format** | 44.1kHz stereo WAV |

---

## 📁 Project Structure

```
StemSplit/
├── 🪟 desktop/                  # Windows application
│   ├── gui.py                   # CustomTkinter UI with live progress
│   ├── stemmer.py               # ONNX separation + GPU/CPU fallback
│   ├── build.bat                # PyInstaller build script
│   ├── models/                  # Bundled ONNX model files
│   └── dist/StemSplit.exe       # Standalone Windows executable
│
└── 🤖 android/                  # Android application
    └── app/src/main/java/com/example/stemsplit/
        ├── MainActivity.kt
        ├── StemSplitService.kt  # Foreground service
        ├── OnnxStemmer.kt       # ONNX inference engine
        ├── Navigation.kt
        └── ui/main/
            ├── AppTheme.kt
            ├── MainScreen.kt
            └── LiveMixerScreen.kt  # Real-time stem mixer
```

---

## 🚀 Getting Started

### Windows

1. Download `StemSplit.exe` from [Releases](https://github.com/Adnanfreezy/StemSplit/releases)
2. Run it — no installation needed
3. Select your audio file, choose mode, hit **Start**

> **GPU Users:** Enable *GPU Acceleration*. DirectML (all GPUs) and CUDA (NVIDIA) are supported. If your GPU driver crashes, StemSplit automatically retries on CPU with a clear status message.

### Android

1. Download `app-debug.apk` from [Releases](https://github.com/Adnanfreezy/StemSplit/releases)
2. Enable *Install unknown apps* in Android Settings
3. Install and open StemSplit
4. Pick your audio file, choose mode, tap **Separate Tracks**
5. After completion → tap **🎚️ Open Live Mixer**

> Processing runs in a persistent foreground service — you can close the app and reopen it to see live progress. Back press during processing shows a stop confirmation dialog.

---

## 🛠️ Build From Source & Developer Guide

If you clone this repository to modify or run the source code directly, please follow these instructions:

### 🪟 Windows Desktop (Python Source)

1. **Install Dependencies**:
   ```bash
   pip install -r desktop/requirements.txt
   ```
2. **First Run (Auto-Download)**:
   When you run the script directly:
   ```bash
   python desktop/gui.py
   ```
   If the `desktop/models/` folder is empty, the underlying `demucs-onnx` framework will **automatically download** the required ONNX models from Hugging Face.
3. **Packaging a Standalone EXE**:
   If you wish to package your own executable using PyInstaller:
   * Keep the downloaded `htdemucs_fp16weights.onnx` file inside the `desktop/models/` folder.
   * Run the compile script:
     ```bash
     cd desktop
     build.bat
     ```

---

### 🤖 Android App (Kotlin/Gradle Source)

Because Git ignores large binary assets (via `.gitignore`), **the model file is not checked into this repository**. You must supply it manually before compiling:

1. **Download the ONNX Model**:
   * Download the official HTDemucs model file: **[htdemucs.onnx](https://huggingface.co/huanz/demucs-onnx/resolve/main/htdemucs_fp16weights.onnx)** (~161 MB).
2. **Place in Assets**:
   * Create the assets directory if it doesn't exist: `android/app/src/main/assets/`
   * Copy the downloaded model file into this directory and rename it exactly to:
     ```
     android/app/src/main/assets/htdemucs.onnx
     ```
3. **Compile with Gradle**:
   * Open the `android/` project in Android Studio or compile via command line:
     ```bash
     cd android
     ./gradlew assembleDebug
     ```
   * The generated APK will be available under:
     `android/app/build/outputs/apk/debug/app-debug.apk`

---

## 🎨 Tech Stack

| Layer | Windows | Android |
|---|---|---|
| **Language** | Python 3.12 | Kotlin |
| **UI** | CustomTkinter | Jetpack Compose + Material 3 |
| **AI Runtime** | ONNX Runtime (DML/CUDA/CPU) | ONNX Runtime Mobile |
| **Audio** | soundfile, librosa | MediaPlayer + OnnxStemmer |
| **Packaging** | PyInstaller | Gradle |
| **Architecture** | Single-file EXE | MVVM + Foreground Service |

---

## 🌟 Features at a Glance

- ✅ **100% Offline** — zero data sent anywhere
- ✅ **GPU Accelerated** — CUDA and DirectML supported
- ✅ **Auto CPU Fallback** — never crashes due to GPU errors
- ✅ **Live Mixer** — blend stems with real-time volume sliders
- ✅ **Background Processing** — Android service survives app close
- ✅ **6 Stem Modes** — Vocals, Drums, Bass, Guitar, Piano, Other
- ✅ **Dark / Light Theme** — adaptive UI on Android
- ✅ **Share Stems** — export or share directly from the app
- ✅ **No Subscription** — fully free and open source

---

## 📄 License

Licensed under the **MIT License** — see [LICENSE](LICENSE) for details.

The HTDemucs model is by Meta Research, licensed under [MIT](https://github.com/facebookresearch/demucs/blob/main/LICENSE).

---

<div align="center">

### Made with ❤️ by [Adnanfreezy](https://github.com/Adnanfreezy)
*Developer passionate about everything*

⭐ **Star this repo if StemSplit helped you!** ⭐

[![GitHub stars](https://img.shields.io/github/stars/Adnanfreezy/StemSplit?style=social)](https://github.com/Adnanfreezy/StemSplit/stargazers)

</div>
