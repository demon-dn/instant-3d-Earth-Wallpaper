# Политика конфиденциальности / Privacy Policy

**Приложение:** Instant 3D Earth Live Wallpaper (`com.ecosystem.earthwallpaper`)  
**Разработчик:** DemonDN ([github.com/demon-dn](https://github.com/demon-dn))
**Репозиторий:** [github.com/demon-dn/instant-3d-Earth-Wallpaper](https://github.com/demon-dn/instant-3d-Earth-Wallpaper)
**Дата вступления в силу:** 29 декабря 2026 г.
**Версия приложения:** 1.1.0 (`versionCode = 9`)

---

## 1. Общие положения

**Instant 3D Earth Live Wallpaper** представляет собой бесплатные 3D живые обои с открытым исходным кодом (лицензия GNU GPL v3.0). Приложение:

- **не содержит** рекламных SDK, трекеров и систем аналитики;
- **не требует** регистрации, учётной записи или ввода персональных данных;
- **не передаёт** данные пользователей на серверы разработчика.

## 2. Какие разрешения использует приложение

Приложение запрашивает два строго опциональных системных разрешения. Все базовые функции работают без них.

### 2.1. Приблизительное местоположение (`android.permission.ACCESS_COARSE_LOCATION`)

- **Когда запрашивается:** исключительно при ручном нажатии пользователем кнопки **«Определить один раз»** в настройках после показа поясняющего диалога.
- **Зачем нужно:** локально рассчитать наклон 3D-Земли и точное положение звёздного неба над городом пользователя.
- **Как обрабатывается:** координата запрашивается однократно (фоновые слушатели GPS отсутствуют), округляется до точности `0.05°` (~5 км) и сохраняется только локально на устройстве в хранилище настроек `AndroidX DataStore`.
- **Передача данных:** координаты **никогда не отправляются по сети** и недоступны третьим лицам.
- **Отказ от разрешения:** при отказе приложение работает полноценно на основе часового пояса устройства, пресетов городов или ручных ползунков широты и долготы.

### 2.2. Доступ в интернет (`android.permission.INTERNET`)

- **Когда используется:** по умолчанию отключён (**0 байт сетевого трафика** из коробки). Сетевые запросы запускаются исключительно после явного согласия пользователя в соответствующем диалоге при включении **Pro-облаков со спутника**, **онлайн-синхронизации марсоходов** или **онлайн-обновления орбит TLE станций МКС и «Тяньгун»**.
- **Зачем нужно:** загрузка открытых глобальных карт облачного покрова Земли, опциональных актуальных координат активных марсоходов NASA и публичных орбитальных элементов TLE околоземных станций по защищённому протоколу `HTTPS` (`usesCleartextTraffic="false"`).
- **Внешние хосты (строгий список):**
  1. `https://clouds.matteason.co.uk` (Matt Eason `live-cloud-maps`, лицензия CC0 1.0, содержит модифицированные данные EUMETSAT);
  2. `https://gibs.earthdata.nasa.gov` (резервный источник NASA EOSDIS GIBS, слой `MODIS_Terra_Cloud_Fraction_Day`);
  3. `https://mars.nasa.gov` (опциональное обновление позиций `Curiosity` и `Perseverance` через публичный GeoJSON NASA/JPL MMGIS, не чаще 1 раза в 24 часа только при видимых обоях в режиме «Марс»);
  4. `https://celestrak.org` (опциональное обновление публичных орбитальных элементов TLE станций МКС и «Тяньгун» через Celestrak GP, не чаще 1 раза в 12 часов только при видимых обоях в режимах Земли после явного согласия пользователя; геолокация и персональные данные не отправляются).
- **Кэширование и данные:** загруженные изображения сохраняются локально в `cacheDir/clouds` с проверкой `ETag` / `Last-Modified`, а обновления марсоходов и TLE станций — локально в `filesDir`. Новые функции версии `1.1.0` («Динамика облаков», «Грозовые облака», дискретная система «Молнии на ночной стороне» и оптический телезум «Земля + Луна» `30–260 %`) вычисляются строго локально на CPU/GPU смартфона (переиспользуя уже загруженный локальный облачный кэш) и **не создают никаких дополнительных сетевых запросов** (`0` байт дополнительного трафика). Приложение не отправляет на внешние серверы координаты пользователя, рекламные идентификаторы или иные персональные данные. Сторонние серверы могут обрабатывать техническую информацию сетевого запроса (IP-адрес) в рамках стандартного протокола HTTPS.

## 3. Хранение и удаление данных

Все настройки (выбранный режим, масштаб, позиция, часовой пояс или округлённые координаты, статус согласия на сеть) хранятся исключительно в памяти устройства. Вы можете полностью удалить их в любой момент:

1. кнопкой **«Сбросить к значениям по умолчанию»** внутри настроек приложения;
2. через системное меню Android: **Настройки → Приложения → Earth 3D Wallpaper → Память → Очистить данные**;
3. удалением приложения с устройства.

## 4. Дети и возрастные ограничения

Приложение не собирает персональные данные пользователей любого возраста и подходит для аудитории **0+**.

## 5. Изменения политики

Актуальная версия документа всегда доступна по постоянному адресу в официальном репозитории проекта и на сайте разработчика.

## 6. Контакты разработчика

- **Профиль разработчика:** [https://github.com/demon-dn](https://github.com/demon-dn)
- **Исходный код и вопросы:** [https://github.com/demon-dn/instant-3d-Earth-Wallpaper/issues](https://github.com/demon-dn/instant-3d-Earth-Wallpaper/issues)

---

## English Summary

**Instant 3D Earth Live Wallpaper** (`com.ecosystem.earthwallpaper`) is a free, open-source (GNU GPL v3.0) live wallpaper developed by **DemonDN** ([github.com/demon-dn](https://github.com/demon-dn)).

- **Zero ads, trackers, analytics, or developer servers.**
- **`ACCESS_COARSE_LOCATION` (optional, one-shot):** requested only when the user taps *Detect once* in Settings. Coordinates are rounded to `0.05°`, stored locally in `AndroidX DataStore` to orient the Earth and starfield, never polled in the background, and never sent over the network.
- **`INTERNET` (optional, HTTPS only, opt-in):** disabled by default (`0` bytes transmitted out of the box without explicit user consent; `v1.1.0` Cloud Dynamics, Storm Clouds, discrete Night-Side Lightning reusing the existing local cloud cache, and `30–260%` Earth+Moon telephoto run 100% locally on the device CPU/GPU with zero extra network requests). Activated only after explicit user consent for: (1–2) *Pro satellite clouds* (`https://clouds.matteason.co.uk`, `https://gibs.earthdata.nasa.gov`), (3) *Mars rover online sync* (`https://mars.nasa.gov` MMGIS GeoJSON, max once per `24h` while Mars wallpaper is visible), or (4) *Orbital station TLE sync* (`https://celestrak.org` Celestrak GP public TLEs for ISS & Tiangong, `<= 1` request per `12h` only while an Earth-mode wallpaper is visible and after explicit user consent), all with local `ETag` / `Last-Modified` caching. Zero location data, device identifiers, or personal data are sent.
- **Data deletion:** reset inside the app or clear app storage in Android settings.
- **Contact:** [https://github.com/demon-dn](https://github.com/demon-dn) | [GitHub Issues](https://github.com/demon-dn/instant-3d-Earth-Wallpaper/issues)
