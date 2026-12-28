# Instant 3D Earth Wallpaper

[![License: GPL v3](https://img.shields.io/badge/License-GPLv3-blue.svg)](LICENSE)
[![Android](https://img.shields.io/badge/Android-10--16%20%7C%20API%2029--36-3DDC84.svg?logo=android&logoColor=white)](https://developer.android.com)
[![OpenGL ES](https://img.shields.io/badge/Render-OpenGL%20ES%203.0-5586A4.svg)](app/src/main/assets/shaders)
[![16 KB Page Size](https://img.shields.io/badge/Android%2016-16%20KB%20Page%20Size-success.svg)](#android-1316-и-совместимость-с-оболочками)
[![Privacy](https://img.shields.io/badge/Ads%20%26%20Trackers-0-brightgreen.svg)](PRIVACY_POLICY.md)
[![Author](https://img.shields.io/badge/Author-github.com%2Fdemon--dn-E5A94E.svg)](https://github.com/demon-dn)

**Честные 3D живые обои планеты Земля, живая погода со спутников и реальный астрономический планетарий на GPU (OpenGL ES 3.0) для Android.**

Никакого плоского 2.5D-параллакса, склеенных картинок и зацикленных видеороликов, которые разряжают телефон. На экране работает настоящая трёхмерная сфера Земли с физическим светом, атмосферой Рэлея, тенями облаков и 90 810 реальными звёздами в истинном чёрном вакууме OLED `#000000`.

Бесплатно. Без рекламы, аналитики и подписок. С открытым исходным кодом.

![Instant 3D Earth Wallpaper — Земля, МКС, Тяньгун, Марс и звёзды](.github/assets/hero_earth_mars_stars.jpg)

**[Скачать APK v1.0.0 (GitHub Releases)](https://github.com/demon-dn/instant-3d-Earth-Wallpaper/releases/latest)** | **RuStore (скоро)** | **[История изменений (CHANGELOG)](CHANGELOG.md)** | **[Автор на GitHub: github.com/demon-dn](https://github.com/demon-dn)**

---

## Почему эти живые обои выделяются

Обычные «космические» обои крутят заранее отснятый MP4-файл или сдвигают два плоских слоя PNG. **Instant 3D Earth Wallpaper** считает каждый кадр в реальном времени прямо на видеоядре смартфона по честной астрономической математике:

- **Настоящее 3D на OpenGL ES 3.0 (`GLSL ES 300 es`).** Сферическая планета с картой высот, солнечным бликом океанов, ночными огнями городов и объёмным атмосферным ореолом.
- **Текстуры и каталоги NASA в 4K.** Карты `Blue Marble`, ночная Земля `Black Marble`, панорама Млечного Пути `SVS #4851` и рельеф Луны `LRO` упакованы без сжатия потерь в KTX1/ETC2 с 13 уровнями mip-маппинга.
- **Орбитальные станции МКС и «Тяньгун» в 3D (`v1.0.0`).** Над облаками Земли в реальном времени по баллистической модели **Vallado SGP4** летят трёхмерные миниатюры **МКС (`NORAD 25544`)** и **«Тяньгун» (`NORAD 48274`)** с ориентацией солнечных панелей к Солнцу, подсветкой `rim light / halo` и двухуровневым LOD.
- **Живая облачность с метеоспутников.** Опциональный бесплатный режим подгружает свежие глобальные снимки облаков **EUMETSAT** и **NASA EOSDIS GIBS** с плавным ветровым смещением.
- **Точное звёздное небо над вашим городом.** До **90 810 звёзд** из офлайн-каталогов **Yale BSC5** и **HYG v4.0** с расчётом звёздного времени `GMST / LMST` и прецессии J2000.
- **0% лишнего расхода батареи.** В фоне, под открытыми приложениями и на экране Always On Display цикл рендера и датчики полностью останавливаются (`0 FPS`).
- **Абсолютно чёрный космос `#000000`.** На OLED и AMOLED экранах пиксели космоса физически выключены.

---

## Четыре живых режима с мгновенным переключением

Переключайте режимы в настройках на лету. Приложение сразу выгружает неиспользуемые текстуры из видеопамяти (`VRAM`). Настройки режима «Марс» полностью изолированы (`mars_*`) и не меняют параметры Земли, Луны и планетария.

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

### 4. 3D Марс (Олимп, Фобос, Деймос и марсоходы)
- 4K-карта поверхности (`mars_albedo.ktx`, Solar System Scope CC BY 4.0 на основе данных NASA) и карта высот/нормалей **NASA PDS MGS MOLA MEGDR 16ppd** (`mars_norm_disp.ktx`), без облаков.
- **Вулкан Олимп** (`18.65° N, 226.2° E`) с 12× усилением нормалей, тёплым боковым rim light и приглушённой (`0.52`) локализованной подписью (RU / EN), аккуратно смещённой в сторону за пределы 600-км щита кальдеры.
- **Фобос и Деймос** — объёмные трёхосные спутники с кратером Стикни, мягким пылевым `Fresnel rim light`, сценическими наклонными орбитами (`1.26 R_Mars` / период `210 с` и `1.56 R_Mars` / период `480 с`) для регулярных пролётов перед диском Марса, приглушёнными подписями (`0.50`) и усиленным параллаксом переднего плана (`1.25×`).
- **Марсоходы** (`assets/catalogs/rovers.json`, обновлено `27.12.2026`): `Pathfinder`, `Spirit`, `Opportunity`, `Curiosity`, `Perseverance`, `Zhurong` (`20.05.2022`) и вертолёт `Ingenuity`. Отбраковка обратной полусферы, пульсация активных миссий (пауза в Battery Saver), при фокусе `< 14°` — плавная двухстрочная подпись `Имя` + дата последней связи `dd.MM.yyyy`. Опциональное обновление `Curiosity` / `Perseverance` через **NASA/JPL MMGIS** по HTTPS только после явного согласия (не чаще 1 раза в 24 ч).
- **Планеты Солнечной системы:** 8-планетные гео- и ареоцентрические эфемериды (включая Землю с Марса и кольца Сатурна) в виде мягких мини-дисков с автоскрытием при перекрытии 4 углов экрана.

---

## Орбитальные станции Земли: МКС и «Тяньгун» (`v1.0.0`, `versionCode = 6`)

В режимах **«Земля» (`EARTH`)** и **«Земля + Луна» (`EARTH_MOON_SPACE`)** поверх облаков и атмосферы работает слой околоземных орбитальных станций (при переключении в «Звёздное небо» или «Марс» станции не рендерятся, а их GPU-буферы освобождаются):

- **Две детальные low-poly 3D-миниатюры (`.glb`):**
  - **МКС (`ISS / ZARYA`, NORAD `25544`)** — главная ферма `S6..P6`, 8 поворотных крыльев солнечных батарей, радиаторы и гермомодули (`assets/models/iss.glb`, 1 252 треугольника), холодный бело-голубой контурный свет и ореол (`#9EE8FF`).
  - **«Тяньгун» (`CSS / TIANHE`, NORAD `48274`)** — T-образный силуэт модулей «Тяньхэ», «Вэньтянь» и «Мэнтянь» (`assets/models/tianhe.glb`, 926 треугольников), тёплый бело-янтарный контурный свет и ореол (`#FFD28A`).
  - Обе модели созданы процедурным генератором проекта (`tools/prepare_station_models.py`, суммарно `< 90 КБ`, лицензия **CC0 1.0 / GNU GPL v3.0**) и загружаются чистым Kotlin-ридером `GlbModelLoader` с CPU-кэшем при пересоздании GL-контекста.
- **Честная орбитальная механика Vallado SGP4:** аналитическая модель **SGP4 (Vallado et al., AIAA 2006-6753)** на чистом Kotlin вычисляет положение и вектор скорости по цепочке `TEME -> GMST -> ECEF -> WGS-84 Lat/Lon/Alt -> локальная 3D-СК Земли` (`r ≈ 1.066` для МКС и `r ≈ 1.061` для «Тяньгун»). Станции ориентируются в орбитальном базисе `LVLH` вдоль вектора скорости с плавным доворотом солнечных панелей к Солнцу, проходят честный `GL_DEPTH_TEST` за диском Земли и остаются заметными над облаками и на ночной стороне (в режиме Battery Saver пульсация halo отключается).
- **Скорость орбит `1×–10×` без скачков фазы:** по умолчанию `1×` соответствует реальному времени UTC. Ползунок `1×–10×` (`OrbitalTimeAccumulator`) плавно ускоряет только движение станций без рывков позиции (при `> 1×` в настройках выводится предупреждение, что положение станций отличается от текущего реального UTC; возврат на `1×` мягко доводит станции к истинной точке орбиты).
- **Двухуровневый LOD с гистерезисом и подписи:** при проекции на экран `< 6 px` (`5.5 ↔ 6.5 px`) станция рисуется лёгким аддитивным `billboard`-маячком без загрузки 3D-меша в `VRAM`, а при `>= 6 px` автоматически переключается на 3D-модель `.glb` с выбором размера (`Маленький / Средний / Большой`). При попадании станции в конус фокуса камеры плавно проявляется локализованная подпись (`МКС` / `ISS`, `Тяньгун` / `Tiangong`).
- **Источники TLE, 0 байт трафика по умолчанию и ограничения точности SGP4:**
  - Из коробки станции сразу работают полностью офлайн по встроенному набору `assets/tle/stations_fallback.tle` (публичные данные **Celestrak GP / US Space Force**, дата сборки `2026-12-28`, **0 байт сетевого трафика** без согласия).
  - По желанию в настройках можно включить онлайн-обновление TLE с `https://celestrak.org` (строго после явного согласия в диалоге, по `HTTPS` с `ETag` / `Last-Modified`, кэширование на **12 часов** в `filesDir`, запросы выполняются только при видимых обоях).
  - Точность аналитической модели SGP4 естественным образом снижается при устаревании TLE более чем на **7–14 дней** из-за колебаний плотности верхней атмосферы и плановых манёвров коррекции орбиты станций (при возрасте TLE `> 7 дней` карточка настроек показывает предупреждение и кнопку ручного обновления).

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

## Android 13–16 и совместимость с оболочками

- **Энергосбережение и LTPO 1–120 Гц:** честный пейсинг `30 / 60 FPS` через `EGL14 + Choreographer` без холостого рендера на 120 Гц. При системном режиме энергосбережения автоматически включается профиль `30 FPS` и облегчённый шейдер облаков.
- **Надёжные переходы `AOD ↔ Lock Screen ↔ Home Screen`:** приложение спокойно переживает многократное пересоздание поверхности без сброса на стоковые обои.
- **Готовность к 16 KB страницам памяти:** чистый Kotlin + OpenGL ES 3.0, **0 нативных `.so`-файлов** внутри APK.
- **Закреплённое живое превью в настройках:** верхняя треть экрана всегда показывает результат в экономичном режиме `1K / 30 FPS`, пока нижние две трети плавно прокручиваются.
- **Тема One UI 8:** нейтральный графитовый фон и тёплый янтарный акцент терминатора (`#E5A94E`), светлая тема и опциональный **Material You** (Android 12–16). Полная локализация RU / EN.

| Платформа / Оболочка | Совместимость | Особенности |
| :--- | :--- | :--- |
| **Android 16 (API 36) / One UI 8.0** | Полная | Нативные колбэки `WallpaperDescription`, 16 KB page size (`0 .so`), LTPO 30/60 FPS |
| **Android 15 (API 35) / One UI 7** | Полная | Удалён избыточный `onApplyWallpaper` для чистой ART AOT-верификации; 16 KB ready |
| **Android 14 (API 34) / One UI 6 / Pixel** | Полная | Безопасный доступ к `wallpaperFlags` (`UPSIDE_DOWN_CAKE`), адаптивные OEM-подсказки |
| **Android 13 (API 33) / One UI 5 / HyperOS / ColorOS** | Полная | `RECEIVER_NOT_EXPORTED` (`TIRAMISU`), `textureLod` в `mars.vert`; возможны OEM-лимиты AOD и журналов экрана блокировки |

---

## Приватность и разрешения

Приложение не содержит рекламы, трекеров и своих серверов. Все функции бесплатны.

| Разрешение | Когда используется | Зачем нужно |
| :--- | :--- | :--- |
| `ACCESS_COARSE_LOCATION` | Только при нажатии **«Определить один раз»** в настройках | Локальный расчёт наклона Земли и звёздного неба. Координата округляется до `0.05°`, в фоне не опрашивается и никуда не отправляется |
| `INTERNET` | Только после явного согласия в диалоге **Pro-облаков**, **марсоходов** или **орбит TLE** | Загрузка по `HTTPS` (`usesCleartextTraffic="false"`) карт облаков (`clouds.matteason.co.uk`, `gibs.earthdata.nasa.gov`), координат марсоходов (`mars.nasa.gov`, `<= 1` раз в 24 ч) или орбитальных элементов TLE МКС и «Тяньгун» (`celestrak.org`, `<= 1` раз в 12 ч) |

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
├── .github/
│   ├── assets/hero_earth_mars_stars.jpg # Главный промо-баннер (Земля, МКС, Тяньгун, Марс и звёзды)
│   └── workflows/android-ci.yml         # CI: аудит 36 шейдеров, 8 KTX, 2 STR1, rovers.json, 2 GLB, TLE, 2 разрешений, 0 .so
├── app/                                 # Исходный код Kotlin, шейдеры GLSL ES 300 es, KTX1, STR1, GLB и TLE ассеты
├── scripts/gradlew-win.ps1              # Скрипт сборки под Windows
├── tools/                               # Генераторы KTX1/ETC2 текстур NASA, каталогов STR1 и low-poly 3D-моделей станций (.glb)
├── ATTRIBUTION.md                       # Источники и лицензии NASA, Yale BSC5, HYG, EUMETSAT, Celestrak GP, GLB-моделей
├── CHANGELOG.md                         # История релизов и правила версионирования X.Y.Z
├── LICENSE                              # Полный текст GNU GPL v3.0
├── NOTICE                               # Обязательная атрибуция и ссылка на github.com/demon-dn (GPL-3.0 §7)
└── PRIVACY_POLICY.md                    # Политика конфиденциальности (RU / EN)
```

### Политика версионирования (`X.Y.Z`)

- **`X.y.z`** — добавление **новой планеты** (`1.0.0` → `2.0.0`).
- **`x.Y.z`** — добавление **новых функций к существующим планетам** (`1.0.0` → `1.1.0`).
- **`x.y.Z`** — **исправление ошибок, доработки и оптимизации** в текущей релизной версии (`1.0.0` → `1.0.1`).
- **`versionCode`** строго увеличивается для каждой новой подписанной сборки Android / RuStore (текущая: `6`).

---

## English Overview — Instant 3D Earth Live Wallpaper

**Instant 3D Earth Wallpaper** is a free, open-source (**GNU GPL v3.0**) native Android live wallpaper built with **Kotlin, OpenGL ES 3.0 (`GLSL ES 300 es`), and Jetpack Compose (Material 3)**. Designed for **Android 10–16 (API 29–36)** and **Samsung One UI 8.0**.

- **True GPU 3D, not 2.5D parallax or video loops:** real-time spherical rendering with 4K **NASA Blue Marble**, night city lights (**Black Marble**), ocean specular sheen, Rayleigh atmosphere, **3D Mars** (**MGS MOLA** Olympus Mons with side-shifted muted `0.52` label, scenic Phobos & Deimos flybys at `0.50` label alpha, and rover landing sites), and pure `#000000` OLED deep space.
- **3D ISS & Tiangong orbital miniatures (`v1.0.0`):** procedural low-poly Binary glTF 2.0 models `iss.glb` (**NORAD `25544`**, `#9EE8FF` rim/halo) and `tianhe.glb` (**NORAD `48274`**, `#FFD28A` rim/halo, **CC0 1.0 / GNU GPL v3.0**) propagated in real time via pure-Kotlin **Vallado 2006 SGP4** (`TEME -> GMST -> ECEF -> WGS-84 -> 3D`) in `EARTH` and `EARTH_MOON_SPACE` modes, with 2-level hysteresis LOD (`< 6 px` billboard vs `>= 6 px` 3D `.glb`), jump-free `1×–10×` speed (`> 1×` non-realtime notice), bundled offline **Celestrak GP / US Space Force** `stations_fallback.tle` (`0` network bytes by default), opt-in `12h` HTTPS TLE caching (`celestrak.org`), and `> 7–14` day SGP4 staleness indicator.
- **Live geostationary satellite weather clouds (opt-in, free):** global cloud cover from **EUMETSAT** (`clouds.matteason.co.uk`) with **NASA EOSDIS GIBS** fallback, `ETag` disk caching, cross-fading, and wind drift. Plus a seamless **100% offline 3D FBM procedural cloud mode** with surface shadows.
- **Real-time 90,810-star planetarium:** accurate sky above your coordinates (`GMST/LMST` + J2000 precession), **NASA SVS Milky Way**, offline **Yale BSC5 (9,096)** and **HYG v4.0 (90,810)** binary `STR1` star catalogs, live planets (Venus, Mars, Jupiter, Saturn), deep-sky objects (`M31`, `M42`, `M45`, `M51`, `M8`, `M13`) with RU/EN GL labels, and a tidally-locked **3D NASA LRO Moon** in real lunar phase.
- **Zero wasted battery & MagSafe-safe parallax:** `0 FPS` and stopped sensors when hidden or on AOD, LTPO `30/60 FPS` frame pacing, automatic Battery Saver cap, `0` native `.so` libraries (Android 16 **16 KB page size** ready), and `GAME_ROTATION_VECTOR` gyro cascade immune to magnetic mounts.
- **Privacy first:** zero ads, zero trackers, zero subscriptions, `0` network bytes out of the box. Only two optional permissions (`ACCESS_COARSE_LOCATION` one-shot button, `INTERNET` opt-in HTTPS for satellite clouds, Mars rover waypoints, or Celestrak TLEs). See [PRIVACY_POLICY.md](PRIVACY_POLICY.md).

---

## Автор, источники данных и лицензия

- **Автор и разработчик:** **DemonDN** — **[https://github.com/demon-dn](https://github.com/demon-dn)**
- **Лицензия кода:** **GNU General Public License v3.0 ([LICENSE](LICENSE))** с дополнительными условиями **[NOTICE](NOTICE)** (раздел 7 GPL-3.0). Распространение и модификация разрешены бесплатно при условии сохранения открытого кода под GPL-3.0 и видимой активной ссылки на **[github.com/demon-dn](https://github.com/demon-dn)**.
- **Открытые данные и атрибуция:** текстуры Земли, Луны, Млечного Пути и рельеф Марса MOLA — NASA (Public Domain; проект не аффилирован с NASA), альбедо Марса — Solar System Scope (CC BY 4.0), **Yale BSC5** (Public Domain), **HYG Database v4.0** (CC BY-SA 4.0), орбитальные элементы TLE станций МКС и «Тяньгун» — **Celestrak GP / US Space Force**, low-poly 3D-модели `iss.glb` и `tianhe.glb` — процедурная геометрия проекта (**CC0 1.0 / GNU GPL v3.0**), облачные карты **Matt Eason** (CC0 1.0, *«Contains modified EUMETSAT data»*) и **NASA EOSDIS GIBS**. Подробная таблица ссылок: [ATTRIBUTION.md](ATTRIBUTION.md).
