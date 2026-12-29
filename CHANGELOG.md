# Changelog

All notable changes to **Hassle Kam (XPAN Mode)** are documented in this file.

## [8.1 New Year beta 2 (fix 4)] — `versionCode 80` (`v8.1-ny-beta2-fix4-80`)
- Hidden auxiliary 28mm module (`id=7`) filtered out of `LensRepository.entries()` on vivo X200 Ultra (`V2454A` / `V2454DA`), leaving clean **14mm / 35mm / 85mm** buttons.
- Default lens on vivo X200 Ultra set to **35mm** (`id=3`) via `LensRepository.defaultEntryIndex(...)`.
- Added instant synchronous model mapping `V2454A` / `V2454DA` → **`vivo X200 Ultra`** across `DeviceMarketName`, `PhotoProcessor.defaultDeviceName()`, and `ExifSanitizer`.
- Tests: 18/18 PASS · Lint: 0 errors.

## [8.1 New Year beta 2 (fix 3)] — `versionCode 79` (`v8.1-ny-beta2-fix3-79`)
- Removed `CommunityGroupView.kt` launch screen (Zalo / Telegram / donation QR / TikTok / Douyin) from all 3 launch intro flows.
- Removed group button and dialog from Settings top bar.
- APK size reduced by ~311 KB.
- Tests: 17/17 PASS · Lint: 0 errors.

## [8.1 New Year beta 2 (fix 2)] — `versionCode 78` (`v8.1-ny-beta2-fix2-78`)
- Fixed `LensRepository.isLowTierAuxLens(...)` to properly hide `id=7` (28mm f/2.2, `rawSize=1920x1080`, no OIS, RAW16 only) on V2454A regardless of HAL `standalone` flag.
- Added explicit `standalone`, `phys`, and estimated `attempt=0/1/2` to Self-Test camera report.
- Reset `MultiFrame.lastUsed` per shot and read real JPEG input resolution (`inJustDecodeBounds`) so `LastCaptureTrace` reports accurate `captured/merged/in`.
- Expanded `LastCaptureTrace` into a persisted **8-shot ring buffer** (`CAPTURE HISTORY (last N/8)`).
- Updated `QuadBayerTools.safeMaxBytes(ctx)` to refresh `ActivityManager.MemoryInfo` before computing the limit.
- Tests: 17/17 PASS · Lint: 0 errors.

## [8.1 New Year beta 2 (fix 1)] — `versionCode 77` (`v8.1-ny-beta2-fix1-77`)
- Reduced peak Java Heap pressure in `NormalHdrPlus` by releasing `wSum`, `refPlanes`, `altScratch`, and `refPyr` before allocating `linR/linG/linB`.
- Verified real device heap drop on vivo X200 Ultra from `71 -> 341 MB` down to `41 -> 29 MB` (`safeMaxBytes = 128 MB`).
- Fixed `LastCaptureTrace` mode mislabeling (`Normal RAW 1×` vs `HQ RAW`) and dual `MB (MiB)` formatting.
- Persisted `CameraRouting.failedLensIds` per `${Build.MODEL}|${Build.FINGERPRINT}` and persisted `LastCaptureTrace` across `LOW_MEMORY` kills.
- Reduced startup `ImageReader` buffer counts (`JPEG` / `RAW_SENSOR`).
- Added manual `GC + Heap` button in Self-Test dialog.
- Tests: 16/16 PASS · Lint: 0 errors.

## [8.1 New Year beta 2 (self-test 1)] — `versionCode 76` (`v8.1-ny-beta2-selftest-76`)
- Added built-in on-device `SelfTestRunner` + `LastCaptureTrace` in **Settings → DEVICE** with landscape-friendly dialog, Copy, Test Gallery, and Share/SAF `.txt` export.
- Added `HassleKamApp` process split (`CrashLoopGuard` main-process only, separated diagnostic logs).
- Added Vivo/OriginOS 7 `isXiaomiDevice()` guard in `LunaCameraAccessibilityService` and `com.vivo.gallery` package visibility.
- Aligned Gradle to `8.13` in CI and README; added `AGENTS.md` strict release policy.
- Tests: 14/14 PASS · Lint: 0 errors.
