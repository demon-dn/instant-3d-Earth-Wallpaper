# Instant 3D Earth Wallpaper

[![License: GPL v3](https://img.shields.io/badge/License-GPLv3-blue.svg)](LICENSE)
[![Release](https://img.shields.io/badge/Release-v1.1.0-E5A94E.svg)](https://github.com/demon-dn/instant-3d-Earth-Wallpaper/releases/latest)
[![Android](https://img.shields.io/badge/Android-10--16%20%7C%20API%2029--36-3DDC84.svg?logo=android&logoColor=white)](https://developer.android.com)
[![OpenGL ES](https://img.shields.io/badge/Render-OpenGL%20ES%203.0-5586A4.svg)](app/src/main/assets/shaders)
[![16 KB Page Size](https://img.shields.io/badge/Android%2016-16%20KB%20Page%20Size-success.svg)](#батарея-параллакс-и-совместимость-с-android-1016)
[![Privacy](https://img.shields.io/badge/Ads%20%26%20Trackers-0-brightgreen.svg)](PRIVACY_POLICY.md)
[![Author](https://img.shields.io/badge/Author-github.com%2Fdemon--dn-E5A94E.svg)](https://github.com/demon-dn)

**3D живые обои планеты Земля, Марс, орбитальные станции МКС и «Тяньгун», спутниковая погода с ночными молниями и реальный звёздный планетарий для Android на OpenGL ES 3.0.**

На экране вашего смартфона в реальном времени вращается трёхмерная сфера Земли с 4K-текстурами NASA, солнечным бликом на океанах, огнями ночных городов и живыми облаками со спутников. Видеоядро считает каждый кадр по астрономическим формулам, а космос остаётся абсолютно чёрным (`#000000`). На OLED и AMOLED экранах тёмные пиксели не светятся и не расходуют заряд.

В одном приложении работают четыре режима: 3D Земля со станциями МКС и «Тяньгун», звёздное небо над вашим городом, связка «Земля + 3D-Луна» и рельефный 3D Марс с марсоходами. Приложение бесплатное и открыто под лицензией GNU GPL v3.0. Внутри нет рекламы, трекеров и подписок.

![Instant 3D Earth Wallpaper: 3D Земля, МКС, Тяньгун, Марс и звёздное небо](.github/assets/hero_earth_mars_stars.jpg)

**[Скачать APK v1.1.0 (GitHub Releases)](https://github.com/demon-dn/instant-3d-Earth-Wallpaper/releases/latest)** · **[История изменений](CHANGELOG.md)** · **[Приватность](PRIVACY_POLICY.md)** · **[English Overview](#english-overview)**

---

## Что нового и улучшено в версии 1.1.0

Обновление `1.1.0` расширяет режимы «Земля» и «Земля + Луна». Все новые визуальные слои выключены по умолчанию и работают локально на смартфоне. Они не расходуют трафик (`0` байт) и не грузят лишние текстуры в видеопамять, поэтому при базовых настройках батарея держится так же, как в `v1.0.0`.

### Живая динамика облаков (`NEW`)
В спутниковом режиме реальная карта облачности движется по глобальным поясам ветров. Пассаты тянут фронты вдоль экватора, западный перенос закручивает циклоны в умеренных широтах, а ближе к полюсам потоки постепенно затухают. В базовом офлайн-режиме процедурные облака перетекают через 3D-вихри и синхронно отбрасывают тени на материки. Когда включается системное энергосбережение, рендер сам переходит на лёгкий расчёт ветра.

### Объёмные грозовые облака (`NEW`)
Днём и вдоль линии рассвета и заката плотные ядра крупных циклонов получают мягкую серо-синюю глубину и собственное затенение. Обычная облачность при этом остаётся ярко-белой, и планета не темнеет целиком. Эффект работает со спутниковой картой и с офлайн-облаками.

### Естественные молнии на ночной стороне (`NEW`)
Над ночными грозовыми очагами вспыхивают одиночные разряды без искусственной сетки и монотонного мерцания. Каждая вспышка даёт `2–4` затухающих повторных импульса, разветвляется, подсвечивает ночные облака изнутри и отражается мягким отблеском на воде океана. Очаги привязаны к облачному покрову в обоих режимах и смещаются вместе с ветром. В настройках вы выбираете интенсивность (`Низкая`, `Средняя`, `Высокая`), размер вспышек (`Маленький`, `Средний`, `Большой`) и отдельно включаете ветвление, подсветку облаков или случайные вспышки, если спутниковый кэш ещё не успел загрузиться. В режиме энергосбережения одновременно вспыхивает не больше двух очагов.

### Оптический телезум «Земля + Луна» до 260% (`NEW`)
В режиме «Земля + Луна» появился собственный ползунок масштаба от `30%` до `260%`, который не меняет размер одиночной Земли (`30–150%`). Когда вы сильно приближаете планету, камера держит безопасную дистанцию и плавно сужает угол обзора, а звёздный купол позади сохраняет естественную перспективу. На `260%` Земля заполняет экран, Млечный Путь не растягивается, а 3D-Луна пролетает перед диском планеты целиком и не обрезается.

---

## Четыре режима живых обоев

Режимы переключаются в настройках на лету. Когда вы выбираете новую сцену, приложение сразу выгружает ненужные текстуры из видеопамяти. Настройки Марса полностью отделены (`mars_*`) и не сбивают параметры Земли, Луны или планетария.

### 1. 3D Земля из космоса и орбитальные станции
Поверхность Земли строится по 4K-текстурам **NASA Blue Marble** днём и **NASA Black Marble** ночью, с картой высот, солнечным бликом на океанах и тёплой сумеречной полосой на реальной линии терминатора по UTC. Камера автоматически наклоняется по вашей широте, поэтому жители России и Евразии видят в центре кадра северное полушарие, а не пустой океан у экватора. Масштаб регулируется от `30%` до `150%` (с включёнными облаками планета автоматически увеличивается до `120%`), а положение Земли можно задать готовым пресетом или ползунками `X / Y`.

Над облаками в реальном времени по баллистической модели **Vallado SGP4** летят 3D-миниатюры **МКС (`NORAD 25544`)** и **«Тяньгун» (`NORAD 48274`)**. Станции поворачивают солнечные панели к Солнцу, уходят за горизонт Земли с честным тестом глубины, подсвечиваются тонким ореолом (`#9EE8FF` у МКС и `#FFD28A` у «Тяньгун») и плавно показывают подпись в центре кадра. Когда станция далеко, рендер автоматически заменяет 3D-модель лёгким маячком и экономит видеопамять. Скорость орбит настраивается от `1×` (реальное время UTC) до `10×` без скачков. Из коробки станции работают офлайн по встроенному набору TLE (`0` байт трафика), а после вашего согласия могут обновлять орбиты с `celestrak.org` раз в 12 часов.

### 2. Спутниковая погода и офлайн-облака
По умолчанию работают процедурные 3D-облака прямо на сфере без швов на полюсах, с мягкими тенями на суше и приглушением городских огней (`0` байт трафика). Бесплатный **Pro-режим** загружает актуальную глобальную карту облачности с геостационарных спутников **EUMETSAT** (`clouds.matteason.co.uk`) с резервным каналом **NASA EOSDIS GIBS**, хранит кэш с проверкой `ETag` (`304 Not Modified`) и плавно сменяет кадры. Сетевые запросы запускаются только после вашего явного согласия в диалоге. Поверх любого облачного режима можно включить динамику ветров, грозовые ядра и ночные молнии из `v1.1.0`, либо полностью отключить облака и освободить видеопамять.

### 3. Реальный звёздный планетарий и 3D-Луна
Режим звёздного неба рассчитывает реальную картину над вашими координатами прямо сейчас (`RA/Dec` в `Alt/Az`, звёздное время `GMST / LMST` и прецессия J2000). Внутри встроены панорама **Млечного Пути NASA (`2048×1024`)**, офлайн-каталоги **Yale BSC5 (9 096 звёзд)** и **HYG v4.0 (90 810 звёзд до `9.2m`)** с настоящими спектральными цветами, живые положения планет Солнечной системы и объекты глубокого космоса: Галактика Андромеды (`M31`), Туманность Ориона (`M42`), Плеяды (`M45`), БМО, ММО, Водоворот (`M51`), Лагуна (`M8`) и Скопление Геркулеса (`M13`) с подписями на русском и английском языках.

В режиме **«Земля + Луна + Звёзды»** вокруг планеты обращается рельефная **3D-Луна** по данным миссии **NASA LRO**. Она повёрнута к Земле одной стороной, отражает Солнце в реальной текущей фазе с лёгким голубым пепельным светом и поддерживает два варианта орбиты (компактную для красивого кадра и дальнюю). Вместе с оптическим телезумом `30–260%` из `v1.1.0` можно сделать Землю максимально крупной или отключить Луну одним переключателем.

### 4. 3D Марс: вулкан Олимп, Фобос, Деймос и марсоходы
Режим Марса собирает планету из 4K-текстуры поверхности и карты высот **NASA PDS MGS MOLA** без облаков. Вулкан **Олимп** (`18.65° N, 226.2° E`) выделяется усиленным рельефом, тёплой боковой подсветкой и аккуратной подписью в стороне от кальдеры. Перед диском Марса по наклонным орбитам регулярно пролетают объёмные спутники **Фобос** с кратером Стикни и **Деймос**, а в марсианском небе видны планеты Солнечной системы, включая Землю и кольца Сатурна.

На поверхности отмечены посадочные точки и позиции марсоходов `Pathfinder`, `Spirit`, `Opportunity`, `Curiosity`, `Perseverance`, `Zhurong` и вертолёта `Ingenuity`. Активные миссии мягко пульсируют, а в энергосбережении пульсация ставится на паузу. Когда ровер поворачивается к камере, появляется подпись с названием и датой последней связи. Если вы разрешите сетевую синхронизацию, координаты `Curiosity` и `Perseverance` обновляются с **NASA/JPL MMGIS** по HTTPS не чаще раза в сутки.

---

## Батарея, параллакс и совместимость с Android 10–16

**Энергосбережение и LTPO 1–120 Гц.** Как только вы открываете приложение, гасите экран или смартфон переходит в Always On Display, цикл рендера и сенсоры полностью останавливаются (`0 FPS`). На LTPO-экранах обои держат стабильные `30` или `60 FPS` через `EGL14 + Choreographer` без лишней отрисовки на 120 Гц, а при системном режиме энергосбережения автоматически переходят на экономичный профиль `30 FPS`.

**3D-параллакс без помех от MagSafe и Qi2.** При наклоне смартфона планета и звёздный купол смещаются на разную глубину (`1.00×` и `0.28×`), а через 4 секунды картинка мягко выравнивается под текущий хват. Основной канал датчиков (`GAME_ROTATION_VECTOR`) работает без магнитометра, поэтому магнитные чехлы и держатели не уводят горизонт. В декоративном режиме `Tilt-Spin` наклон влево и вправо ускоряет, замедляет или разворачивает вращение планеты.

**Настройки и Android 16.** Верхняя треть экрана настроек закреплена под экономичное живое превью (`1K / 30 FPS`), пока вы листаете параметры снизу. Интерфейс оформлен в тёмном графите с янтарным акцентом терминатора (`#E5A94E`), поддерживает светлую тему, опциональный Material You и русский/английский языки. Приложение написано на чистом Kotlin и OpenGL ES 3.0 (`GLSL ES 300 es`) без нативных `.so`-библиотек, поэтому полностью совместимо со страницами памяти **16 KB** в Android 16.

| Платформа и оболочка | Статус | Подробности |
| :--- | :--- | :--- |
| **Android 16 (API 36) / One UI 8.0** | Полная поддержка | Нативный `WallpaperDescription`, 16 KB page size (`0 .so`), стабильные переходы AOD / Lock / Home |
| **Android 15 (API 35) / One UI 7** | Полная поддержка | Чистая AOT-верификация ART, 16 KB ready, адаптивные подсказки |
| **Android 14 (API 34) / One UI 6 / Pixel** | Полная поддержка | Безопасная работа с `wallpaperFlags`, динамические цвета `WallpaperColors` |
| **Android 13 (API 33) / One UI 5 / HyperOS / ColorOS** | Полная поддержка | `RECEIVER_NOT_EXPORTED`, адаптивные подсказки под лимиты OEM на экране блокировки |
| **Android 10–12 (API 29–32)** | Базовая поддержка | Полный 3D-рендер OpenGL ES 3.0, звёздный планетарий, облака, МКС и Марс |

---

## Приватность и разрешения

Из коробки приложение работает полностью офлайн и передаёт `0` байт по сети. Внутри нет рекламы, аналитики, регистрации и серверов разработчика.

| Разрешение | Когда запрашивается | Зачем нужно |
| :--- | :--- | :--- |
| `ACCESS_COARSE_LOCATION` | Только когда вы вручную нажимаете **«Определить один раз»** в настройках | Локально наклоняет Землю и строит звёздное небо под ваш город. Координата округляется до `0.05°`, в фоне не опрашивается и никуда не отправляется |
| `INTERNET` | Только после явного согласия в диалоге **Pro-облаков**, **марсоходов** или **орбит TLE** | Загружает по `HTTPS` (`usesCleartextTraffic="false"`) облачные карты (`clouds.matteason.co.uk`, `gibs.earthdata.nasa.gov`), позиции марсоходов (`mars.nasa.gov`, до 1 раза в 24 ч) или TLE станций (`celestrak.org`, до 1 раза в 12 ч) |

Полный текст на русском и английском опубликован в [PRIVACY_POLICY.md](PRIVACY_POLICY.md).

---

## Установка и сборка из исходников

### Установка готового APK
Скачайте подписанный файл `app-release-signed.apk` со страницы [GitHub Releases](https://github.com/demon-dn/instant-3d-Earth-Wallpaper/releases/latest). Подходит любой смартфон с Android 10 (API 29) и выше.

### Локальная сборка
Понадобятся JDK 21 и Android SDK API 36.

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

### Структура репозитория

```text
instant-3d-Earth-Wallpaper/
├── .github/
│   ├── assets/hero_earth_mars_stars.jpg # Главный промо-баннер
│   └── workflows/android-ci.yml         # CI: тесты, lint и аудит APK (38 шейдеров, 0 .so, 2 разрешения)
├── app/                                 # Исходный код Kotlin, шейдеры GLSL ES 300 es, текстуры KTX1, каталоги STR1, модели GLB и TLE
├── scripts/gradlew-win.ps1              # Скрипт сборки под Windows
├── tools/                               # Скрипты подготовки текстур NASA (KTX1/ETC2), каталогов звёзд и 3D-моделей станций (.glb)
├── ATTRIBUTION.md                       # Источники и лицензии NASA, Yale BSC5, HYG, EUMETSAT, Celestrak GP
├── CHANGELOG.md                         # История релизов
├── LICENSE                              # Текст GNU GPL v3.0
├── NOTICE                               # Условия атрибуции (GPL-3.0 §7)
└── PRIVACY_POLICY.md                    # Политика конфиденциальности (RU / EN)
```

### Схема версий (`X.Y.Z`)
Первая цифра (`X.0.0`) растёт при добавлении новой планеты, вторая (`1.Y.0`) при добавлении новых функций для существующих планет, третья (`1.1.Z`) при исправлении ошибок и доработках. Для каждой подписанной сборки Android `versionCode` строго увеличивается (в `1.1.0` используется `versionCode = 9`).

---

## English overview

**Instant 3D Earth Wallpaper** is a free, open-source (**GNU GPL v3.0**) native Android live wallpaper built with **Kotlin**, **OpenGL ES 3.0 (`GLSL ES 300 es`)**, and **Jetpack Compose (Material 3)** for **Android 10–16 (API 29–36)** and **Samsung One UI 8.0**. Every frame renders directly on the GPU in pure `#000000` OLED deep space with zero ads, zero trackers, and zero subscriptions.

### What's new in v1.1.0
- **Cloud Wind Dynamics (`NEW`):** two-phase planetary advection across trade winds and mid-latitude westerlies for live satellite clouds (`Pro`), plus 3D curl swirls for offline procedural clouds (`Basic`), with automatic Battery Saver simplification.
- **Storm Clouds (`NEW`):** subtle slate-blue volumetric depth in dense convective cyclone cores during daytime and along the terminator while keeping regular clouds bright white.
- **Discrete Night-Side Lightning (`NEW`):** Poisson-timed individual flashes anchored to satellite or procedural clouds with `2–4` decaying return strokes, procedural SDF branching, synchronized inner cloud illumination, and ocean reflections. Includes intensity and flash-size presets, individual toggles, and a `<= 2` Battery Saver cap with zero per-frame allocations and zero extra network traffic.
- **Independent `30–260%` Earth + Moon Telephoto (`NEW`):** dedicated Earth scale slider for the Earth + Moon mode (`>= 5.00 R` safe camera distance, `FOV 46° -> 18°`, crisp `46°` starfield) so the 3D Moon transits cleanly in front of a full-screen Earth without near-plane clipping.

### Core features
- **4K 3D Earth & 3D ISS / Tiangong:** NASA Blue Marble, Black Marble city lights, Rayleigh atmosphere, and procedural low-poly **ISS (`NORAD 25544`)** and **Tiangong (`NORAD 48274`)** models propagated via pure-Kotlin **Vallado 2006 SGP4** (`1×–10×` jump-free speed, offline bundled TLE, opt-in 12h Celestrak HTTPS sync).
- **Live satellite weather & offline clouds:** opt-in free global cloud maps from **EUMETSAT** (`clouds.matteason.co.uk`) with **NASA EOSDIS GIBS** fallback and `ETag` disk caching, plus a 100% offline seamless 3D FBM cloud layer with surface shadows.
- **Real-time 90,810-star planetarium & 3D Moon:** accurate sky above your location (`GMST/LMST`, J2000 precession), NASA SVS Milky Way, offline **Yale BSC5 (9,096)** and **HYG v4.0 (90,810)** binary star catalogs, Solar System planets, deep-sky objects (`M31`, `M42`, `M45`, `M51`, `M8`, `M13`) with RU/EN labels, and a tidally-locked **3D NASA LRO Moon**.
- **3D Mars with Phobos, Deimos & Rovers:** 4K Mars albedo + **NASA MGS MOLA** elevation, Olympus Mons relief, scenic Phobos and Deimos transits, and landing sites for `Pathfinder`, `Spirit`, `Opportunity`, `Curiosity`, `Perseverance`, `Zhurong`, and `Ingenuity` (opt-in 24h NASA/JPL MMGIS sync).
- **Battery, MagSafe & Privacy:** `0 FPS` and stopped sensors when hidden or on AOD, LTPO `30/60 FPS` pacing, `GAME_ROTATION_VECTOR` gyro parallax immune to magnetic mounts, `0` native `.so` libraries (Android 16 **16 KB page size** ready), `0` network bytes out of the box, and only two optional permissions (`ACCESS_COARSE_LOCATION` one-shot button and opt-in `INTERNET` over HTTPS).

---

## Лицензия и источники данных

- **Разработчик:** **DemonDN** ([github.com/demon-dn](https://github.com/demon-dn))
- **Лицензия:** **GNU General Public License v3.0** ([LICENSE](LICENSE)) с дополнительными условиями ([NOTICE](NOTICE), раздел 7 GPL-3.0). Свободное распространение и модификация разрешены при сохранении открытого кода под GPL-3.0 и видимой активной ссылки на [github.com/demon-dn](https://github.com/demon-dn).
- **Открытые данные:** текстуры Земли, Луны, Млечного Пути и рельеф Марса MOLA предоставлены **NASA** (Public Domain; проект не аффилирован с NASA), альбедо Марса подготовлено **Solar System Scope** (CC BY 4.0), звёздные каталоги взяты из **Yale BSC5** (Public Domain) и **HYG Database v4.0** (CC BY-SA 4.0), орбитальные данные TLE публикуются **Celestrak GP / US Space Force**, low-poly 3D-модели `iss.glb` и `tianhe.glb` сгенерированы внутри проекта (**CC0 1.0 / GNU GPL v3.0**), облачные карты предоставлены **Matt Eason** (CC0 1.0, *«Contains modified EUMETSAT data»*) и **NASA EOSDIS GIBS**. Полный список ссылок собран в [ATTRIBUTION.md](ATTRIBUTION.md).
