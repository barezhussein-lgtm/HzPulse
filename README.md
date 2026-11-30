<img width="1220" height="6697" alt="Screenshot_2026_12_01_01_13_08_214_com_aistudio_hzpulse_k9v2mx_arhuta" src="https://github.com/user-attachments/assets/a7d60eda-38a6-449e-8c8f-ecd4015f51b8" />
# HzPulse

**Refresh rate control, smart automation, and live display monitoring for Android (Tested on Xiaomi)**

## 1. Refresh Rate Control & VRR Engines

### Adaptive Modes

- **Adaptive Refresh Rate (ARR)** — Uses Android’s native adaptive refresh rate policies when supported by your display.
- **Seamless VRR Tuning (LTPO)** — Choose from *Full Range*, *Battery Saver*, and *Anti-Flicker* presets. Set minimum and maximum refresh rates, toggle **Touch Boost**, and enable **ARR Power-Balanced Downscaling** on Android 15+.
- **Experimental VRR Slide Engine** — Jumps to your chosen maximum refresh rate when you touch or scroll, then steps down through supported rates to your chosen minimum while idle. Adjust the step-down speed and set an idle delay from **0.2 to 5.0 seconds**.
- **Motion Adaptive (60 ↔ 90 Hz)** — Runs at **90 Hz** during interaction and drops to **60 Hz** when idle.

### Fixed Refresh Rate Locks

Lock your display to **30, 60, 90, 120, 144, or 165 Hz** with one tap. Unsupported rates are automatically disabled. You can also choose to preserve the display’s native resolution.

## 2. Smart Automation & Quick Settings

**Quick Settings Tile** — Cycle through your chosen refresh rate profiles from the notification shade.

| Policy rule | What it does |
| --- | --- |
| **Thermal Guard** | Lowers the refresh rate when the battery temperature exceeds a threshold you set between **35 and 50 °C**. |
| **Low Battery Rule** | Switches to a power-saving profile below your chosen battery percentage. |
| **Charging Boost** | Switches to a higher refresh rate profile while the device is plugged in. |
| **Night Schedule** | Lowers the refresh rate during your configured overnight hours. |
| **Per-App Profiles & Cross-App Motion** | Assigns refresh rate targets to individual apps. The optional **HzPulse Accessibility service** enables touch and scroll detection across apps. |

Policy rules support **priority** to resolve conflicts and **hysteresis** to reduce rapid switching near thresholds.

## 3. Live Telemetry, Hardware Scanning & Trends

- **Live Display & Hardware Scanner** — Shows real-time refresh rate, the active `Display.Mode`, resolution, and the system’s minimum and peak refresh rate settings. Scans hardware-supported fixed and variable refresh rate modes and updates on rotation, fold, or unfold.
- **Power & Refresh Rate Trends** — Samples live power draw in **mW**, battery percentage, battery temperature, and average refresh rate. Choose a time window to compare battery use across profiles.
- **Optional Frame Timing Monitor** — Tracks frame times, jank, and dropped frames in real time.

## 4. Background Persistence, Setup & Backup

- **Background Enforcement** — A persistent monitor can reapply your profile after screen wake, display changes, Battery Saver toggles, or a reboot. An optional status bar icon shows the current refresh rate.
- **Non-Root Setup & Diagnostics** — Guided checks cover `WRITE_SETTINGS`, notifications, and Accessibility. Includes ADB instructions for granting `WRITE_SECURE_SETTINGS`, reports on hidden API execution, and exportable crash and diagnostic logs.
- **Appearance & Haptics** — Choose **System**, **Light**, **Dark**, or **AMOLED Black**. Enable Material You dynamic color on **Android 12+** and toggle haptic feedback.
- **Settings Backup & Adaptive Layouts** — Export and import settings as **JSON**. The interface adapts to phones, tablets, foldables, and landscape orientation.
Download Link https://drive.google.com/file/d/11aj1W-0UYs2PxhmUy8kW6Fy_gDrX4Fou/view?usp=sharing
