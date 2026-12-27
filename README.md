# Instant 3D Earth Wallpaper

[![License: GPL v3](https://img.shields.io/badge/License-GPLv3-blue.svg)](LICENSE)
[![Android](https://img.shields.io/badge/Android-10--16%20%7C%20API%2029--36-3DDC84.svg?logo=android&logoColor=white)](https://developer.android.com)
[![OpenGL ES](https://img.shields.io/badge/Render-OpenGL%20ES%203.0-5586A4.svg)](app/src/main/assets/shaders)
[![16 KB Page Size](https://img.shields.io/badge/Android%2016-16%20KB%20Page%20Size-success.svg)](#android-16-и-samsung-one-ui-80)
[![Privacy](https://img.shields.io/badge/Ads%20%26%20Trackers-0-brightgreen.svg)](PRIVACY_POLICY.md)
[![Author](https://img.shields.io/badge/Author-github.com%2Fdemon--dn-E5A94E.svg)](https://github.com/demon-dn)

**Честные 3D живые обои планеты Земля, живая погода со спутников и реальный астрономический планетарий на GPU (OpenGL ES 3.0) для Android.**

Никакого плоского 2.5D-параллакса, склеенных картинок и зацикленных видеороликов, которые разряжают телефон. На экране работает настоящая трёхмерная сфера Земли с физическим светом, атмосферой Рэлея, тенями облаков и 90 810 реальными звёздами в истинном чёрном вакууме OLED `#000000`.

Бесплатно. Без рекламы, аналитики и подписок. С открытым исходным кодом.

**[Скачать APK v0.3.0 (GitHub Releases)](https://github.com/demon-dn/instant-3d-Earth-Wallpaper/releases/latest)** | **RuStore (скоро)** | **[Автор на GitHub: github.com/demon-dn](https://github.com/demon-dn)**

---

## Почему эти живые обои выделяются

Обычные «космические» обои крутят заранее отснятый MP4-файл или сдвигают два плоских слоя PNG. **Instant 3D Earth Wallpaper** считает каждый кадр в реальном времени прямо на видеоядре смартфона по честной астрономической математике:

- **Настоящее 3D на OpenGL ES 3.0 (`GLSL ES 300 es`).** Сферическая планета с картой высот, солнечным бликом океанов, ночными огнями городов и объёмным атмосферным ореолом.
- **Текстуры и каталоги NASA в 4K.** Карты `Blue Marble`, ночная Земля `Black Marble`, панорама Млечного Пути `SVS #4851` и рельеф Луны `LRO` упакованы без сжатия потерь в KTX1/ETC2 с 13 уровнями mip-маппинга.
- **Живая облачность с метеоспутников.** Опциональный бесплатный режим подгружает свежие глобальные снимки облаков **EUMETSAT** и **NASA EOSDIS GIBS** с плавным ветровым смещением.
- **Точное звёздное небо над вашим городом.** До **90 810 звёзд** из офлайн-каталогов **Yale BSC5** и **HYG v4.0** с расчётом звёздного времени `GMST / LMST` и прецессии J2000.
- **0% лишнего расхода батареи.** В фоне, под открытыми приложениями и на экране Always On Display цикл рендера и датчики полностью останавливаются (`0 FPS`).
- **Абсолютно чёрный космос `#000000`.** На OLED и AMOLED экранах пиксели космоса физически выключены.

---

## Три живых режима с мгновенным переключением

Переключайте режимы в настройках на лету. Приложение сразу выгружает неиспользуемые текстуры из видеопамяти (`VRAM`).

### 1. 3D Земля из космоса
- 4K-карта дневной поверхности **NASA Blue Marble**, ночные города **NASA Black Marble** и тёплый сумеречный пояс на реальной линии терминатора по UTC.
- Автоматический наклон камеры по вашей широте: для России и Евразии в центре кадра видно северное полушарие, а не пустой экватор.
- Свободный масштаб **30–150%** и выбор положения Земли на экране (центр, углы, верх, низ или ручные ползунки `X / Y`). При включении облаков планета автоматически увеличивается до **120%**.

### 2. Реальный звёздный планетарий
- Небо, которое действительно находится над вашими координатами прямо сейчас (`RA/Dec → Alt/Az`).
- Панорама **Млечного Пути** (`2048×1024`), выбор между каталогом **BSC5 (9 096 звёзд)** и **HYG (90 810 звёзд до `9.2m`)**, физический цвет спектра `B-V` и мягкое HDR-свечение.
- Живые положения **Венеры, Марса, Юпитера, Сатурна и Луны** с правильной фазой и ориентацией серпа к Солнцу.
- **Слой глубокого космоса:** Галактика Андромеды (`M31`), Туманность Ориона (`M42`), Плеяды (`M45`), БМО, ММО, Водоворот (`M51`), Лагуна (`M8`) и Скопление Геркулеса (`M13`) с объёмным параллаксом `1.35×` и локализованными подписями (RU / EN).

### 3. Земля + 3D-Луна + Звёзды
- Рельефная **3D-Луна** по данным миссии **NASA LRO** в приливном захвате к Земле, освещённая Солнцем в реальной текущей фазе с тонким голубым пепельным светом.
- Два масштаба орбиты: компактная (для красивого кадра) и дальняя (масштабная).
- Луну можно отключить одним переключателем с немедленным освобождением видеопамяти.

---

## Живые облака со спутников и офлайн 3D-облака

1. **Базовый офлайн-режим (по умолчанию, 0 байт трафика):** бесшовный процедурный 3D FBM-шум прямо на сфере с искажением потоков. Без швов на полюсах и меридиане `±180°`, с мягкими тенями на материках и приглушением огней городов.
2. **Pro-режим спутниковой погоды (бесплатно, по вашему согласию):** глобальная карта реальных облаков по данным геостационарных спутников **EUMETSAT** (`clouds.matteason.co.uk`) с резервным каналом **NASA EOSDIS GIBS** (`MODIS_Terra_Cloud_Fraction_Day`). Поддерживает плавный переход между кадрами, ветровой сдвиг и кэш с `ETag` (`304 Not Modified`).
3. **Выкл:** облачный слой и его шейдеры полностью выгружаются из памяти.

---

## Честный 3D-параллакс (MagSafe / Qi2) и управление наклоном

- **Двухуровневая глубина:** планета смещается с коэффициентом `1.00×`, а звёздный купол позади с коэффициентом `0.28×`.
- **Защита от магнитов:** каскад сенсоров `GAME_ROTATION_VECTOR → ROTATION_VECTOR → GYROSCOPE` работает без магнитометра на основном канале, поэтому магнитные чехлы и держатели MagSafe/Qi2 не уводят горизонт.
- **Автоцентрирование хвата:** за 4 секунды картина мягко возвращается к удобному углу обзора.
- **Режим `Tilt-Spin`:** в декоративном режиме наклон телефона влево и вправо ускоряет, замедляет или разворачивает вращение Земли в обратную сторону.

---

## Android 16 и Samsung One UI 8.0

- **Энергосбережение и LTPO 1–120 Гц:** честный пейсинг `30 / 60 FPS` через `EGL14 + Choreographer` без холостого рендера на 120 Гц. При системном режиме энергосбережения автоматически включается профиль `30 FPS` и облегчённый шейдер облаков.
- **Надёжные переходы `AOD ↔ Lock Screen ↔ Home Screen`:** приложение спокойно переживает многократную пересоздаваемость поверхности в One UI 8.0 без сброса на стоковые обои.
- **Готовность к 16 KB страницам памяти:** чистый Kotlin + OpenGL ES 3.0, **0 нативных `.so`-файлов** внутри APK.
- **Закреплённое живое превью в настройках:** верхняя треть экрана всегда показывает результат в экономичном режиме `1K / 30 FPS`, пока нижние две трети плавно прокручиваются.
- **Тема One UI 8:** нейтральный графитовый фон и тёплый янтарный акцент терминатора (`#E5A94E`), светлая тема и опциональный **Material You** (Android 12–16). Полная локализация RU / EN.

---

## Приватность и разрешения

Приложение не содержит рекламы, трекеров и своих серверов. Все функции бесплатны.

| Разрешение | Когда используется | Зачем нужно |
| :--- | :--- | :--- |
| `ACCESS_COARSE_LOCATION` | Только при нажатии **«Определить один раз»** в настройках | Локальный расчёт наклона Земли и звёздного неба. Координата округляется до `0.05°`, в фоне не опрашивается и никуда не отправляется |
| `INTERNET` | Только после явного согласия в диалоге **Pro-облаков** | Загрузка карт облачности по `HTTPS` (`usesCleartextTraffic="false"`) с `clouds.matteason.co.uk` и `gibs.earthdata.nasa.gov` |

Подробности описаны в [PRIVACY_POLICY.md](PRIVACY_POLICY.md).

---

## Установка и сборка из исходников

### Готовый APK
Скачайте подписанный установочный файл `app-release-signed.apk` из раздела [Releases](https://github.com/demon-dn/instant-3d-Earth-Wallpaper/releases/latest) (требуется Android 10 / API 29 или выше).

### Локальная сборка

**Требования:** JDK 21, Android SDK API 36.

```bash
# Linux / macOS
chmod +x gradlew
./gradlew testDebugUnitTest lintDebug assembleDebug assembleRelease
```

```powershell
# Windows (PowerShell, portable JDK 21 + Android SDK API 36)
powershell -ExecutionPolicy Bypass -File tools/setup_local_sdk.ps1
powershell -ExecutionPolicy Bypass -File scripts/gradlew-win.ps1 --no-daemon testDebugUnitTest lintDebug assembleDebug assembleRelease
```

### Структура публичного репозитория

```text
instant-3d-Earth-Wallpaper/
├── .github/workflows/android-ci.yml   # CI: аудит 22 шейдеров, 2 разрешений, 0 .so, тесты, lint, сборка
├── app/                               # Исходный код Kotlin, шейдеры GLSL ES 300 es, KTX1 и STR1 ассеты
├── scripts/gradlew-win.ps1            # Скрипт сборки под Windows
├── tools/                             # Генераторы KTX1/ETC2 текстур NASA и бинарных каталогов звёзд STR1
├── ATTRIBUTION.md                     # Источники и лицензии NASA, Yale BSC5, HYG, EUMETSAT
├── LICENSE                            # Полный текст GNU GPL v3.0
├── NOTICE                             # Обязательная атрибуция и ссылка на github.com/demon-dn (GPL-3.0 §7)
└── PRIVACY_POLICY.md                  # Политика конфиденциальности (RU / EN)
```

---

## English Overview — Instant 3D Earth Live Wallpaper

**Instant 3D Earth Wallpaper** is a free, open-source (**GNU GPL v3.0**) native Android live wallpaper built with **Kotlin, OpenGL ES 3.0 (`GLSL ES 300 es`), and Jetpack Compose (Material 3)**. Designed for **Android 10–16 (API 29–36)** and **Samsung One UI 8.0**.

- **True GPU 3D, not 2.5D parallax or video loops:** real-time spherical rendering with 4K **NASA Blue Marble**, night city lights (**Black Marble**), ocean specular sheen, Rayleigh atmosphere, and pure `#000000` OLED deep space.
- **Live geostationary satellite weather clouds (opt-in, free):** global cloud cover from **EUMETSAT** (`clouds.matteason.co.uk`) with **NASA EOSDIS GIBS** fallback, `ETag` disk caching, cross-fading, and wind drift. Plus a seamless **100% offline 3D FBM procedural cloud mode** with surface shadows.
- **Real-time 90,810-star planetarium:** accurate sky above your coordinates (`GMST/LMST` + J2000 precession), **NASA SVS Milky Way**, offline **Yale BSC5 (9,096)** and **HYG v4.0 (90,810)** binary `STR1` star catalogs, live planets (Venus, Mars, Jupiter, Saturn), deep-sky objects (`M31`, `M42`, `M45`, `M51`, `M8`, `M13`) with RU/EN GL labels, and a tidally-locked **3D NASA LRO Moon** in real lunar phase.
- **Zero wasted battery & MagSafe-safe parallax:** `0 FPS` and stopped sensors when hidden or on AOD, LTPO `30/60 FPS` frame pacing, automatic Battery Saver cap, `0` native `.so` libraries (Android 16 **16 KB page size** ready), and `GAME_ROTATION_VECTOR` gyro cascade immune to magnetic mounts.
- **Privacy first:** zero ads, zero trackers, zero subscriptions. Only two optional permissions (`ACCESS_COARSE_LOCATION` one-shot button, `INTERNET` opt-in HTTPS for satellite clouds). See [PRIVACY_POLICY.md](PRIVACY_POLICY.md).

---

## Автор, источники данных и лицензия

- **Автор и разработчик:** **DemonDN** — **[https://github.com/demon-dn](https://github.com/demon-dn)**
- **Лицензия кода:** **GNU General Public License v3.0 ([LICENSE](LICENSE))** с дополнительными условиями **[NOTICE](NOTICE)** (раздел 7 GPL-3.0). Распространение и модификация разрешены бесплатно при условии сохранения открытого кода под GPL-3.0 и видимой активной ссылки на **[github.com/demon-dn](https://github.com/demon-dn)**.
- **Открытые данные и атрибуция:** текстуры Земли, Луны и Млечного Пути NASA (Public Domain; проект не аффилирован с NASA), **Yale BSC5** (Public Domain), **HYG Database v4.0** (CC BY-SA 4.0), облачные карты **Matt Eason** (CC0 1.0, *«Contains modified EUMETSAT data»*) и **NASA EOSDIS GIBS**. Подробная таблица ссылок: [ATTRIBUTION.md](ATTRIBUTION.md).
