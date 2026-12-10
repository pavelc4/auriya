# Auriya app screenshots

Screen captures from the Auriya Android manager app (Android 13+ / API 33+).

## Main tabs

Home shows whether the daemon is running, its PID, the active profile, whitelisted game count, and device SoC and kernel details. Games lists configured game profiles (`PERF` or `FAS`) above installed apps. Tapping a game opens per-game tuning for profile mode, CPU governor (`WALT`, `schedutil`, and others), target FPS, refresh rate, vendor thermal preset, Auto Do Not Disturb, benchmark recording, and Binder actuators like Wi-Fi low latency, status bar lock, touch boost, PowerHAL hints, vibration mute, and screen rotation lock. Telemetry tracks live FPS state, temperature and battery cards, frame time stats, and saved benchmark runs.

| Home | Games | Profile tuning |
| :---: | :---: | :---: |
| ![Home screen showing daemon status, active Balance profile, chipset, and kernel version](asset/screens/main/01_home.png) | ![Games list showing configured PERF and FAS profiles above installed apps](asset/screens/main/02_games.png) | ![Per-game tuning screen for profile mode, governor, target FPS, and refresh rate](asset/screens/main/03_game_tuning.png) |

| Per-game actuators | Telemetry |
| :---: | :---: |
| ![Per-game system triggers and Binder hardware actuators](asset/screens/main/04_game_actuators.png) | ![Telemetry tab showing live FPS status, CPU temperature, battery, and session history](asset/screens/main/05_telemetry.png) |

## Config

Config groups global daemon settings into three sub-screens: FAS & Performance (frame scaling toggle, fallback target FPS, poll interval), System & Daemon Services (default profile, log level, daemon check interval, default CPU governor), and Floating Overlay (live HUD preview, overlay permission toggle, FPS, CPU cluster, and GPU metric switches).

| Config overview | FAS and performance | System and daemon services | Floating overlay |
| :---: | :---: | :---: | :---: |
| ![Config tab linking to FAS performance, system services, and floating overlay](asset/screens/config/01_overview.png) | ![FAS and performance settings with target FPS and poll interval sliders](asset/screens/config/02_fas_performance.png) | ![System and daemon services screen with default profile, log level, and CPU governor](asset/screens/config/03_system_services.png) | ![Floating overlay screen with live HUD preview box and telemetry toggles](asset/screens/config/04_floating_overlay.png) |

## Settings

Settings opens App options (FPS rounding, per-app thermal toggle, stock `sconfig` restore target, Developer Options), Appearance and Language (Follow System, Light, Dark, and Pure AMOLED Black themes, floating pill navigation toggle, Backdrop Blur `dp`, animation speed, corner roundness, haptics, and packaged languages), Discord Presence (local OAuth PKCE login displaying active game, profile mode, and play time), System Update OTA checks, and About Auriya.

| Settings | App settings | Appearance | Motion and blur sliders |
| :---: | :---: | :---: | :---: |
| ![Main settings menu](asset/screens/settings/01_menu.png) | ![App settings screen with FPS rounding, thermal defaults, and Developer Options](asset/screens/settings/02_app.png) | ![Appearance screen with theme modes, AMOLED toggle, language selector, and navigation layout](asset/screens/settings/03_appearance.png) | ![Appearance sliders for backdrop blur radius and animation speed](asset/screens/settings/04_appearance_motion.png) |

| App language | Discord presence | System update | About |
| :---: | :---: | :---: | :---: |
| ![App language picker listing English, Indonesian, Japanese, Simplified Chinese, and Traditional Chinese](asset/screens/settings/05_language.png) | ![Discord Presence settings with local OAuth connect button and behavior toggles](asset/screens/settings/06_discord_presence.png) | ![System Update modal sheet showing version status and release links](asset/screens/settings/07_system_update.png) | ![About screen showing version badge, tech chips, update check button, and project links](asset/screens/settings/08_about.png) |

## Setup

First-launch onboarding checks root daemon access, prompts for overlay permission, selects theme and floating navigation style, and finishes into the main tabs.

| Welcome | Root access | Overlay permission | Choose theme |
| :---: | :---: | :---: | :---: |
| ![First-run welcome screen](asset/screens/setup/01_welcome.png) | ![Setup root access verification screen](asset/screens/setup/02_root_access.png) | ![Setup floating overlay permission prompt](asset/screens/setup/03_overlay_permission.png) | ![Setup theme selection screen](asset/screens/setup/04_theme.png) |

| Navigation style | Setup complete | Support sheet |
| :---: | :---: | :---: |
| ![Setup navigation bar style toggle](asset/screens/setup/05_nav_style.png) | ![Setup completion screen](asset/screens/setup/06_complete.png) | ![Support developer bottom sheet](asset/screens/setup/07_support_sheet.png) |
