# Attribution & Data Sources (`Earth3DWallpaper`)

All planetary and deep-space imagery bundled in `app/src/main/assets/textures/` is **100% Public Domain** imagery produced by **NASA Earth Observatory / Visible Earth / Scientific Visualization Studio (SVS) / Lunar Reconnaissance Orbiter (LRO)** (with NOAA ETOPO2 public-domain relief integrated in NASA SVS #3487).

Offline star catalogs bundled in `app/src/main/assets/catalogs/` use the **Yale Bright Star Catalog 5 (Public Domain)** and the **HYG Star Database v4.0 (CC BY-SA 4.0)**.

Optional **Pro cloud overlays** (Revision 0002, downloaded over HTTPS only after explicit user consent) use **Matt Eason's live-cloud-maps (CC0 1.0, built on EUMETSAT data)** with a **NASA EOSDIS GIBS** fallback — see "Live Cloud Data (Network)" below.

## Bundled Earth 4K Textures (`4096×2048`, KTX1 / ETC2, 13 Mip Levels)

| Asset File | Format | Source Dataset | Direct Source URL |
| :--- | :--- | :--- | :--- |
| `earth_day.ktx` | `GL_COMPRESSED_RGB8_ETC2` (`0x9274`) | **NASA Blue Marble: Next Generation** (July 2004, Topography & Bathymetry — Reto Stöckli / NASA GSFC, Public Domain) | https://assets.science.nasa.gov/content/dam/science/esd/eo/images/bmng/bmng-topography-bathymetry/july/world.topo.bathy.200407.3x5400x2700.jpg |
| `earth_night.ktx` | `GL_COMPRESSED_RGB8_ETC2` (`0x9274`) | **NASA Earth at Night / Black Marble 2016** (Suomi NPP VIIRS, Joshua Stevens & Miguel Román / NASA GSFC, Public Domain) | https://assets.science.nasa.gov/content/dam/science/esd/eo/images/imagerecords/144000/144898/BlackMarble_2016_3km.jpg |
| `earth_clouds.ktx` | `GL_COMPRESSED_RGB8_ETC2` (`0x9274`) | **NASA Blue Marble MODIS Cloud Map** (Terra MODIS, Reto Stöckli & Robert Simmon / NASA GSFC, Public Domain) | https://assets.science.nasa.gov/content/dam/science/esd/eo/content-feature/bluemarble/images/cloud_combined_2048.jpg |
| `earth_norm_spec.ktx` | `GL_COMPRESSED_RGBA8_ETC2_EAC` (`0x9278`) | Synthesized Tangent Normal (`R,G`), Ocean Specular Mask (`B`), and Land Height (`A`) from **NASA BMNG Base + Topography** & **NASA SVS #3487 Shaded Relief** (BMNG + NOAA ETOPO2, Public Domain) | https://assets.science.nasa.gov/content/dam/science/esd/eo/images/bmng/bmng-base/july/world.200407.3x5400x2700.jpg <br> https://assets.science.nasa.gov/content/dam/science/esd/eo/images/bmng/bmng-topography/july/world.topo.200407.3x5400x2700.jpg <br> https://assets.science.nasa.gov/content/dam/science/cds/svs/a000000/a003400/a003487/worldtopo4K.png |

## Bundled Space & Lunar Textures (KTX1 / ETC2)

| Asset File | Dimensions & Mips | Format | Source Dataset & License | Direct Source URL |
| :--- | :--- | :--- | :--- | :--- |
| `milky_way.ktx` | `2048×1024`, 12 mips | `GL_COMPRESSED_RGB8_ETC2` (`0x9274`) | **NASA SVS #4851 — Deep Star Maps 2020** (Ernie Wright / NASA Goddard Space Flight Center, aligned to J2000 equatorial coordinates, **Public Domain**) | https://assets.science.nasa.gov/content/dam/science/cds/svs/a000000/a004800/a004851/starmap_2020_4k.exr |
| `moon_albedo_norm.ktx` | `1024×512`, 11 mips | `GL_COMPRESSED_RGBA8_ETC2_EAC` (`0x9278`) | **NASA SVS #4720 — CGI Moon Kit** (`RGB` LROC Color Albedo + `A` LOLA Elevation/Relief, Ernie Wright / NASA GSFC LRO Team, **Public Domain**) | https://assets.science.nasa.gov/content/dam/science/cds/svs/a000000/a004700/a004720/lroc_color_poles_2k.tif <br> https://assets.science.nasa.gov/content/dam/science/cds/svs/a000000/a004700/a004720/ldem_4_uint.tif |

## Bundled Offline Star Catalogs (`STR1` Binary Little-Endian)

| Asset File | Format | Source Dataset & License | Direct Source URL |
| :--- | :--- | :--- | :--- |
| `catalogs/bsc5.bin` | `STR1` LE (16-byte header + 20-byte records) | **Yale Bright Star Catalog, 5th Revised Edition (BSC5 / CDS V/50)** — Dorrit Hoffleit & Wayne H. Warren Jr. (**Public Domain**) | http://tdc-www.harvard.edu/catalogs/ybsc5.gz |
| `catalogs/hyg_high.bin` | `STR1` LE (16-byte header + 20-byte records, `vmag <= 9.2`) | **HYG Database v4.0** — David Nash / Astronexus (Hipparcos + Yale Bright Star + Gliese compilation, **CC BY-SA 4.0**) | https://raw.githubusercontent.com/astronexus/HYG-Database/main/hyg/CURRENT/hygdata_v40.csv.gz |

## License Notes

### NASA Media Usage Guidelines (Public Domain)
Per [NASA Media Usage Guidelines](https://www.nasa.gov/nasa-brand-center/images-and-media/):
- NASA still images and Earth Observatory / SVS / LRO datasets are generally **not copyrighted** and are in the **Public Domain**, usable for educational, informational, and application purposes without royalty fees.
- **No Affiliation / No Endorsement:** This project (`Earth3DWallpaper`) is an independent open-source application and is **not affiliated with, endorsed by, or sponsored by NASA** or any U.S. government agency.
- **No NASA Insignia/Logo:** Per NASA branding rules, no NASA insignia, meatball, or worm logo is displayed or implied anywhere in the application UI, launcher icon, or assets.

### HYG Star Database (CC BY-SA 4.0)
- `hyg_high.bin` is derived from the **HYG Database** by **David Nash (Astronexus)**, licensed under the **Creative Commons Attribution-ShareAlike 4.0 International License (CC BY-SA 4.0)**: https://creativecommons.org/licenses/by-sa/4.0/.
- Source repository: https://github.com/astronexus/HYG-Database.
- Modifications: filtered to `vmag <= 9.2` (excluding Sol), converted to J2000 equatorial unit vectors, sorted ascending by `vmag`, and packed into the `STR1` binary format (`tools/prepare_star_catalogs.py`).

## Live Cloud Data (Network, optional Pro mode)

Downloaded at runtime only after the user grants network consent in the Pro clouds dialog (`INTERNET` permission, HTTPS only, `usesCleartextTraffic="false"`). Nothing is bundled in the APK; images are cached in the app `cacheDir/clouds` with `ETag` / `Last-Modified` validators.

| Source | Host | License / Policy | Required attribution |
| :--- | :--- | :--- | :--- |
| **Matt Eason — live-cloud-maps** (global cloud composite from geostationary satellites) | `https://clouds.matteason.co.uk` | **CC0 1.0 Universal** (public domain dedication). Underlying data: EUMETSAT (data policy `NoConditions`). | **"Contains modified EUMETSAT data"** |
| **NASA EOSDIS GIBS** — layer `MODIS_Terra_Cloud_Fraction_Day` (automatic fallback) | `https://gibs.earthdata.nasa.gov` | NASA Open Data Policy (open use with acknowledgement) | *"We acknowledge the use of imagery provided by services from NASA's Global Imagery Browse Services (GIBS), part of NASA's Earth Observing System Data and Information System (EOSDIS)."* |

- Modifications: the cloud image is decoded to a single-channel (`GL_R8`) luminance texture, cross-faded between consecutive frames, and displaced with a procedural wind field.
- This project is an independent open-source application and is **not affiliated with, endorsed by, or sponsored by** EUMETSAT, Matt Eason, or NASA.

## Bundled Mars Textures & Rover Catalog (v1.0.0)

| Asset File | Dimensions / Format | Source Dataset & License | Direct Source URL |
| :--- | :--- | :--- | :--- |
| `textures/mars_albedo.ktx` | `4096×2048`, 13 mips, `GL_COMPRESSED_RGB8_ETC2` (`0x9274`) | **Solar System Scope 8K Mars texture** (derived from NASA imagery/elevation, **CC BY 4.0**, Wikimedia Commons) | https://upload.wikimedia.org/wikipedia/commons/7/70/Solarsystemscope_texture_8k_mars.jpg |
| `textures/mars_norm_disp.ktx` | `2048×1024`, 12 mips, `GL_COMPRESSED_RGBA8_ETC2_EAC` (`0x9278`) | **NASA PDS MGS MOLA MEGDR 16ppd** (`megt90n000eb.img`, **Public Domain**) | https://pds-geosciences.wustl.edu/mgs/mgs-m-mola-5-megdr-l3-v1/mgsl_300x/meg016/megt90n000eb.img |
| `catalogs/rovers.json` | Offline JSON (`ZIP_STORED`, updated **`27.12.2026`**) | **NASA/JPL** mission landing sites & status (`Pathfinder`, `Spirit`, `Opportunity`, `Curiosity`, `Perseverance`, `Ingenuity` — **Public Domain**); historical public landing/last-contact data for **CNSA Tianwen-1 / Zhurong** (`20.05.2022`, factual reference) | https://mars.nasa.gov/mmgis-maps/ |

- **Mars solar time & ephemerides:** analytical **Allison & McEwen (2000) / NASA Mars24** algorithm (`MSD`, `MTC`, `Ls`, subsolar latitude/longitude, Public Domain scientific method) and JPL Standish J2000 Keplerian elements for all 8 Solar System planets.
- **Optional online rover waypoint sync (HTTPS, opt-in):** disabled by default (`0` bytes). Enabled only after explicit user consent in the Mars rovers dialog, polling active NASA/JPL MMGIS endpoints (`https://mars.nasa.gov/mmgis-maps/M20/Layers/json/M20_waypoints_current.json`, `https://mars.nasa.gov/mmgis-maps/MSL/Layers/json/MSL_waypoints_current.json`) at most once per 24 hours while a wallpaper engine is visible. Historical `INACTIVE` rover dates are never overwritten.
- **Modifications:** `mars_albedo.ktx` includes subtle Olympus Mons caldera darkening and is longitude-aligned with MOLA (Syrtis Major at ~67°E); `mars_norm_disp.ktx` encodes tangent normals (`R,G`), height (`A`), and specular mask (`B`). The Olympus Mons caption is shifted aside in NDC outside the caldera shield and muted (`alpha <= 0.52`), while Phobos (`1.26 R_Mars`, `210 s`) and Deimos (`1.56 R_Mars`, `480 s`) travel on inclined scenic transit orbits with dusty Fresnel rim light (`0.11`) and muted labels (`alpha = 0.50`).

## Bundled 3D Space Station Models & Orbital TLE Data (`v1.0.0`, `versionCode = 6`)

| Asset File | Format & Size | Author / Source & License | Source / Generator |
| :--- | :--- | :--- | :--- |
| `models/iss.glb` | Binary glTF 2.0 (`ZIP_STORED`, `1,252` triangles, `52,596` B) — ISS (`NORAD 25544`, `#9EE8FF` rim/halo) | **Original procedural low-poly 3D geometry** created for `Earth3DWallpaper` (**CC0 1.0 Universal / GNU GPL v3.0-or-later**) | `tools/prepare_station_models.py` (Python stdlib deterministic mesh builder) |
| `models/tianhe.glb` | Binary glTF 2.0 (`ZIP_STORED`, `926` triangles, `35,052` B) — Tiangong / CSS (`NORAD 48274`, `#FFD28A` rim/halo) | **Original procedural low-poly 3D geometry** created for `Earth3DWallpaper` (**CC0 1.0 Universal / GNU GPL v3.0-or-later**) | `tools/prepare_station_models.py` (Python stdlib deterministic mesh builder) |
| `tle/stations_fallback.tle` | Offline NORAD 3-line TLE (`ZIP_STORED`, bundled date **`2026-12-28`**, epoch `26361.*`) | **Celestrak GP** public station feed / **U.S. Space Force (18th Space Defense Squadron)** public orbital elements (`ISS (ZARYA)` `25544`, `CSS (TIANHE)` `48274`) | https://celestrak.org/NORAD/elements/gp.php?GROUP=stations&FORMAT=tle |

- **SGP4 orbital propagation & LOD:** pure-Kotlin near-Earth **SGP4** implementation following **Vallado, Crawford, Hujsak & Kelso (2006), *Revisiting Spacetrack Report #3* (AIAA 2006-6753)** (`TEME -> GMST -> ECEF -> WGS-84 Lat/Lon/Alt -> local 3D Earth frame`, `r ≈ 1.066` ISS / `1.061` Tiangong), rendered in `EARTH` and `EARTH_MOON_SPACE` modes with a jump-free `1×–10×` phase accumulator (`> 1×` accelerates only stations relative to real-time UTC) and a 2-level hysteresis LOD (`< 6 px` additive billboard with zero 3D mesh VRAM upload vs `>= 6 px` 3D `.glb` miniature).
- **SGP4 accuracy limitations:** analytical SGP4 propagation naturally accumulates along-track drift once a TLE set ages beyond **`7–14` days** due to variable solar-driven thermospheric drag and periodic station orbit-raising maneuvers; the UI surfaces a staleness notice when TLE epoch age exceeds `7` days.
- **Optional online TLE sync (HTTPS, opt-in):** disabled out of the box (`0` network bytes without explicit consent). Activated only after the user grants consent in `OrbitTleNetworkConsentDialog`, querying `https://celestrak.org` over HTTPS (`usesCleartextTraffic="false"`) at most once every **12 hours** (`ETag` / `Last-Modified` `HTTP 304`, cached locally in `filesDir/orbital_tle_cache.properties`) strictly while an Earth-mode wallpaper engine is visible. No location or personal data is transmitted. This project is not affiliated with or endorsed by Celestrak, U.S. Space Force, NASA, Roscosmos, ESA, JAXA, CSA, or CMSA.
