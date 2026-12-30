# Changelog

All notable changes to **Hassle Kam New Year** are documented in this file using clean semantic versions.

## [8.3.2] — **Hassle Kam New Year** (`v8.3.2-88`, `versionCode 88`) *(Latest)*
- **XPAN Classic portrait layout polish:**
  - Fixed horizontal divider overlap with the **Starburst** and **HDR** buttons — the divider now sits cleanly underneath them.
  - Scaled down the **EV** bar inside the 65:24 viewfinder (`0.72f`, max `120dp`) so it no longer collides with the white corner brackets.
  - Compacted and bottom-anchored the lower deck: **edit · 14 / 35 / 85 · filters** sit in one neat row directly above the main row (**body · shutter · gallery**).

## [8.3.1] — `v8.3.1-87` (`versionCode 87`)
- Added a built-in **Markdown renderer** to the in-app update dialog (`UpdateChecker.kt`):
  - Styled `# / ## / ###` headings (orange accent for top-level sections).
  - Support for **bold**, inline `` `code` `` (monospace badge), `[links]`, nested bullet lists, and horizontal rules.
  - Preserved compact dialog height with smooth internal vertical scrolling.

## [8.3.0] — `v8.3.0-86` (`versionCode 86`)
- Added **in-app APK updater** (`UpdateChecker.kt` + `FileProvider` + `res/xml/file_paths.xml`):
  - Downloads the release APK directly inside the update dialog with a live progress bar (% and MB).
  - Automatically launches the Android package installer when download finishes (and guides to `REQUEST_INSTALL_PACKAGES` if needed).
  - Improved changelog formatting in the update dialog with clean bullet lists and scrolling.

## [8.2.4] — `v8.2.4-85` (`versionCode 85`)
- Increased dot-matrix grid density on the wide **Tone × Color** palette pad (`PaletteViews.kt`): `19` columns when wide (`> 210dp`) with refined base dot size and lens radius.

## [8.2.3] — `v8.2.3-84` (`versionCode 84`)
- Expanded the **X2D II** portrait color palette downward to fill all remaining deck height.
- Anchored the bottom shutter row (**EV⇄MF · shutter · X2D II engraving**) cleanly at the bottom of the deck.

## [8.2.2] — `v8.2.2-83` (`versionCode 83`)
- Made the full-width **Tone × Color** palette always visible in the **X2D II** portrait deck.
- Added a **palette lock toggle** (`Prefs.paletteLocked`) with scrim overlay and touch interception to prevent accidental color shifts.

## [8.2.1] — `v8.2.1-82` (`versionCode 82`)
- Polished portrait **X2D II** layout: horizontal **HDR** and **X2D II** labels, moved palette card into the lower deck, refined `LunaFrameView` layout, and made **Settings** more compact.

## [8.2.0] — `v8.2.0-81` (`versionCode 81`)
- Added full **vertical (portrait) UI mode** (`Prefs.portraitUi`) across camera views with viewfinder on top and controls below.
- Added an orientation lock toggle in **Settings** and updated `AndroidManifest.xml` / `MainActivity.kt` orientation handling.

## [8.1.6] — `v8.1.6-80` (`versionCode 80`)
- Filtered auxiliary 28mm module (`id=7`) out of `LensRepository.entries()` on **vivo X200 Ultra** (`V2454A` / `V2454DA`), leaving clean **14mm / 35mm / 85mm** buttons.
- Set default lens on vivo X200 Ultra to **35mm** (`id=3`) via `LensRepository.defaultEntryIndex(...)`.
- Added synchronous model mapping `V2454A` / `V2454DA` → **`vivo X200 Ultra`** across `DeviceMarketName`, `PhotoProcessor.defaultDeviceName()`, and `ExifSanitizer`.

## [8.1.5] — `v8.1.5-79` (`versionCode 79`)
- Removed `CommunityGroupView.kt` launch screen (Zalo / Telegram / donation QR / TikTok / Douyin) from all 3 launch intro flows.
- Removed the group button and QR dialog from the Settings top bar.
- Reduced APK size by ~311 KB.

## [8.1.4] — `v8.1.4-78` (`versionCode 78`)
- Fixed `LensRepository.isLowTierAuxLens(...)` to properly hide `id=7` (28mm f/2.2, `rawSize=1920x1080`, no OIS, RAW16 only) on V2454A regardless of HAL `standalone` flag.
- Added explicit `standalone`, `phys`, and estimated `attempt=0/1/2` to the Self-Test camera report.
- Reset `MultiFrame.lastUsed` per shot and read real JPEG input resolution (`inJustDecodeBounds`) for accurate `LastCaptureTrace` metrics.
- Expanded `LastCaptureTrace` into a persisted **8-shot ring buffer** (`CAPTURE HISTORY (last N/8)`).
- Updated `QuadBayerTools.safeMaxBytes(ctx)` to refresh `ActivityManager.MemoryInfo` before computing the limit.

## [8.1.3] — `v8.1.3-77` (`versionCode 77`)
- Reduced peak Java Heap pressure in `NormalHdrPlus` by releasing `wSum`, `refPlanes`, `altScratch`, and `refPyr` before allocating `linR/linG/linB`.
- Fixed `LastCaptureTrace` mode mislabeling (`Normal RAW 1×` vs `HQ RAW`) and dual `MB (MiB)` formatting.
- Persisted `CameraRouting.failedLensIds` per `${Build.MODEL}|${Build.FINGERPRINT}` and persisted `LastCaptureTrace` across `LOW_MEMORY` kills.
- Reduced startup `ImageReader` buffer counts (`JPEG` / `RAW_SENSOR`).
- Added manual `GC + Heap` button in the Self-Test dialog.

## [8.1.2] — `v8.1.2-76` (`versionCode 76`)
- Added built-in on-device `SelfTestRunner` + `LastCaptureTrace` in **Settings → DEVICE** with landscape-friendly dialog, Copy, Test Gallery, and Share/SAF `.txt` export.
- Added `HassleKamApp` process split (`CrashLoopGuard` main-process only, separated diagnostic logs).
- Added Vivo/OriginOS 7 `isXiaomiDevice()` guard in `LunaCameraAccessibilityService` and `com.vivo.gallery` package visibility.
- Aligned Gradle to `8.13` in CI and README; added `AGENTS.md` release policy.

## [8.1.1] — `v8.1.1`
- Added **AGC 11.1** ports: `QuadBayerTools` (4×4 Quad-Bayer detector & remosaic with `Auto / Off / Force` toggle in Settings), `MetadataFallback` (`SENSOR_NEUTRAL_COLOR_POINT` cache & degenerate `COLOR_CORRECTION_GAINS` repair), and `DeviceMarketName` with `device_market_names.json`.

## [8.1.0] — `v8.1.0`
- Initial **Hassle Kam 8.1** base enhanced with AGC-ported stability & calibration modules: `CrashLoopGuard`, `CameraRouting`, `LensCalibration` (per-lens Noise / AWB / CCM 5-ch / Shading), `ExitReasonLogger`, `ExifSanitizer`, `ConfigShare` JSON presets, and extended `LensRepository` reporting.
