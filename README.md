1. Refresh Rate Control & VRR Engines (Xiaomi)
Adaptive Modes:
ARR (Adaptive Refresh Rate): Uses native platform adaptive refresh rate policies when supported by your panel.
VRR Supported (LTPO / Seamless VRR Tuning): Lets you apply presets (Full Range, Battery Saver, Anti-Flicker), customize minimum/maximum Hz bounds, and toggle Touch Boost and ARR Power-Balanced Downscaling (Android 15+).
Experimental VRR Slide Engine: Snaps to your chosen top refresh rate on touch or scroll, then glides down step-by-step across your panel's supported refresh ladder to your chosen bottom floor rate when the screen is idle, with adjustable slide speed and idle delay (0.2s–5.0s).
Motion Adaptive (60 ↔ 90 Hz): Switches between motion ceiling and 60 Hz idle based on interaction.
Fixed Refresh Locks: One-tap locks for hardware-supported rates (30, 60, 90, 120, 144, and 165 Hz), automatically locking out unsupported tiers and optionally preserving native screen resolution.
2. Smart Automation & Quick Settings Tile
Quick Settings Tile: Pin a tile to your notification shade to cycle through your chosen refresh rate profiles from anywhere.
Policy Rules (with priority & hysteresis):
Thermal Guard: Automatically lowers refresh rate if battery temperature exceeds a custom threshold (35–50 °C).
Low Battery Rule: Switches to a power-saving profile below a chosen battery percentage.
Charging Boost: Switches to a higher profile while plugged in.
Night Schedule: Automatically lowers refresh rate during configured overnight hours.
Per-App Profiles & Cross-App Motion: Assign specific refresh targets to individual apps and enable cross-app scroll/touch detection via the optional HzPulse Accessibility service.
3. Live Telemetry, Hardware Scanning & Trends
Live Display Hero & Scanner: Displays real-time Hz, active Display.Mode, resolution, system min/peak settings, and scans all hardware-supported discrete and VRR modes (updating on rotation and fold/unfold).
Power & Hz Trends: Samples live power draw (mW), battery percentage, temperature, and average refresh rate over selectable time windows to compare battery cost across profiles.
Optional Frame Timing Monitor: Tracks real-time frame times, jank, and dropped frames.
4. Background Persistence, Setup & Backup
Background Enforcement: Persistent monitor service (with an optional live Hz number icon in the status bar) that can reapply your profile after screen wake/display changes, Battery Saver toggles, or device reboot.
Non-Root Setup Guide & Diagnostics: Guided permission checks (WRITE_SETTINGS, notifications, Accessibility), ADB instructions for WRITE_SECURE_SETTINGS, hidden API execution pipeline reports, and exportable/shareable crash and diagnostic logs.
Appearance & Backup: System, Light, Dark, and pitch-black AMOLED themes, Material You dynamic color (Android 12+), haptic feedback toggle, JSON settings export/import, and adaptive layouts for phones, landscape orientation, foldables, and tablets.
