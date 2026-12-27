#!/usr/bin/env python3
"""Prepare 4K Public Domain NASA textures packed as 13-mip KTX1/ETC2 assets.

All source imagery is Public Domain from NASA Earth Observatory / Visible Earth / SVS:
  - Day: Blue Marble Next Generation July 2004 (world.topo.bathy.200407)
  - Night: Black Marble 2016 (BlackMarble_2016_3km)
  - Clouds: Blue Marble MODIS Cloud Map (cloud_combined_2048)
  - Normal/Specular/Height: Synthesized from BMNG Base (world.200407), BMNG Topography
    (world.topo.200407), and NASA SVS Shaded Relief (worldtopo4K / BMNG + ETOPO2).
"""

from __future__ import annotations

import argparse
import os
import shutil
import struct
import subprocess
import sys
import tempfile
import urllib.request
from pathlib import Path
from typing import Callable

import numpy as np
from PIL import Image, ImageFilter

# BlackMarble_2016_3km.jpg is 13500x6750 (~91.1M px), slightly above PIL's default limit.
Image.MAX_IMAGE_PIXELS = None

TARGET_WIDTH = 4096
TARGET_HEIGHT = 2048
EXPECTED_MIPS = 13

KTX1_MAGIC = b"\xABKTX 11\xBB\r\n\x1A\n"
KTX_ENDIANNESS_LE = 0x04030201
GL_RGB = 0x1907
GL_RGBA = 0x1908
GL_COMPRESSED_RGB8_ETC2 = 0x9274
GL_COMPRESSED_RGBA8_ETC2_EAC = 0x9278

NASA_SOURCES: dict[str, tuple[str, str]] = {
    "day": (
        "world.topo.bathy.200407.3x5400x2700.jpg",
        "https://assets.science.nasa.gov/content/dam/science/esd/eo/images/bmng/bmng-topography-bathymetry/july/world.topo.bathy.200407.3x5400x2700.jpg",
    ),
    "base": (
        "world.200407.3x5400x2700.jpg",
        "https://assets.science.nasa.gov/content/dam/science/esd/eo/images/bmng/bmng-base/july/world.200407.3x5400x2700.jpg",
    ),
    "topo_shaded": (
        "world.topo.200407.3x5400x2700.jpg",
        "https://assets.science.nasa.gov/content/dam/science/esd/eo/images/bmng/bmng-topography/july/world.topo.200407.3x5400x2700.jpg",
    ),
    "night": (
        "BlackMarble_2016_3km.jpg",
        "https://assets.science.nasa.gov/content/dam/science/esd/eo/images/imagerecords/144000/144898/BlackMarble_2016_3km.jpg",
    ),
    "clouds": (
        "cloud_combined_2048.jpg",
        "https://assets.science.nasa.gov/content/dam/science/esd/eo/content-feature/bluemarble/images/cloud_combined_2048.jpg",
    ),
    "relief": (
        "worldtopo4K.png",
        "https://assets.science.nasa.gov/content/dam/science/cds/svs/a000000/a003400/a003487/worldtopo4K.png",
    ),
}

# OpenGL ES 3.0 Appendix C.1 Table C.1 modifier values ordered [-large, -small, +small, +large]
ETC_MODS = np.array(
    [
        [-8, -2, 2, 8],
        [-17, -5, 5, 17],
        [-29, -9, 9, 29],
        [-42, -13, 13, 42],
        [-60, -18, 18, 60],
        [-80, -24, 24, 80],
        [-106, -33, 33, 106],
        [-183, -47, 47, 183],
    ],
    dtype=np.int32,
)
# Mapping from level index (0..3) above to ETC1/ETC2 (msb, lsb):
#   0 (-large) -> (1, 1), 1 (-small) -> (1, 0), 2 (+small) -> (0, 0), 3 (+large) -> (0, 1)
LVL_TO_MSB = np.array([1, 1, 0, 0], dtype=np.uint64)
LVL_TO_LSB = np.array([1, 0, 0, 1], dtype=np.uint64)

# OpenGL ES 3.0 Appendix C.1 Table C.3 EAC modifier tables (16 x 8)
EAC_MODS = np.array(
    [
        [-3, -6, -9, -15, 2, 5, 8, 14],
        [-3, -7, -10, -13, 2, 6, 9, 12],
        [-2, -5, -8, -13, 1, 4, 7, 12],
        [-2, -4, -6, -13, 1, 3, 5, 12],
        [-3, -6, -8, -12, 2, 5, 7, 11],
        [-3, -7, -9, -11, 2, 6, 8, 10],
        [-4, -7, -8, -11, 3, 6, 7, 10],
        [-3, -5, -8, -11, 2, 4, 7, 10],
        [-2, -6, -8, -10, 1, 5, 7, 9],
        [-2, -5, -8, -10, 1, 4, 7, 9],
        [-2, -4, -8, -10, 1, 3, 7, 9],
        [-2, -5, -7, -10, 1, 4, 6, 9],
        [-3, -4, -7, -10, 2, 3, 6, 9],
        [-1, -2, -3, -10, 0, 1, 2, 9],
        [-4, -6, -8, -9, 3, 5, 7, 8],
        [-3, -5, -7, -9, 2, 4, 6, 8],
    ],
    dtype=np.int32,
)
EAC_MIN = EAC_MODS.min(axis=1)
EAC_MAX = EAC_MODS.max(axis=1)
EAC_SPAN = (EAC_MAX - EAC_MIN).astype(np.float32)

_SUB_IDX_FLIP0 = (
    np.arange(0, 8, dtype=np.intp),
    np.arange(8, 16, dtype=np.intp),
)
_SUB_IDX_FLIP1 = (
    np.array([0, 1, 4, 5, 8, 9, 12, 13], dtype=np.intp),
    np.array([2, 3, 6, 7, 10, 11, 14, 15], dtype=np.intp),
)


def default_cache_dir() -> Path:
    return Path(tempfile.gettempdir()) / "earth3d_nasa_cache"


def download_sources(cache_dir: Path, skip_download: bool) -> dict[str, Path]:
    cache_dir.mkdir(parents=True, exist_ok=True)
    resolved: dict[str, Path] = {}
    for key, (filename, url) in NASA_SOURCES.items():
        dst = cache_dir / filename
        if dst.exists() and dst.stat().st_size > 0:
            print(f"[cache] {key}: {dst} ({dst.stat().st_size:,} bytes)")
            resolved[key] = dst
            continue
        if skip_download:
            raise FileNotFoundError(
                f"Missing cached NASA asset '{dst}' while --offline/--skip-download is set."
            )
        print(f"[download] {key}: {url}")
        req = urllib.request.Request(url, headers={"User-Agent": "Earth3DWallpaper-AssetPrep/1.0"})
        tmp = dst.with_suffix(dst.suffix + ".part")
        with urllib.request.urlopen(req, timeout=120) as resp, open(tmp, "wb") as out:
            shutil.copyfileobj(resp, out)
        tmp.replace(dst)
        print(f"[saved] {key}: {dst} ({dst.stat().st_size:,} bytes)")
        resolved[key] = dst
    return resolved


def resize_equirectangular_lanczos(arr: np.ndarray, dst_w: int, dst_h: int) -> np.ndarray:
    """Resize equirectangular image with longitude wrap (X) and pole clamp (Y)."""
    src_h, src_w = arr.shape[:2]
    if src_w == dst_w and src_h == dst_h:
        return arr

    # Pad horizontally via wrap and vertically via edge clamp before Lanczos resampling.
    pad_x = min(16, src_w)
    pad_y = min(16, src_h)

    if src_w < 8 or src_h < 8:
        # Small mip levels: 3x horizontal tile + vertical edge repeat.
        tiled = np.tile(arr, (1, 3, 1)) if arr.ndim == 3 else np.tile(arr, (1, 3))
        padded = np.pad(
            tiled,
            ((src_h, src_h), (0, 0), (0, 0)) if arr.ndim == 3 else ((src_h, src_h), (0, 0)),
            mode="edge",
        )
        im = Image.fromarray(padded)
        resized = np.asarray(im.resize((dst_w * 3, dst_h * 3), Image.Resampling.LANCZOS))
        return resized[dst_h : dst_h * 2, dst_w : dst_w * 2].copy()

    # Exact ratio scale so pad maps cleanly to integer offset in dst space.
    # For general ratios (e.g. 5400->4096 or 2x mip downsample), crop proportionally.
    left = arr[:, -pad_x:]
    right = arr[:, :pad_x]
    horiz = np.concatenate([left, arr, right], axis=1)
    pad_spec = ((pad_y, pad_y), (0, 0), (0, 0)) if arr.ndim == 3 else ((pad_y, pad_y), (0, 0))
    padded = np.pad(horiz, pad_spec, mode="edge")

    scale_x = dst_w / float(src_w)
    scale_y = dst_h / float(src_h)
    out_pad_x = int(round(pad_x * scale_x))
    out_pad_y = int(round(pad_y * scale_y))
    full_w = dst_w + 2 * out_pad_x
    full_h = dst_h + 2 * out_pad_y

    im = Image.fromarray(padded)
    resized = np.asarray(im.resize((full_w, full_h), Image.Resampling.LANCZOS))
    return resized[out_pad_y : out_pad_y + dst_h, out_pad_x : out_pad_x + dst_w].copy()


def generate_mip_chain(
    base_arr: np.ndarray,
    renormalize_xy: bool = False,
) -> list[np.ndarray]:
    """Generate 13 equirectangular mip levels from 4096x2048 down to 1x1."""
    mips: list[np.ndarray] = [base_arr]
    w, h = base_arr.shape[1], base_arr.shape[0]
    cur = base_arr
    while w > 1 or h > 1:
        nw = max(1, w // 2)
        nh = max(1, h // 2)
        nxt = resize_equirectangular_lanczos(cur, nw, nh)
        if renormalize_xy and nxt.shape[2] >= 2:
            nxt = _renormalize_normal_xy(nxt)
        mips.append(nxt)
        cur = nxt
        w, h = nw, nh
    assert len(mips) == EXPECTED_MIPS, f"Expected {EXPECTED_MIPS} mips, got {len(mips)}"
    return mips


def _renormalize_normal_xy(rgba: np.ndarray) -> np.ndarray:
    """Keep encoded (R, G) XY tangent normals unit-length (with nz >= 0) across mip levels."""
    out = rgba.copy()
    nx = (out[:, :, 0].astype(np.float32) - 128.0) / 127.0
    ny = (out[:, :, 1].astype(np.float32) - 128.0) / 127.0
    len2 = nx * nx + ny * ny
    # Attenuate only if XY magnitude exceeds 1.0; flat regions remain near (0, 0).
    over = len2 > 1.0
    if np.any(over):
        inv = 1.0 / np.sqrt(np.maximum(len2, 1e-6))
        nx = np.where(over, nx * inv, nx)
        ny = np.where(over, ny * inv, ny)
    out[:, :, 0] = np.clip(np.round(128.0 + 127.0 * nx), 0, 255).astype(np.uint8)
    out[:, :, 1] = np.clip(np.round(128.0 + 127.0 * ny), 0, 255).astype(np.uint8)
    return out


def synthesize_norm_spec(paths: dict[str, Path]) -> np.ndarray:
    """Synthesize 4096x2048 RGBA norm/specular/height map from Public Domain NASA maps.

    Channels:
      R, G: Tangent-space normal X, Y (128 = 0.0)
      B:    Ocean specular mask (255 = open water, 0 = land, soft coastal transition)
      A:    Terrain height proxy (0 = ocean, 0..255 = land elevation/relief)
    """
    with Image.open(paths["base"]) as im:
        base_5k = np.asarray(im.convert("RGB"), dtype=np.uint8)
    with Image.open(paths["topo_shaded"]) as im:
        topo_5k = np.asarray(im.convert("RGB"), dtype=np.uint8)
    with Image.open(paths["relief"]) as im:
        relief_4k = np.asarray(im.convert("RGB"), dtype=np.float32)

    base_4k = resize_equirectangular_lanczos(base_5k, TARGET_WIDTH, TARGET_HEIGHT).astype(np.float32)
    topo_4k = resize_equirectangular_lanczos(topo_5k, TARGET_WIDTH, TARGET_HEIGHT).astype(np.float32)

    # BMNG base fills oceans with flat deep blue near RGB [2, 5, 20].
    ocean_ref = np.array([2.0, 5.0, 20.0], dtype=np.float32)
    dist_to_ocean = np.linalg.norm(base_4k - ocean_ref, axis=2)
    is_ocean = (dist_to_ocean < 22.0) | (
        (base_4k[:, :, 2] > base_4k[:, :, 0] + 8.0)
        & (base_4k[:, :, 0] < 28.0)
        & (base_4k[:, :, 1] < 45.0)
        & (base_4k[:, :, 2] < 100.0)
    )

    ocean_u8 = (is_ocean.astype(np.uint8)) * 255
    # Soft coastline transition for clean specular anti-aliasing.
    ocean_soft_im = Image.fromarray(ocean_u8, mode="L").filter(ImageFilter.GaussianBlur(radius=1.2))
    ocean_mask = np.asarray(ocean_soft_im, dtype=np.float32)
    land_weight = 1.0 - (ocean_mask / 255.0)

    # Combine SVS 3487 relief luminance with BMNG hillshade difference on land.
    relief_lum = (
        0.299 * relief_4k[:, :, 0] + 0.587 * relief_4k[:, :, 1] + 0.114 * relief_4k[:, :, 2]
    ) / 255.0
    hillshade_diff = np.abs(topo_4k - base_4k).mean(axis=2) / 32.0
    height_raw = np.clip(0.75 * relief_lum + 0.25 * np.clip(hillshade_diff, 0.0, 1.0), 0.0, 1.0)
    height_land = height_raw * land_weight

    # Sobel gradient with longitude wrap (X) and pole clamp (Y).
    h_pad = np.pad(height_land, ((1, 1), (0, 0)), mode="edge")
    h_left = np.roll(h_pad, 1, axis=1)
    h_right = np.roll(h_pad, -1, axis=1)

    gx = (
        (h_right[0:-2] + 2.0 * h_right[1:-1] + h_right[2:])
        - (h_left[0:-2] + 2.0 * h_left[1:-1] + h_left[2:])
    ) * 0.25
    gy = (
        (h_left[2:] + 2.0 * h_pad[2:] + h_right[2:])
        - (h_left[0:-2] + 2.0 * h_pad[0:-2] + h_right[0:-2])
    ) * 0.25

    # Attenuate horizontal gradient near poles to avoid equirectangular pinching artifacts.
    lat = np.linspace(-0.5 * np.pi, 0.5 * np.pi, TARGET_HEIGHT, dtype=np.float32)[:, None]
    cos_lat = np.maximum(np.cos(lat), 0.2)

    normal_strength = 3.5
    nx = -gx * normal_strength / cos_lat * land_weight
    ny = -gy * normal_strength * land_weight
    nz = np.ones_like(nx)
    inv_len = 1.0 / np.sqrt(nx * nx + ny * ny + nz * nz)
    nx *= inv_len
    ny *= inv_len

    rgba = np.empty((TARGET_HEIGHT, TARGET_WIDTH, 4), dtype=np.uint8)
    rgba[:, :, 0] = np.clip(np.round(128.0 + 127.0 * nx), 0, 255).astype(np.uint8)
    rgba[:, :, 1] = np.clip(np.round(128.0 + 127.0 * ny), 0, 255).astype(np.uint8)
    rgba[:, :, 2] = np.clip(np.round(ocean_mask), 0, 255).astype(np.uint8)
    rgba[:, :, 3] = np.clip(np.round(height_land * 255.0), 0, 255).astype(np.uint8)
    return rgba


def _pad_to_blocks(arr: np.ndarray) -> tuple[np.ndarray, int, int]:
    """Pad image dimensions up to multiples of 4 using edge clamping."""
    h, w = arr.shape[:2]
    bw = (w + 3) // 4
    bh = (h + 3) // 4
    pad_r = bw * 4 - w
    pad_b = bh * 4 - h
    if pad_r > 0 or pad_b > 0:
        pad_spec = ((0, pad_b), (0, pad_r), (0, 0)) if arr.ndim == 3 else ((0, pad_b), (0, pad_r))
        arr = np.pad(arr, pad_spec, mode="edge")
    return arr, bw, bh


def _to_column_major_blocks(arr: np.ndarray, bw: int, bh: int) -> np.ndarray:
    """Reshape (bh*4, bw*4, ...) into (bh, bw, 4_x, 4_y, ...) column-major blocks."""
    if arr.ndim == 3:
        c = arr.shape[2]
        # (bh, 4_y, bw, 4_x, c) -> (bh, bw, 4_x, 4_y, c)
        return arr.reshape(bh, 4, bw, 4, c).transpose(0, 2, 3, 1, 4)
    return arr.reshape(bh, 4, bw, 4).transpose(0, 2, 3, 1)


def _fit_etc2_subblock(p: np.ndarray, c: np.ndarray) -> tuple[np.ndarray, np.ndarray, np.ndarray]:
    """Vectorized fit of 8 ETC1/ETC2 codeword tables over N 8-pixel subblocks.

    Uses exact 1D luminance projection for optimal modifier selection, then evaluates
    clamped RGB MSE across the 8 tables.
    """
    n = p.shape[0]
    # Unclamped RGB MSE differs across modifier m only via: 3*m^2 - 2*m*sum_rgb(p - c).
    # For pixels where c + m does not clip, argmin over m is identical to 1D scalar projection.
    # Evaluating exact clamped RGB error over (N, 8_tables, 4_levels, 8_pixels) with int32:
    # avg_diff = (p - c[:, None, :]).sum(axis=2) gives 3x faster screening,
    # or exact clamped RGB error when chunks are kept <= 16384 blocks.
    pred = np.clip(
        c[:, None, None, None, :] + ETC_MODS[None, :, :, None, None],
        0,
        255,
    ).astype(np.int16)
    diff_p = pred - p[:, None, None, :, :].astype(np.int16)
    sq = (diff_p.astype(np.int32) * diff_p.astype(np.int32)).sum(axis=4)  # (N, 8_t, 4_l, 8_p)
    lvl_idx = sq.argmin(axis=2)  # (N, 8_t, 8_p)
    min_sq = sq.min(axis=2).sum(axis=2, dtype=np.int64)  # (N, 8_t)
    t_best = min_sq.argmin(axis=1)
    rows = np.arange(n)
    return t_best, lvl_idx[rows, t_best, :], min_sq[rows, t_best]


def encode_etc2_rgb_blocks(blocks_xy_rgb: np.ndarray) -> bytes:
    """Encode (N, 4_x, 4_y, 3) uint8 blocks to big-endian 64-bit ETC2 RGB8 bytes."""
    n = blocks_xy_rgb.shape[0]
    flat = blocks_xy_rgb.reshape(n, 16, 3).astype(np.int32)
    shifts = np.arange(16, dtype=np.uint64)

    best_err = np.full(n, 1 << 60, dtype=np.int64)
    best_words = np.zeros(n, dtype=np.uint64)

    for flip, s_idxs in enumerate((_SUB_IDX_FLIP0, _SUB_IDX_FLIP1)):
        p0 = flat[:, s_idxs[0], :]
        p1 = flat[:, s_idxs[1], :]
        m0 = p0.mean(axis=1)
        m1 = p1.mean(axis=1)

        for diff in (0, 1):
            if diff == 0:
                b0 = np.clip(np.round(m0 / 17.0), 0, 15).astype(np.int32)
                b1 = np.clip(np.round(m1 / 17.0), 0, 15).astype(np.int32)
                c0 = b0 * 17
                c1 = b1 * 17
                hdr = (
                    (b0[:, 0].astype(np.uint64) << 60)
                    | (b1[:, 0].astype(np.uint64) << 56)
                    | (b0[:, 1].astype(np.uint64) << 52)
                    | (b1[:, 1].astype(np.uint64) << 48)
                    | (b0[:, 2].astype(np.uint64) << 44)
                    | (b1[:, 2].astype(np.uint64) << 40)
                )
            else:
                b0 = np.clip(np.round(m0 * (31.0 / 255.0)), 0, 31).astype(np.int32)
                b1_raw = np.clip(np.round(m1 * (31.0 / 255.0)), 0, 31).astype(np.int32)
                delta = np.clip(b1_raw - b0, -4, 3)
                b1 = b0 + delta
                c0 = (b0 << 3) | (b0 >> 2)
                c1 = (b1 << 3) | (b1 >> 2)
                d_bits = (delta & 7).astype(np.uint64)
                hdr = (
                    (b0[:, 0].astype(np.uint64) << 59)
                    | (d_bits[:, 0] << 56)
                    | (b0[:, 1].astype(np.uint64) << 51)
                    | (d_bits[:, 1] << 48)
                    | (b0[:, 2].astype(np.uint64) << 43)
                    | (d_bits[:, 2] << 40)
                    | (np.uint64(1) << 33)
                )
            if flip:
                hdr |= np.uint64(1) << 32

            t0, l0, e0 = _fit_etc2_subblock(p0, c0)
            t1, l1, e1 = _fit_etc2_subblock(p1, c1)
            tot_e = e0 + e1

            lvls_full = np.empty((n, 16), dtype=np.int32)
            lvls_full[:, s_idxs[0]] = l0
            lvls_full[:, s_idxs[1]] = l1
            msb_bits = LVL_TO_MSB[lvls_full]
            lsb_bits = LVL_TO_LSB[lvls_full]
            pix_word = (msb_bits << (shifts + np.uint64(16))).sum(axis=1) | (
                lsb_bits << shifts
            ).sum(axis=1)

            word = hdr | (t0.astype(np.uint64) << 37) | (t1.astype(np.uint64) << 34) | pix_word
            better = tot_e < best_err
            best_err = np.where(better, tot_e, best_err)
            best_words = np.where(better, word, best_words)

    return best_words.astype(">u8").tobytes()


def encode_eac_alpha_blocks(blocks_xy_a: np.ndarray) -> bytes:
    """Encode (N, 4_x, 4_y) uint8 blocks to big-endian 64-bit EAC alpha bytes."""
    n = blocks_xy_a.shape[0]
    a = blocks_xy_a.reshape(n, 16).astype(np.int32)
    a_min = a.min(axis=1)
    a_max = a.max(axis=1)
    span = (a_max - a_min).astype(np.float32)

    # Constant blocks (e.g. ocean/flat terrain) need zero search: base=a_min, mult=0, table=0.
    best_words = a_min.astype(np.uint64) << 56
    non_flat_idx = np.flatnonzero(span > 0.0)
    if non_flat_idx.size == 0:
        return best_words.astype(">u8").tobytes()

    a_nf = a[non_flat_idx]
    min_nf = a_min[non_flat_idx]
    max_nf = a_max[non_flat_idx]
    span_nf = span[non_flat_idx]
    m_nf = a_nf.shape[0]

    best_err = np.full(m_nf, 1 << 60, dtype=np.int64)
    best_nf = np.zeros(m_nf, dtype=np.uint64)
    shifts = 45 - 3 * np.arange(16, dtype=np.uint64)

    for t in range(16):
        mods = EAC_MODS[t]
        m_est = np.round(span_nf / EAC_SPAN[t]).astype(np.int32)
        for dm in (-1, 0, 1):
            mult = np.clip(m_est + dm, 1, 15)
            b_est = np.round(
                0.5 * ((min_nf - EAC_MIN[t] * mult) + (max_nf - EAC_MAX[t] * mult))
            )
            base = np.clip(b_est, 0, 255).astype(np.int32)

            pred = np.clip(base[:, None] + mult[:, None] * mods[None, :], 0, 255)
            d = pred[:, None, :] - a_nf[:, :, None]
            sq = d * d
            idx = sq.argmin(axis=2)
            err = sq.min(axis=2).sum(axis=1, dtype=np.int64)

            better = err < best_err
            if np.any(better):
                pix_word = (idx.astype(np.uint64) << shifts[None, :]).sum(axis=1)
                word = (
                    (base.astype(np.uint64) << 56)
                    | (mult.astype(np.uint64) << 52)
                    | (np.uint64(t) << 48)
                    | pix_word
                )
                best_err = np.where(better, err, best_err)
                best_nf = np.where(better, word, best_nf)

    best_words[non_flat_idx] = best_nf
    return best_words.astype(">u8").tobytes()


def encode_mip_etc2(arr: np.ndarray, has_alpha: bool) -> bytes:
    """Encode one mip image (RGB or RGBA) into packed ETC2 / ETC2_EAC bytes."""
    padded, bw, bh = _pad_to_blocks(arr)
    blocks = _to_column_major_blocks(padded, bw, bh)  # (bh, bw, 4, 4, C)
    total_blocks = bh * bw
    flat_blocks = blocks.reshape(total_blocks, 4, 4, arr.shape[2])

    chunk_blocks = 16384
    if not has_alpha:
        parts = [
            encode_etc2_rgb_blocks(flat_blocks[i : i + chunk_blocks, :, :, :3])
            for i in range(0, total_blocks, chunk_blocks)
        ]
        return b"".join(parts)

    parts = []
    for i in range(0, total_blocks, chunk_blocks):
        chunk = flat_blocks[i : i + chunk_blocks]
        eac_bytes = encode_eac_alpha_blocks(chunk[:, :, :, 3])
        rgb_bytes = encode_etc2_rgb_blocks(chunk[:, :, :, :3])
        # Interleave 8-byte EAC alpha + 8-byte ETC2 RGB per 4x4 block.
        eac_u64 = np.frombuffer(eac_bytes, dtype=">u8")
        rgb_u64 = np.frombuffer(rgb_bytes, dtype=">u8")
        interleaved = np.empty((eac_u64.size, 2), dtype=">u8")
        interleaved[:, 0] = eac_u64
        interleaved[:, 1] = rgb_u64
        parts.append(interleaved.tobytes())
    return b"".join(parts)


def write_ktx1(
    output_path: Path,
    mips: list[np.ndarray],
    has_alpha: bool,
    encoder: Callable[[np.ndarray, bool], bytes],
) -> None:
    """Write a Khronos KTX1 little-endian container with full mip chain."""
    output_path.parent.mkdir(parents=True, exist_ok=True)
    gl_internal = GL_COMPRESSED_RGBA8_ETC2_EAC if has_alpha else GL_COMPRESSED_RGB8_ETC2
    gl_base = GL_RGBA if has_alpha else GL_RGB
    width = mips[0].shape[1]
    height = mips[0].shape[0]

    header = struct.pack(
        "<12s13I",
        KTX1_MAGIC,
        KTX_ENDIANNESS_LE,
        0,  # glType (compressed)
        1,  # glTypeSize
        0,  # glFormat (compressed)
        gl_internal,
        gl_base,
        width,
        height,
        0,  # pixelDepth
        0,  # numberOfArrayElements
        1,  # numberOfFaces
        len(mips),
        0,  # bytesOfKeyValueData
    )

    with open(output_path, "wb") as f:
        f.write(header)
        for level, mip in enumerate(mips):
            encoded = encoder(mip, has_alpha)
            image_size = len(encoded)
            f.write(struct.pack("<I", image_size))
            f.write(encoded)
            pad = (4 - (image_size % 4)) % 4
            if pad:
                f.write(b"\x00" * pad)


def try_toktx_supports_etc2_ktx1() -> bool:
    """Check whether Khronos toktx is on PATH and supports raw KTX1 ETC2 encoding."""
    exe = shutil.which("toktx")
    if not exe:
        return False
    try:
        res = subprocess.run([exe, "--help"], capture_output=True, text=True, timeout=5)
        help_txt = res.stdout + res.stderr
        return "--etc1" in help_txt or "GL_COMPRESSED_RGB8_ETC2" in help_txt
    except Exception:
        return False


def verify_ktx1_file(path: Path, expected_format: int) -> None:
    data = path.read_bytes()
    assert len(data) >= 64, f"{path}: truncated header"
    fields = struct.unpack("<12s13I", data[:64])
    assert fields[0] == KTX1_MAGIC, f"{path}: invalid magic"
    assert fields[1] == KTX_ENDIANNESS_LE, f"{path}: invalid endianness"
    assert fields[5] == expected_format, f"{path}: unexpected glInternalFormat 0x{fields[5]:x}"
    assert fields[7] == TARGET_WIDTH and fields[8] == TARGET_HEIGHT, f"{path}: unexpected dims"
    assert fields[12] == EXPECTED_MIPS, f"{path}: expected {EXPECTED_MIPS} mips, got {fields[12]}"

    pos = 64 + fields[13]
    for level in range(EXPECTED_MIPS):
        assert pos + 4 <= len(data), f"{path}: truncated mip {level} size"
        (img_size,) = struct.unpack("<I", data[pos : pos + 4])
        pos += 4
        assert pos + img_size <= len(data), f"{path}: truncated mip {level} payload"
        pos += (img_size + 3) & ~3


def build_all_assets(cache_dir: Path, output_dir: Path, skip_download: bool) -> None:
    paths = download_sources(cache_dir, skip_download=skip_download)

    if try_toktx_supports_etc2_ktx1():
        print("[encoder] toktx detected, using vectorized NumPy mip+ETC2 pipeline for exact wrap/clamp.")
    else:
        print("[encoder] Using vectorized NumPy ETC2/EAC encoder (0 block Python loops).")

    # 1. Day map
    with Image.open(paths["day"]) as im:
        day_raw = np.asarray(im.convert("RGB"), dtype=np.uint8)
    day_4k = resize_equirectangular_lanczos(day_raw, TARGET_WIDTH, TARGET_HEIGHT)
    day_mips = generate_mip_chain(day_4k)
    day_out = output_dir / "earth_day.ktx"
    write_ktx1(day_out, day_mips, has_alpha=False, encoder=encode_mip_etc2)
    verify_ktx1_file(day_out, GL_COMPRESSED_RGB8_ETC2)
    print(f"[written] {day_out} ({day_out.stat().st_size:,} bytes)")

    # 2. Night map
    with Image.open(paths["night"]) as im:
        night_raw = np.asarray(im.convert("RGB"), dtype=np.uint8)
    night_4k = resize_equirectangular_lanczos(night_raw, TARGET_WIDTH, TARGET_HEIGHT)
    night_mips = generate_mip_chain(night_4k)
    night_out = output_dir / "earth_night.ktx"
    write_ktx1(night_out, night_mips, has_alpha=False, encoder=encode_mip_etc2)
    verify_ktx1_file(night_out, GL_COMPRESSED_RGB8_ETC2)
    print(f"[written] {night_out} ({night_out.stat().st_size:,} bytes)")

    # 3. Cloud map
    with Image.open(paths["clouds"]) as im:
        clouds_raw = np.asarray(im.convert("RGB"), dtype=np.uint8)
    clouds_4k = resize_equirectangular_lanczos(clouds_raw, TARGET_WIDTH, TARGET_HEIGHT)
    clouds_mips = generate_mip_chain(clouds_4k)
    clouds_out = output_dir / "earth_clouds.ktx"
    write_ktx1(clouds_out, clouds_mips, has_alpha=False, encoder=encode_mip_etc2)
    verify_ktx1_file(clouds_out, GL_COMPRESSED_RGB8_ETC2)
    print(f"[written] {clouds_out} ({clouds_out.stat().st_size:,} bytes)")

    # 4. Normal XY + Ocean Specular + Height map
    norm_spec_4k = synthesize_norm_spec(paths)
    norm_spec_mips = generate_mip_chain(norm_spec_4k, renormalize_xy=True)
    norm_out = output_dir / "earth_norm_spec.ktx"
    write_ktx1(norm_out, norm_spec_mips, has_alpha=True, encoder=encode_mip_etc2)
    verify_ktx1_file(norm_out, GL_COMPRESSED_RGBA8_ETC2_EAC)
    print(f"[written] {norm_out} ({norm_out.stat().st_size:,} bytes)")

    total = sum(p.stat().st_size for p in (day_out, night_out, clouds_out, norm_out))
    print(f"[total] 4 KTX1 textures = {total:,} bytes ({total / (1024 * 1024):.2f} MiB)")


def main() -> int:
    repo_root = Path(__file__).resolve().parent.parent
    parser = argparse.ArgumentParser(description="Prepare 4K NASA KTX1/ETC2 assets.")
    parser.add_argument(
        "--cache-dir",
        type=Path,
        default=default_cache_dir(),
        help="Download cache directory (defaults to OS temp directory).",
    )
    parser.add_argument(
        "--output-dir",
        type=Path,
        default=repo_root / "app" / "src" / "main" / "assets" / "textures",
        help="Target directory for .ktx assets.",
    )
    parser.add_argument(
        "--offline",
        "--skip-download",
        dest="skip_download",
        action="store_true",
        help="Reuse existing cached files without downloading.",
    )
    args = parser.parse_args()

    build_all_assets(
        cache_dir=args.cache_dir,
        output_dir=args.output_dir,
        skip_download=args.skip_download,
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
