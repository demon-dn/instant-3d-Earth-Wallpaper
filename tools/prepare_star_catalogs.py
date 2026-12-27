#!/usr/bin/env python3
"""Prepare real astronomical star catalogs (STR1) and space textures (KTX1/ETC2).

Generates 4 offline assets under app/src/main/assets/:
  1. catalogs/bsc5.bin      - Yale Bright Star Catalog 5 (Public Domain), STR1 20B/star
  2. catalogs/hyg_high.bin  - HYG Database v4 (vmag <= 9.2, CC BY-SA 4.0), STR1 20B/star
  3. textures/milky_way.ktx - NASA SVS #4851 Deep Star Maps (Public Domain), 2048x1024 12-mip RGB8_ETC2
  4. textures/moon_albedo_norm.ktx - NASA SVS #4720 LRO Moon Kit (Public Domain), 1024x512 11-mip RGBA8_ETC2_EAC
"""

from __future__ import annotations

import argparse
import csv
import gzip
import math
import os
import shutil
import struct
import sys
import tempfile
import urllib.request
import zlib
from pathlib import Path

import numpy as np
from PIL import Image, ImageFilter

# Allow importing the vectorized NumPy ETC2/EAC encoder from tools/prepare_nasa_assets.py without modifying it.
_TOOLS_DIR = Path(__file__).resolve().parent
if str(_TOOLS_DIR) not in sys.path:
    sys.path.insert(0, str(_TOOLS_DIR))

from prepare_nasa_assets import (  # noqa: E402
    GL_COMPRESSED_RGBA8_ETC2_EAC,
    GL_COMPRESSED_RGB8_ETC2,
    KTX1_MAGIC,
    KTX_ENDIANNESS_LE,
    encode_mip_etc2,
    resize_equirectangular_lanczos,
    write_ktx1,
)

Image.MAX_IMAGE_PIXELS = None

STR1_MAGIC = b"STR1"
STR1_VERSION = 1
STR1_RECORD_SIZE = 20

HYG_VMAG_LIMIT = 9.2
MILKY_WAY_WIDTH = 2048
MILKY_WAY_HEIGHT = 1024
MILKY_WAY_MIPS = 12

MOON_WIDTH = 1024
MOON_HEIGHT = 512
MOON_MIPS = 11

SOURCES: dict[str, tuple[str, tuple[str, ...]]] = {
    "bsc5": (
        "ybsc5.gz",
        (
            "http://tdc-www.harvard.edu/catalogs/ybsc5.gz",
            "https://raw.githubusercontent.com/janearc/celestial-data/master/ybsc5.gz",
        ),
    ),
    "hyg": (
        "hygdata_v40.csv.gz",
        (
            "https://raw.githubusercontent.com/astronexus/HYG-Database/main/hyg/CURRENT/hygdata_v40.csv.gz",
            "https://www.astronexus.com/files/downloads/hygdata_v40.csv.gz",
        ),
    ),
    "milky_way_exr": (
        "starmap_2020_4k.exr",
        (
            "https://assets.science.nasa.gov/content/dam/science/cds/svs/a000000/a004800/a004851/starmap_2020_4k.exr",
        ),
    ),
    "moon_color": (
        "lroc_color_poles_2k.tif",
        (
            "https://assets.science.nasa.gov/content/dam/science/cds/svs/a000000/a004700/a004720/lroc_color_poles_2k.tif",
        ),
    ),
    "moon_dem": (
        "ldem_4_uint.tif",
        (
            "https://assets.science.nasa.gov/content/dam/science/cds/svs/a000000/a004700/a004720/ldem_4_uint.tif",
        ),
    ),
}


def default_cache_dir() -> Path:
    return Path(os.path.join(tempfile.gettempdir(), "earth3d_astro_cache"))


def download_sources(cache_dir: Path, skip_download: bool) -> dict[str, Path]:
    cache_dir.mkdir(parents=True, exist_ok=True)
    resolved: dict[str, Path] = {}
    for key, (filename, urls) in SOURCES.items():
        dst = cache_dir / filename
        if dst.exists() and dst.stat().st_size > 0:
            print(f"[cache] {key}: {dst} ({dst.stat().st_size:,} bytes)")
            resolved[key] = dst
            continue
        if skip_download:
            raise FileNotFoundError(
                f"Missing cached astro source '{dst}' while --offline/--skip-download is set."
            )
        last_err: Exception | None = None
        for url in urls:
            try:
                print(f"[download] {key}: {url}")
                req = urllib.request.Request(
                    url, headers={"User-Agent": "Earth3DWallpaper-AstroPrep/1.0"}
                )
                tmp = dst.with_suffix(dst.suffix + ".part")
                with urllib.request.urlopen(req, timeout=180) as resp, open(tmp, "wb") as out:
                    shutil.copyfileobj(resp, out)
                tmp.replace(dst)
                print(f"[saved] {key}: {dst} ({dst.stat().st_size:,} bytes)")
                resolved[key] = dst
                break
            except Exception as exc:
                last_err = exc
                print(f"[warn] {key} mirror failed ({url}): {exc}")
        if key not in resolved:
            raise RuntimeError(f"Failed to download {key}: {last_err}") from last_err
    return resolved


def equatorial_unit_vector(ra_hours: float, dec_deg: float) -> tuple[float, float, float]:
    """Convert J2000 (RA hours, Dec deg) into unit vector matching SphereMesh:
    eqX = cos(dec) * sin(ra), eqY = sin(dec), eqZ = cos(dec) * cos(ra).
    """
    ra_rad = ra_hours * (math.pi / 12.0)
    dec_rad = dec_deg * (math.pi / 180.0)
    cos_dec = math.cos(dec_rad)
    eq_x = cos_dec * math.sin(ra_rad)
    eq_y = math.sin(dec_rad)
    eq_z = cos_dec * math.cos(ra_rad)
    inv_len = 1.0 / math.sqrt(eq_x * eq_x + eq_y * eq_y + eq_z * eq_z)
    return (eq_x * inv_len, eq_y * inv_len, eq_z * inv_len)


def write_str1_catalog(output_path: Path, stars: list[tuple[float, float, float, float, float]]) -> None:
    """Sort stars ascending by vmag and write 16B header + 20B little-endian STR1 records."""
    stars_sorted = sorted(stars, key=lambda s: s[3])
    output_path.parent.mkdir(parents=True, exist_ok=True)
    header = struct.pack("<4s3I", STR1_MAGIC, STR1_VERSION, len(stars_sorted), STR1_RECORD_SIZE)
    arr = np.asarray(stars_sorted, dtype="<f4")
    assert arr.shape == (len(stars_sorted), 5)
    with open(output_path, "wb") as f:
        f.write(header)
        f.write(arr.tobytes())


def verify_str1_file(path: Path, min_stars: int) -> int:
    data = path.read_bytes()
    assert len(data) >= 16, f"{path}: truncated STR1 header"
    magic, version, count, record_size = struct.unpack("<4s3I", data[:16])
    assert magic == STR1_MAGIC, f"{path}: bad magic {magic!r}"
    assert version == STR1_VERSION, f"{path}: bad version {version}"
    assert record_size == STR1_RECORD_SIZE, f"{path}: bad recordSize {record_size}"
    assert count >= min_stars, f"{path}: starCount {count} < {min_stars}"
    expected_bytes = 16 + count * STR1_RECORD_SIZE
    assert len(data) == expected_bytes, f"{path}: size {len(data)} != {expected_bytes}"

    records = np.frombuffer(data, dtype="<f4", offset=16).reshape(count, 5)
    assert np.all(np.isfinite(records)), f"{path}: non-finite values found"
    assert np.all(np.diff(records[:, 3]) >= 0.0), f"{path}: not sorted ascending by vmag"
    norms = np.linalg.norm(records[:, :3], axis=1)
    assert np.all(np.abs(norms - 1.0) < 1e-4), f"{path}: non-unit equatorial vectors"
    # Brightest star must be Sirius (vmag < -1.4)
    assert records[0, 3] < -1.4, f"{path}: brightest star vmag={records[0, 3]} >= -1.4"
    # Polaris check (eqY > sin(89 deg) ~ 0.9998477)
    assert np.any(records[:, 1] > math.sin(math.radians(89.0))), f"{path}: missing Polaris (Dec > 89)"
    return count


def build_bsc5_catalog(ybsc5_gz_path: Path, output_path: Path) -> int:
    stars: list[tuple[float, float, float, float, float]] = []
    with gzip.open(ybsc5_gz_path, "rt", encoding="ascii", errors="replace") as f:
        for line in f:
            if len(line) < 107:
                continue
            rah_s = line[75:77].strip()
            ram_s = line[77:79].strip()
            ras_s = line[79:83].strip()
            sign_s = line[83:84]
            ded_s = line[84:86].strip()
            dem_s = line[86:88].strip()
            des_s = line[88:90].strip()
            vmag_s = line[102:107].strip()
            if not (rah_s and ram_s and ras_s and ded_s and dem_s and des_s and vmag_s):
                continue
            try:
                ra_h = int(rah_s) + int(ram_s) / 60.0 + float(ras_s) / 3600.0
                dec_d = int(ded_s) + int(dem_s) / 60.0 + float(des_s) / 3600.0
                if sign_s == "-":
                    dec_d = -dec_d
                vmag = float(vmag_s)
                bv_s = line[109:114].strip() if len(line) >= 114 else ""
                bv = float(bv_s) if bv_s else 0.65
            except ValueError:
                continue
            if not (math.isfinite(ra_h) and math.isfinite(dec_d) and math.isfinite(vmag) and math.isfinite(bv)):
                continue
            eq_x, eq_y, eq_z = equatorial_unit_vector(ra_h, dec_d)
            stars.append((eq_x, eq_y, eq_z, vmag, max(-0.4, min(2.5, bv))))

    write_str1_catalog(output_path, stars)
    count = verify_str1_file(output_path, min_stars=8500)
    print(f"[written] {output_path} ({count:,} stars, {output_path.stat().st_size:,} bytes)")
    return count


def build_hyg_catalog(hyg_csv_gz_path: Path, output_path: Path) -> int:
    stars: list[tuple[float, float, float, float, float]] = []
    with gzip.open(hyg_csv_gz_path, "rt", encoding="utf-8", errors="replace") as f:
        reader = csv.DictReader(f)
        for row in reader:
            if row.get("id") == "0" or row.get("proper") == "Sol":
                continue
            try:
                vmag = float(row["mag"])
                if not math.isfinite(vmag) or vmag > HYG_VMAG_LIMIT:
                    continue
                ra_h = float(row["ra"])
                dec_d = float(row["dec"])
                if not (math.isfinite(ra_h) and math.isfinite(dec_d)):
                    continue
                ci_s = (row.get("ci") or "").strip()
                bv = float(ci_s) if ci_s else 0.65
                if not math.isfinite(bv):
                    bv = 0.65
            except (KeyError, ValueError):
                continue
            eq_x, eq_y, eq_z = equatorial_unit_vector(ra_h, dec_d)
            stars.append((eq_x, eq_y, eq_z, vmag, max(-0.4, min(2.5, bv))))

    write_str1_catalog(output_path, stars)
    count = verify_str1_file(output_path, min_stars=80000)
    print(f"[written] {output_path} ({count:,} stars, {output_path.stat().st_size:,} bytes)")
    return count


def decode_svs_zip_exr(exr_path: Path) -> np.ndarray:
    """Decode NASA SVS half-float RGB OpenEXR (ZIP 16-scanline compression) to float32 RGB."""
    data = exr_path.read_bytes()
    magic, version = struct.unpack("<II", data[:8])
    if magic != 0x01312F76:
        raise ValueError(f"Unsupported EXR magic: 0x{magic:08x}")

    width = 0
    height = 0
    compression = -1
    pos = 8
    while data[pos] != 0:
        n_end = data.find(b"\x00", pos)
        name = data[pos:n_end].decode("ascii")
        t_end = data.find(b"\x00", n_end + 1)
        sz = struct.unpack("<I", data[t_end + 1 : t_end + 5])[0]
        val = data[t_end + 5 : t_end + 5 + sz]
        if name == "dataWindow":
            x0, y0, x1, y1 = struct.unpack("<4i", val)
            width = x1 - x0 + 1
            height = y1 - y0 + 1
        elif name == "compression":
            compression = val[0]
        pos = t_end + 5 + sz
    pos += 1  # skip null header terminator

    if compression != 3:
        raise ValueError(f"Expected EXR ZIP compression (3), got {compression}")

    n_blocks = (height + 15) // 16
    offsets = struct.unpack(f"<{n_blocks}Q", data[pos : pos + 8 * n_blocks])

    img = np.empty((height, width, 3), dtype=np.float32)
    for b in range(n_blocks):
        off = offsets[b]
        y0, packed_sz = struct.unpack("<iI", data[off : off + 8])
        raw_u8 = np.frombuffer(
            zlib.decompress(data[off + 8 : off + 8 + packed_sz]), dtype=np.uint8
        )
        half = raw_u8.size // 2
        deltas = np.empty(raw_u8.size, dtype=np.int64)
        deltas[0] = int(raw_u8[0])
        deltas[1:] = raw_u8[1:].astype(np.int64) - 128
        unpredicted = (np.cumsum(deltas) & 0xFF).astype(np.uint8)
        reinterleaved = np.empty(raw_u8.size, dtype=np.uint8)
        reinterleaved[0::2] = unpredicted[:half]
        reinterleaved[1::2] = unpredicted[half:]
        rows = min(16, height - y0)
        # EXR channels are stored alphabetically: B, G, R
        bgr = reinterleaved.view(np.float16).reshape(rows, 3, width).transpose(0, 2, 1)
        img[y0 : y0 + rows] = np.clip(bgr[:, :, ::-1].astype(np.float32), 0.0, 1.0)
    return img


def generate_mip_chain_expected(base_arr: np.ndarray, expected_mips: int) -> list[np.ndarray]:
    mips: list[np.ndarray] = [base_arr]
    w, h = base_arr.shape[1], base_arr.shape[0]
    cur = base_arr
    while w > 1 or h > 1:
        nw = max(1, w // 2)
        nh = max(1, h // 2)
        nxt = resize_equirectangular_lanczos(cur, nw, nh)
        mips.append(nxt)
        cur = nxt
        w, h = nw, nh
    assert len(mips) == expected_mips, f"Expected {expected_mips} mips, got {len(mips)}"
    return mips


def verify_ktx1_asset(path: Path, expected_w: int, expected_h: int, expected_mips: int, expected_fmt: int) -> None:
    data = path.read_bytes()
    assert len(data) >= 64, f"{path}: truncated KTX1 header"
    fields = struct.unpack("<12s13I", data[:64])
    assert fields[0] == KTX1_MAGIC, f"{path}: bad KTX1 magic"
    assert fields[1] == KTX_ENDIANNESS_LE, f"{path}: bad endianness"
    assert fields[5] == expected_fmt, f"{path}: bad format 0x{fields[5]:x}"
    assert fields[7] == expected_w and fields[8] == expected_h, f"{path}: bad dims {fields[7]}x{fields[8]}"
    assert fields[12] == expected_mips, f"{path}: expected {expected_mips} mips, got {fields[12]}"

    pos = 64 + fields[13]
    for level in range(expected_mips):
        assert pos + 4 <= len(data), f"{path}: truncated mip {level} size"
        (img_size,) = struct.unpack("<I", data[pos : pos + 4])
        pos += 4
        assert pos + img_size <= len(data), f"{path}: truncated mip {level} payload"
        pos += (img_size + 3) & ~3


def build_milky_way_ktx(exr_path: Path, output_path: Path) -> None:
    hdr = decode_svs_zip_exr(exr_path)  # (2048, 4096, 3), RA=0h at x=0
    # Shift by 180 deg (width // 2) so RA=0h sits at u=0.5, matching SphereMesh.kt.
    hdr_aligned = np.roll(hdr, hdr.shape[1] // 2, axis=1)

    # Downsample 4096x2048 -> 2048x1024 in linear space via 2x2 area box filter to cleanly suppress
    # isolated sub-pixel star spikes while preserving the diffuse Milky Way band & dust rifts.
    box_2k = hdr_aligned.reshape(MILKY_WAY_HEIGHT, 2, MILKY_WAY_WIDTH, 2, 3).mean(axis=(1, 3))

    # Subtract faint sky-glow floor so empty sky outside the galactic plane is true #000000 OLED black.
    black_floor = 0.0075
    lifted = np.maximum(box_2k - black_floor, 0.0) / (1.0 - black_floor)
    # Gentle smooth tone curve: boost faint galactic filaments while keeping core rich & unsaturated.
    toned = np.power(np.clip(lifted * 1.45, 0.0, 1.0), 1.0 / 2.2)
    # Zero out near-black quantization noise (< 2/255) for crisp #000000 OLED space.
    rgb_u8 = np.clip(np.round(toned * 255.0), 0, 255).astype(np.uint8)
    rgb_u8[rgb_u8.max(axis=2) <= 2] = 0

    # Gentle 0.8px equirectangular blur on non-zero regions avoids ETC2 4x4 blocking on faint gradients.
    pad_x = 8
    padded = np.concatenate([rgb_u8[:, -pad_x:], rgb_u8, rgb_u8[:, :pad_x]], axis=1)
    blurred = np.asarray(
        Image.fromarray(padded, mode="RGB").filter(ImageFilter.GaussianBlur(radius=0.8)),
        dtype=np.uint8,
    )[:, pad_x:-pad_x].copy()
    blurred[blurred.max(axis=2) <= 2] = 0

    mips = generate_mip_chain_expected(blurred, MILKY_WAY_MIPS)
    write_ktx1(output_path, mips, has_alpha=False, encoder=encode_mip_etc2)
    verify_ktx1_asset(
        output_path, MILKY_WAY_WIDTH, MILKY_WAY_HEIGHT, MILKY_WAY_MIPS, GL_COMPRESSED_RGB8_ETC2
    )
    print(f"[written] {output_path} ({output_path.stat().st_size:,} bytes)")


def build_moon_ktx(color_tif_path: Path, dem_tif_path: Path, output_path: Path) -> None:
    with Image.open(color_tif_path) as im:
        albedo_raw = np.asarray(im.convert("RGB"), dtype=np.uint8)
    albedo_1k = resize_equirectangular_lanczos(albedo_raw, MOON_WIDTH, MOON_HEIGHT)

    with Image.open(dem_tif_path) as im:
        dem_raw = np.asarray(im, dtype=np.float32)
    lo = float(np.percentile(dem_raw, 0.1))
    hi = float(np.percentile(dem_raw, 99.9))
    dem_norm = np.clip((dem_raw - lo) / max(hi - lo, 1.0), 0.0, 1.0)
    dem_u8 = np.clip(np.round(dem_norm * 255.0), 0, 255).astype(np.uint8)
    height_1k = resize_equirectangular_lanczos(dem_u8, MOON_WIDTH, MOON_HEIGHT)

    rgba = np.empty((MOON_HEIGHT, MOON_WIDTH, 4), dtype=np.uint8)
    rgba[:, :, :3] = albedo_1k
    rgba[:, :, 3] = height_1k

    mips = generate_mip_chain_expected(rgba, MOON_MIPS)
    write_ktx1(output_path, mips, has_alpha=True, encoder=encode_mip_etc2)
    verify_ktx1_asset(
        output_path, MOON_WIDTH, MOON_HEIGHT, MOON_MIPS, GL_COMPRESSED_RGBA8_ETC2_EAC
    )
    print(f"[written] {output_path} ({output_path.stat().st_size:,} bytes)")


def main() -> int:
    repo_root = Path(__file__).resolve().parent.parent
    parser = argparse.ArgumentParser(
        description="Prepare BSC5/HYG STR1 catalogs and Milky Way / Moon KTX1/ETC2 textures."
    )
    parser.add_argument(
        "--cache-dir",
        type=Path,
        default=default_cache_dir(),
        help="Download cache directory (defaults to OS temp earth3d_astro_cache).",
    )
    parser.add_argument(
        "--catalogs-dir",
        type=Path,
        default=repo_root / "app" / "src" / "main" / "assets" / "catalogs",
        help="Output directory for .bin star catalogs.",
    )
    parser.add_argument(
        "--textures-dir",
        type=Path,
        default=repo_root / "app" / "src" / "main" / "assets" / "textures",
        help="Output directory for .ktx space textures.",
    )
    parser.add_argument(
        "--offline",
        "--skip-download",
        dest="skip_download",
        action="store_true",
        help="Reuse existing cached files without downloading.",
    )
    args = parser.parse_args()

    paths = download_sources(args.cache_dir, skip_download=args.skip_download)
    bsc5_out = args.catalogs_dir / "bsc5.bin"
    hyg_out = args.catalogs_dir / "hyg_high.bin"
    milky_out = args.textures_dir / "milky_way.ktx"
    moon_out = args.textures_dir / "moon_albedo_norm.ktx"

    build_bsc5_catalog(paths["bsc5"], bsc5_out)
    build_hyg_catalog(paths["hyg"], hyg_out)
    build_milky_way_ktx(paths["milky_way_exr"], milky_out)
    build_moon_ktx(paths["moon_color"], paths["moon_dem"], moon_out)

    total = sum(p.stat().st_size for p in (bsc5_out, hyg_out, milky_out, moon_out))
    print(f"[total] 4 astro assets = {total:,} bytes ({total / (1024 * 1024):.2f} MiB)")
    return 0


if __name__ == "__main__":
    sys.exit(main())
