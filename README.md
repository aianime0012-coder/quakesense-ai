# QuakeSense AI — AI Earthquake Early Warning, Seismic Risk & Phone Sensor App

[![License: MIT](https://img.shields.io/badge/License-MIT-orange.svg)](LICENSE)
[![Platform: Android](https://img.shields.io/badge/Platform-Android%20%7C%20Web%20%7C%20Flutter-green.svg)](#project-structure)
[![Backend: FastAPI](https://img.shields.io/badge/Backend-FastAPI%20%7C%20Python%203.12-blue.svg)](#running-the-optional-python-backend)
[![Data: USGS & EMSC](https://img.shields.io/badge/Seismic%20Feed-USGS%20%26%20EMSC-red.svg)](#key-features)

**QuakeSense AI** is an open-source, **AI-powered earthquake early warning and seismic hazard forecasting app** for Android and Python. It combines **live USGS & EMSC seismic feeds**, **phone accelerometer P-wave detection (STA/LTA)**, **on-device earthquake vs. false-alarm classification**, and **short-term statistical seismic forecasting** (Gutenberg–Richter *b*-value + Omori–Utsu aftershock decay) — working **standalone on Android without any external server**.

> **Scientific Note:** Deterministic prediction of the exact time and magnitude of an unruptured earthquake is not currently possible. QuakeSense AI focuses on **real-time P-wave early warning** (seconds of advance notice before destructive S-waves arrive) and **short-term statistical seismic hazard & aftershock forecasting**.

---

## Key Features

- **Location-Aware Seismic Monitoring**: Automatic GPS + network location detection with reverse-geocoded city display and manual city/coordinate search worldwide.
- **Standalone Android App (`android-native/`)**: Material 3 dark UI that runs 100% on-device with no PC server required.
- **Per-Device MEMS Sensor Calibration & AI Shake Classifier**:
  - Measures your phone's exact gravity baseline and MEMS noise floor (`adaptiveMinG`).
  - Detects small and strong shakes and classifies **Earthquake Tremor** vs. **False Alarms** (single tap, bump, or phone handling/tilt).
- **Lock-Screen Background Monitoring (`SeismicMonitorService`)**: Android Foreground Service with `PARTIAL_WAKE_LOCK`, continuous vibration, `STREAM_ALARM` audio, and full-screen lock-screen emergency modal (`DROP, COVER, HOLD ON`).
- **Interactive Seismic Hazard Map**:
  - Highlights **Red (`M 3.0+`)** felt zones and **Amber (`M < 3.0`)** minor/foreshock watch earthquakes.
  - Includes bundled **Survey of India boundary corrections** (`india-boundary-corrector.js` + `india_boundary_corrections.pmtiles.gz`).
- **AI Predict Tab & Flexible Model Support**:
  - 24-hour & 7-day `M 3.0+` probability, Expected Max Magnitude, Seismic Energy Index, and 7-day trend graph.
  - Works **offline/local with no API key**, supports **mounting local `.json` / `.gguf` / `.tflite` files**, **device-spec GGUF model recommendations**, **Local Ollama / `llama.cpp` servers**, or **Gemini / OpenAI / Groq** with automatic model fetching.

---

## Project Structure

- `android-native/` — Standalone Android APK source (`MainActivity.java`, `SeismicMonitorService.java`, Material 3 `assets/index.html`, and bundled India boundary layer).
- `backend/` — Optional **Python FastAPI** backend with USGS/EMSC client, STA/LTA crowd consensus detector, AI risk predictor, and `pytest` unit tests.
- `mobile/` — **Flutter** cross-platform mobile scaffold (`geolocator`, `sensors_plus`, `http`).

---

## Quick Start

### 1. Install on Android (Obtainium or Direct APK)
- **Direct Download:** Grab `QuakeSenseAI.apk` from [GitHub Releases](https://github.com/aianime0012-coder/quakesense-ai/releases).
- **Auto-Updates via Obtainium:**
  1. Install [Obtainium](https://github.com/ImranR98/Obtainium).
  2. Tap **Add App** and paste: `https://github.com/aianime0012-coder/quakesense-ai`
  3. Enable **Include prereleases** (for `v*-beta` releases) and tap **Add**.

### 2. Build the Standalone Android APK
Requires Java 17+ and Android SDK (`platforms/android-34`, `build-tools/34.0.0`):
```powershell
cd android-native
# Compile, dex, zipalign, and sign QuakeSenseAI.apk
```

### 3. Run the Optional Python FastAPI Backend
```powershell
cd backend
python -m venv .venv
.\.venv\Scripts\activate
pip install -r requirements.txt
pytest -v
uvicorn main:app --host 0.0.0.0 --port 8000
```

---

## Recommended GitHub Repository Settings (For Discoverability)
- **About Description:** `AI-powered earthquake early warning & seismic risk app for Android + Python — real-time USGS/EMSC feeds, calibrated phone accelerometer P-wave detection, lock-screen alarms, and offline AI forecasting.`
- **Topics:** `earthquake-alert`, `seismic-early-warning`, `android-app`, `earthquake-detection`, `p-wave-detection`, `accelerometer`, `usgs-earthquake-api`, `fastapi`, `material-3`, `offline-ai`, `leaflet`

## License
Distributed under the [MIT License](LICENSE).
