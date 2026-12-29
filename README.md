# Hassle Kam (XPAN Mode) — Enhanced Build

Камера для Android в стиле **Hasselblad XPan (65:24)** и **X2D II (4:3 / 16:9)** на базе `8.1 New Year beta 2 (self-test 1)` (`versionCode 76`), доработанная перенесёнными решениями из **AGC GCam 11.1** для большей стабильности на многомодульных флагманах (в частности **Vivo X200 Ultra**).

> **Скачать готовый APK:** [GitHub Releases](https://github.com/k4rtzzy/Hassle-Kam/releases/latest)

---

## Что добавлено поверх оригинала (`AGC 11.1.19` → Kotlin)

- **`CrashLoopGuard`** — защита от бесконечных вылетов: если приложение падает 2 раза подряд до 8 секунд стабильной работы, автоматически сбрасывает выбранный объектив.
- **`CameraRouting`** — безопасная маршрутизация `OutputConfiguration.setPhysicalCameraId(...)` через `WeakHashMap` / `WeakReference`, очистка устаревших привязок и чёрный список `failed` для проблемных физических камер.
- **`LensCalibration`** — пообъективная калибровка (встроена прямо в `NormalHdrPlus.kt`):
  - **Noise Model** (`Read Scale`, `Read Offset`, `Shot Scale`, `ISO Coeff`, порог ISO),
  - **AWB** (`R/G Coeff`, `B/G Coeff`, парсер `.gawb` / `.txt` таблиц),
  - **Color / CCM** (3×3 матрица с нормализацией строк + 5-канальная подстройка `R / G / B / Y / C`),
  - **Shading** (`Gain Scale`).
- **`QuadBayerTools`** — статистический детектор 4×4 Quad-Bayer и редемозаика в стандартный 2×2 Bayer для `RAW16` / `RAW10` с переключателем **`Auto / Off / Force`**.
- **`MetadataFallback`** — кэширование `SENSOR_NEUTRAL_COLOR_POINT` на каждый объектив и авто-исправление вырожденных `COLOR_CORRECTION_GAINS` (`1.0` на R/B) и отсутствующей `COLOR_CORRECTION_TRANSFORM` (подключено в `RawHq.kt`).
- **`DeviceMarketName`** + база `device_market_names.json` — переводит коды моделей в читаемые названия (например, `V2454A` / `V2454DA` → **`vivo X200 Ultra`**).
- **`ExitReasonLogger`** — перехват необработанных исключений, история завершений `ApplicationExitInfo` (API 30+), хвост `logcat` и экспорт диагностического отчёта в один клик.
- **`ExifSanitizer`** — аккуратная нормализация EXIF-тегов `Make`, `Model`, `Software`.
- **`ConfigShare`** — экспорт и импорт пресетов (`xpan_mode` + `xpan_lens_calib`) в переносимый JSON.
- **Расширенный отчёт об объективах** (`LensRepository.report()`) — добавлены угол обзора (**AoV**), размер пикселя (**µm**) и поддерживаемые форматы (`RAW16`, `RAW10`, `RAW12`, `YUV`, `P010`, `HEIC`).

Все новые инструменты доступны в приложении: **Настройки → `THIẾT BỊ`**.

---

## Основные возможности базы (`8.1 New Year beta 2`)

- **Два формата камер:** `XPAN` (панорама 65:24) и `X2D II` (4:3 и 16:9).
- **Работа со скрытыми объективами и перископом:** полный перебор ID `0..99` (в профиле `OemCameraProfile.DEFAULT`: Vivo, Xiaomi, Pixel, Honor) и 3-ступенчатое открытие (`direct` → `physicalCameraId` → `CONTROL_ZOOM_RATIO`).
- **Вычислительная фотография на чистом Kotlin:**
  - `NormalHdrPlus.kt` — 16-bit Bayer пре-пасс, 4-уровневая пирамида выравнивания, 2D DCT-II Wiener merge, Sabre-lite, Hamilton-Adams demosaic, CCM.
  - `RawHq.kt`, `MultiFrame.kt`, `LunaNight.kt`, `LunaHdrEngine.kt`, `LunaDenoiseAi.kt`, `LunaZoomSr.kt`, `StarburstEngine.kt`.
- **Цвет и плёнка:** встроенные профили (`Vivo Zeiss`, `Vivo FILM`, киношные LUT `.cube` с GPU-превью), двойная экспозиция (`DoubleExp`), длинная выдержка (`LongExp`), `LiveArt`.
- **Интерфейс:** темы оформления, 10 новогодних иконок, виджеты, `Luna.FR on device` (оверлей поверх стоковой камеры Xiaomi/HyperOS).

---

## Совместимость с Vivo X200 Ultra

- **Перископ и скрытые модули:** работают через профиль `OemCameraProfile.DEFAULT` (перебор ID `0..99` + 3-ступенчатый fallback).
- **Цветовые профили:** встроены `Vivo Zeiss` и `Vivo FILM`, есть переход напрямую в `com.vivo.gallery`.
- **Ограничение:** оверлей `Luna.FR on device` рассчитан только на Xiaomi/HyperOS — хотя стоковая камера Vivo (OriginOS) тоже использует пакет `com.android.camera`, в `LunaCameraAccessibilityService` добавлена проверка `isXiaomiDevice()`, чтобы Xiaomi-логика (`takeScreenshot` / `dispatchGesture`) не запускалась поверх камеры Vivo.

---

## Сборка из исходников

Требуется **JDK 17**, **Android SDK (API 34)** и **Gradle 8.13**.

1. Создайте `local.properties` в корне проекта:

   ```properties
   sdk.dir=C\:\\path\\to\\Android\\Sdk
   ```

2. Соберите release APK:

   ```bash
   gradle assembleRelease --no-daemon
   ```

3. Готовый подписанный APK появится в:

   ```
   app/build/outputs/apk/release/Hassle Kam. 8.1 New Year beta 2 (self-test 1).apk
   ```

*(В проекте также настроен GitHub Actions workflow `.github/workflows/build.yml`. Правила разработки и обязательной публикации релизов зафиксированы в [AGENTS.md](AGENTS.md).)*

---

## Примечание

Исходный код базы — `com.xpanmode.app` (Hassle Kam / Xpan-Mode). Дополнительные модули (`CrashLoopGuard`, `CameraRouting`, `LensCalibration`, `QuadBayerTools`, `MetadataFallback`, `DeviceMarketName`, `ExitReasonLogger`, `ExifSanitizer`, `ConfigShare`) адаптированы на чистом Kotlin без использования закрытых нативных библиотек Google/AGC.
