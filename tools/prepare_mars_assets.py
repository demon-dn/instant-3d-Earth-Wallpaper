#!/usr/bin/env python3
"""Prepare Mars KTX1/ETC2 assets from NASA PDS MOLA MEGDR and Solar System Scope 8K Mars.

Sources:
  - Elevation / DEM: NASA Mars Global Surveyor MOLA MEGDR (16 ppd, Public Domain)
    https://pds-geosciences.wustl.edu/mgs/mgs-m-mola-5-megdr-l3-v1/mgsl_300x/meg016/megt90n000eb.img
  - Albedo: Solar System Scope 8K Mars texture (CC BY 4.0, derived from NASA imagery/elevation)
    https://upload.wikimedia.org/wikipedia/commons/7/70/Solarsystemscope_texture_8k_mars.jpg
    Fallback: https://www.solarsystemscope.com/textures/download/2k_mars.jpg

Outputs:
  - app/src/main/assets/textures/mars_albedo.ktx     (4096x2048, RGB8_ETC2, 13 mips)
  - app/src/main/assets/textures/mars_norm_disp.ktx  (2048x1024, RGBA8_ETC2_EAC, 12 mips)
"""

from __future__ import annotations

import argparse
import shutil
import struct
import sys
import tempfile
import urllib.request
from pathlib import Path

import numpy as np
from PIL import Image

sys.path.insert(0, str(Path(__file__).resolve().parent))
from prepare_nasa_assets import (  # noqa: E402
    GL_COMPRESSED_RGB8_ETC2,
    GL_COMPRESSED_RGBA8_ETC2_EAC,
    KTX1_MAGIC,
    KTX_ENDIANNESS_LE,
    _renormalize_normal_xy,
    encode_mip_etc2,
    resize_equirectangular_lanczos,
    write_ktx1,
)

Image.MAX_IMAGE_PIXELS = None

ALBEDO_WIDTH = 4096
ALBEDO_HEIGHT = 2048
ALBEDO_MIPS = 13

NORM_WIDTH = 2048
NORM_HEIGHT = 1024
NORM_MIPS = 12

MOLA_16PPD_W = 5760
MOLA_16PPD_H = 2880

OLYMPUS_LAT_DEG = 18.65
OLYMPUS_LON_EAST_DEG = 226.2  # -> signed -133.8° E -> u ≈ 0.12833, v ≈ 0.39639
HELLAS_LAT_DEG = -42.4
HELLAS_LON_EAST_DEG = 70.5    # -> signed +70.5° E -> u ≈ 0.69583, v ≈ 0.73556

MARS_SOURCES: dict[str, tuple[str, list[str]]] = {
    "albedo": (
        "solarsystemscope_texture_8k_mars.jpg",
        [
            "https://upload.wikimedia.org/wikipedia/commons/7/70/Solarsystemscope_texture_8k_mars.jpg",
            "https://www.solarsystemscope.com/textures/download/2k_mars.jpg",
        ],
    ),
    "mola": (
        "megt90n000eb.img",
        [
            "https://pds-geosciences.wustl.edu/mgs/mgs-m-mola-5-megdr-l3-v1/mgsl_300x/meg016/megt90n000eb.img",
        ],
    ),
}


def default_cache_dir() -> Path:
    return Path(tempfile.gettempdir()) / "earth3d_mars_cache"


def download_sources(cache_dir: Path, skip_download: bool) -> dict[str, Path]:
    cache_dir.mkdir(parents=True, exist_ok=True)
    resolved: dict[str, Path] = {}
    for key, (filename, urls) in MARS_SOURCES.items():
        dst = cache_dir / filename
        if dst.exists() and dst.stat().st_size > 0:
            print(f"[cache] {key}: {dst} ({dst.stat().st_size:,} bytes)")
            resolved[key] = dst
            continue
        if skip_download:
            raise FileNotFoundError(
                f"Missing cached Mars asset '{dst}' while --offline/--skip-download is set."
            )
        last_err: Exception | None = None
        for url in urls:
            try:
                print(f"[download] {key}: {url}")
                req = urllib.request.Request(
                    url,
                    headers={"User-Agent": "Earth3DWallpaper-AssetPrep/1.0"},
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
                print(f"[warn] {key} failed from {url}: {exc}")
        if key not in resolved:
            raise RuntimeError(f"Failed to download {key}: {last_err}")
    return resolved


def wrap_signed_180(lon_deg: float) -> float:
    return ((lon_deg + 180.0) % 360.0) - 180.0


def angular_distance_grid_deg(
    height: int,
    width: int,
    center_lat_deg: float,
    center_lon_east_deg: float,
) -> np.ndarray:
    """Great-circle angular distance in degrees on a SphereMesh-aligned equirectangular grid."""
    # v=0 -> +90° N, v=1 -> -90° S; u=0.5 -> 0° E (Airy-0), u=0/1 -> ±180° E.
    lats = np.linspace(90.0, -90.0, height, dtype=np.float32)
    lons = np.linspace(-180.0, 180.0, width, endpoint=False, dtype=np.float32)
    lat_rad = np.deg2rad(lats)[:, None]
    lon_rad = np.deg2rad(lons)[None, :]

    c_lat = np.deg2rad(center_lat_deg)
    c_lon = np.deg2rad(wrap_signed_180(center_lon_east_deg))

    cos_dist = (
        np.sin(lat_rad) * np.sin(c_lat)
        + np.cos(lat_rad) * np.cos(c_lat) * np.cos(lon_rad - c_lon)
    )
    return np.rad2deg(np.arccos(np.clip(cos_dist, -1.0, 1.0))).astype(np.float32)


def smoothstep(edge0: float, edge1: float, x: np.ndarray) -> np.ndarray:
    """GLSL-compatible smoothstep supporting both ascending and descending edges."""
    t = np.clip((x - edge0) / (edge1 - edge0), 0.0, 1.0)
    return t * t * (3.0 - 2.0 * t)


def generate_mip_chain_for(
    base_arr: np.ndarray,
    expected_mips: int,
    renormalize_xy: bool = False,
) -> list[np.ndarray]:
    mips: list[np.ndarray] = [base_arr]
    w, h = base_arr.shape[1], base_arr.shape[0]
    cur = base_arr
    while w > 1 or h > 1:
        nw = max(1, w // 2)
        nh = max(1, h // 2)
        nxt = resize_equirectangular_lanczos(cur, nw, nh)
        if renormalize_xy and nxt.ndim == 3 and nxt.shape[2] >= 2:
            nxt = _renormalize_normal_xy(nxt)
        mips.append(nxt)
        cur = nxt
        w, h = nw, nh
    assert len(mips) == expected_mips, f"Expected {expected_mips} mips, got {len(mips)}"
    return mips


def load_mola_dem_shifted(mola_path: Path) -> np.ndarray:
    """Load NASA PDS MOLA 16ppd big-endian int16 DEM and shift 0..360°E -> -180..+180°E."""
    raw = np.fromfile(mola_path, dtype=">i2")
    expected = MOLA_16PPD_W * MOLA_16PPD_H
    assert raw.size == expected, f"Expected {expected} int16 samples, got {raw.size}"
    dem = raw.reshape(MOLA_16PPD_H, MOLA_16PPD_W).astype(np.float32)
    # Shift so u = 0.5 corresponds to Airy-0 (0° E), matching SphereMesh.kt.
    return np.roll(dem, MOLA_16PPD_W // 2, axis=1)


def resize_float_equirect(arr: np.ndarray, dst_w: int, dst_h: int) -> np.ndarray:
    im = Image.fromarray(arr.astype(np.float32), mode="F")
    return np.asarray(im.resize((dst_w, dst_h), Image.Resampling.BILINEAR), dtype=np.float32)


def assert_mola_landmarks(elev_norm: np.ndarray) -> None:
    h, w = elev_norm.shape

    def sample_window(lat_deg: float, lon_east_deg: float, radius_deg: float = 2.0):
        u = (wrap_signed_180(lon_east_deg) + 180.0) / 360.0
        v = (90.0 - lat_deg) / 180.0
        cx = int(round(u * w)) % w
        cy = int(round(v * h))
        rx = max(1, int(round(radius_deg / 360.0 * w)))
        ry = max(1, int(round(radius_deg / 180.0 * h)))
        y0 = max(0, cy - ry)
        y1 = min(h, cy + ry + 1)
        xs = [(cx + dx) % w for dx in range(-rx, rx + 1)]
        patch = elev_norm[y0:y1, xs]
        return u, v, float(patch.min()), float(patch.max())

    ou, ov, _, o_max = sample_window(OLYMPUS_LAT_DEG, OLYMPUS_LON_EAST_DEG, radius_deg=2.5)
    hu, hv, h_min, _ = sample_window(HELLAS_LAT_DEG, HELLAS_LON_EAST_DEG, radius_deg=8.0)

    print(
        f"[assert] Olympus Mons (u={ou:.4f}, v={ov:.4f}) max={o_max:.4f} (> 0.90); "
        f"Hellas Basin (u={hu:.4f}, v={hv:.4f}) min={h_min:.4f} (< 0.15)"
    )
    assert o_max > 0.90, f"Olympus Mons elevation assertion failed: max={o_max:.4f}"
    assert h_min < 0.15, f"Hellas Basin elevation assertion failed: min={h_min:.4f}"


def synthesize_mars_norm_disp(mola_path: Path) -> np.ndarray:
    """Synthesize 2048x1024 RGBA norm/displacement/Olympus mask from MOLA MEGDR."""
    dem_5k = load_mola_dem_shifted(mola_path)
    dem_2k = resize_float_equirect(dem_5k, NORM_WIDTH, NORM_HEIGHT)

    elev_norm = np.clip((dem_2k + 8200.0) / 30200.0, 0.0, 1.0)
    assert_mola_landmarks(elev_norm)

    # Central-difference gradients with longitude wrap (X) and pole clamp (Y).
    h_left = np.roll(elev_norm, 1, axis=1)
    h_right = np.roll(elev_norm, -1, axis=1)
    h_pad_y = np.pad(elev_norm, ((1, 1), (0, 0)), mode="edge")
    dx = (h_right - h_left) * 0.5
    dy = (h_pad_y[2:, :] - h_pad_y[:-2, :]) * 0.5

    lats = np.linspace(90.0, -90.0, NORM_HEIGHT, dtype=np.float32)[:, None]
    cos_lat = np.maximum(np.cos(np.deg2rad(lats)), 0.15)

    # Tangent-space normal strength tuned for Mars relief clarity.
    strength = 18.0
    nx = -(dx / cos_lat) * strength
    ny = -dy * strength
    nz = np.ones_like(nx)
    inv_len = 1.0 / np.sqrt(nx * nx + ny * ny + nz * nz)
    nx *= inv_len
    ny *= inv_len

    # Smooth Olympus Mons highlight mask: smoothstep(8.5°, 2.8°, angularDistDeg)
    ang_dist = angular_distance_grid_deg(
        NORM_HEIGHT, NORM_WIDTH, OLYMPUS_LAT_DEG, OLYMPUS_LON_EAST_DEG
    )
    olympus_mask = smoothstep(8.5, 2.8, ang_dist)

    rgba = np.empty((NORM_HEIGHT, NORM_WIDTH, 4), dtype=np.uint8)
    rgba[:, :, 0] = np.clip(np.round((nx * 0.5 + 0.5) * 255.0), 0, 255).astype(np.uint8)
    rgba[:, :, 1] = np.clip(np.round((ny * 0.5 + 0.5) * 255.0), 0, 255).astype(np.uint8)
    rgba[:, :, 2] = np.clip(np.round(elev_norm * 255.0), 0, 255).astype(np.uint8)
    rgba[:, :, 3] = np.clip(np.round(olympus_mask * 255.0), 0, 255).astype(np.uint8)
    return rgba


def apply_olympus_caldera_darkening(albedo_rgb: np.ndarray) -> np.ndarray:
    """Apply subtle natural caldera darkening at Olympus Mons summit (radius ~0.8°)."""
    h, w = albedo_rgb.shape[:2]
    ang_dist = angular_distance_grid_deg(h, w, OLYMPUS_LAT_DEG, OLYMPUS_LON_EAST_DEG)
    caldera = smoothstep(0.95, 0.25, ang_dist)
    factor = (1.0 - 0.14 * caldera)[:, :, None]
    out = np.clip(np.round(albedo_rgb.astype(np.float32) * factor), 0, 255).astype(np.uint8)
    return out


def verify_ktx1_file(path: Path, expected_format: int, exp_w: int, exp_h: int, exp_mips: int) -> None:
    data = path.read_bytes()
    assert len(data) >= 64, f"{path}: truncated header"
    fields = struct.unpack("<12s13I", data[:64])
    assert fields[0] == KTX1_MAGIC, f"{path}: invalid magic"
    assert fields[1] == KTX_ENDIANNESS_LE, f"{path}: invalid endianness"
    assert fields[5] == expected_format, f"{path}: unexpected glInternalFormat 0x{fields[5]:x}"
    assert fields[7] == exp_w and fields[8] == exp_h, f"{path}: unexpected dims {fields[7]}x{fields[8]}"
    assert fields[12] == exp_mips, f"{path}: expected {exp_mips} mips, got {fields[12]}"

    pos = 64 + fields[13]
    for level in range(exp_mips):
        assert pos + 4 <= len(data), f"{path}: truncated mip {level} size"
        (img_size,) = struct.unpack("<I", data[pos : pos + 4])
        pos += 4
        assert pos + img_size <= len(data), f"{path}: truncated mip {level} payload"
        pos += (img_size + 3) & ~3


def build_mars_assets(cache_dir: Path, output_dir: Path, skip_download: bool) -> None:
    paths = download_sources(cache_dir, skip_download=skip_download)

    # 1. Mars Albedo (4096x2048, RGB8_ETC2, 13 mips)
    with Image.open(paths["albedo"]) as im:
        albedo_raw = np.asarray(im.convert("RGB"), dtype=np.uint8)
    print(f"[albedo] source shape={albedo_raw.shape[1]}x{albedo_raw.shape[0]}")
    albedo_4k = resize_equirectangular_lanczos(albedo_raw, ALBEDO_WIDTH, ALBEDO_HEIGHT)
    albedo_4k = apply_olympus_caldera_darkening(albedo_4k)
    albedo_mips = generate_mip_chain_for(albedo_4k, ALBEDO_MIPS)
    albedo_out = output_dir / "mars_albedo.ktx"
    write_ktx1(albedo_out, albedo_mips, has_alpha=False, encoder=encode_mip_etc2)
    verify_ktx1_file(albedo_out, GL_COMPRESSED_RGB8_ETC2, ALBEDO_WIDTH, ALBEDO_HEIGHT, ALBEDO_MIPS)
    print(f"[written] {albedo_out} ({albedo_out.stat().st_size:,} bytes)")

    # 2. Mars Normals + Elevation + Olympus Mask (2048x1024, RGBA8_ETC2_EAC, 12 mips)
    norm_disp_2k = synthesize_mars_norm_disp(paths["mola"])
    norm_disp_mips = generate_mip_chain_for(norm_disp_2k, NORM_MIPS, renormalize_xy=True)
    norm_out = output_dir / "mars_norm_disp.ktx"
    write_ktx1(norm_out, norm_disp_mips, has_alpha=True, encoder=encode_mip_etc2)
    verify_ktx1_file(norm_out, GL_COMPRESSED_RGBA8_ETC2_EAC, NORM_WIDTH, NORM_HEIGHT, NORM_MIPS)
    print(f"[written] {norm_out} ({norm_out.stat().st_size:,} bytes)")

    total = albedo_out.stat().st_size + norm_out.stat().st_size
    print(f"[total] 2 Mars KTX1 textures = {total:,} bytes ({total / (1024 * 1024):.2f} MiB)")


def main() -> int:
    repo_root = Path(__file__).resolve().parent.parent
    parser = argparse.ArgumentParser(description="Prepare Mars KTX1/ETC2 assets.")
    parser.add_argument("--cache-dir", type=Path, default=default_cache_dir())
    parser.add_argument(
        "--output-dir",
        type=Path,
        default=repo_root / "app" / "src" / "main" / "assets" / "textures",
    )
    parser.add_argument(
        "--offline",
        "--skip-download",
        dest="skip_download",
        action="store_true",
    )
    args = parser.parse_args()
    build_mars_assets(args.cache_dir, args.output_dir, args.skip_download)
    return 0


if __name__ == "__main__":
    sys.exit(main())
