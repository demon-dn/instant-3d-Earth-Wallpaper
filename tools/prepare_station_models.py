#!/usr/bin/env python3
"""
Deterministic procedural Binary glTF 2.0 (.glb) generator for Earth3DWallpaper (Revision 2000).

Generates 100% original low-poly 3D space station miniatures using only Python stdlib:
  - app/src/main/assets/models/iss.glb     (~900..1700 tris, 109 m x 73 m proportions)
  - app/src/main/assets/models/tianhe.glb  (~600..1100 tris, 55 m x 39 m T-silhouette)

Model local coordinate convention (normalized so max half-extent == 1.0):
  - X axis [-1, +1]: major span (ISS Integrated Truss S6..P6 / Tiangong Wentian-Mengtian T-bar)
  - Y axis         : base normal of the solar array plane (+Y zenith-facing, -Y nadir-facing)
  - Z axis         : perpendicular horizontal axis (ISS pressurized spine / Tiangong Tianhe stem)

Vertex attributes (1 primitive, mode 4 TRIANGLES, UNSIGNED_SHORT indices):
  - POSITION : VEC3 FLOAT
  - NORMAL   : VEC3 FLOAT (outward-facing, verified against CCW triangle winding)
  - COLOR_0  : VEC4 FLOAT (RGB base color, A material tag:
                 0.15 = matte pressurized module,
                 0.45 = copper-gold mast / MLI foil,
                 0.50 = silver thermal radiator,
                 0.90 = glossy dark-blue solar panel with metallic specular)

Combined weight of iss.glb + tianhe.glb is strictly < 100 KB (< 100,000 bytes).
License of generated geometry: CC0 1.0 Universal / GNU GPL v3.0-or-later.
"""

from __future__ import annotations

import json
import math
import struct
from pathlib import Path
from typing import Dict, List, Sequence, Tuple

Vec3 = Tuple[float, float, float]
Vec4 = Tuple[float, float, float, float]

# Material palette (RGB + material alpha tag)
MAT_MODULE_WHITE: Vec4 = (0.918, 0.937, 0.961, 0.15)     # #EAEFF5 matte white module
MAT_MODULE_RING: Vec4 = (0.780, 0.820, 0.871, 0.20)      # #C7D1DE structural collar / ring
MAT_TRUSS_METAL: Vec4 = (0.835, 0.863, 0.902, 0.38)      # #D5DCE6 aluminum truss framework
MAT_RADIATOR_SILVER: Vec4 = (0.796, 0.827, 0.871, 0.50)  # #CBD3DE corrugated thermal radiator
MAT_GOLD_MAST: Vec4 = (0.788, 0.576, 0.294, 0.45)        # #C9934B copper-gold mast / MLI foil
MAT_SOLAR_BLUE: Vec4 = (0.063, 0.145, 0.267, 0.90)       # #102544 deep blue solar array cells


def v_sub(a: Vec3, b: Vec3) -> Vec3:
    return (a[0] - b[0], a[1] - b[1], a[2] - b[2])


def v_add(a: Vec3, b: Vec3) -> Vec3:
    return (a[0] + b[0], a[1] + b[1], a[2] + b[2])


def v_scale(a: Vec3, s: float) -> Vec3:
    return (a[0] * s, a[1] * s, a[2] * s)


def v_dot(a: Vec3, b: Vec3) -> float:
    return a[0] * b[0] + a[1] * b[1] + a[2] * b[2]


def v_cross(a: Vec3, b: Vec3) -> Vec3:
    return (
        a[1] * b[2] - a[2] * b[1],
        a[2] * b[0] - a[0] * b[2],
        a[0] * b[1] - a[1] * b[0],
    )


def v_norm(a: Vec3) -> Vec3:
    length = math.sqrt(max(v_dot(a, a), 1e-16))
    return (a[0] / length, a[1] / length, a[2] / length)


def rotate_euler_xyz(v: Vec3, rx_deg: float, ry_deg: float, rz_deg: float) -> Vec3:
    x, y, z = v
    if rx_deg != 0.0:
        r = math.radians(rx_deg)
        c, s = math.cos(r), math.sin(r)
        y, z = y * c - z * s, y * s + z * c
    if ry_deg != 0.0:
        r = math.radians(ry_deg)
        c, s = math.cos(r), math.sin(r)
        x, z = x * c + z * s, -x * s + z * c
    if rz_deg != 0.0:
        r = math.radians(rz_deg)
        c, s = math.cos(r), math.sin(r)
        x, y = x * c - y * s, x * s + y * c
    return (x, y, z)


class MeshBuilder:
    def __init__(self, name: str) -> None:
        self.name = name
        self.positions: List[Vec3] = []
        self.normals: List[Vec3] = []
        self.colors: List[Vec4] = []
        self.indices: List[int] = []
        self._dedup: Dict[Tuple[int, ...], int] = {}

    def add_vertex(self, pos: Vec3, normal: Vec3, color: Vec4) -> int:
        nrm = v_norm(normal)
        key = (
            round(pos[0] * 10000),
            round(pos[1] * 10000),
            round(pos[2] * 10000),
            round(nrm[0] * 2000),
            round(nrm[1] * 2000),
            round(nrm[2] * 2000),
            round(color[0] * 1000),
            round(color[1] * 1000),
            round(color[2] * 1000),
            round(color[3] * 1000),
        )
        existing = self._dedup.get(key)
        if existing is not None:
            return existing
        idx = len(self.positions)
        if idx >= 65535:
            raise ValueError(f"{self.name}: vertex count exceeds UNSIGNED_SHORT limit")
        self.positions.append(pos)
        self.normals.append(nrm)
        self.colors.append(color)
        self._dedup[key] = idx
        return idx

    def add_tri(self, i0: int, i1: int, i2: int) -> None:
        if i0 == i1 or i1 == i2 or i0 == i2:
            return
        p0, p1, p2 = self.positions[i0], self.positions[i1], self.positions[i2]
        face_n = v_cross(v_sub(p1, p0), v_sub(p2, p0))
        avg_n = v_add(v_add(self.normals[i0], self.normals[i1]), self.normals[i2])
        # Enforce strict counter-clockwise outward winding for GL_CULL_FACE = GL_BACK
        if v_dot(face_n, avg_n) < 0.0:
            self.indices.extend((i0, i2, i1))
        else:
            self.indices.extend((i0, i1, i2))

    def add_panel_sheet(
        self,
        center: Vec3,
        half_w: float,
        half_thick: float,
        half_len: float,
        color: Vec4,
        segs_w: int = 2,
        segs_len: int = 2,
        rot_deg: Vec3 = (0.0, 0.0, 0.0),
    ) -> None:
        """
        Double-sided gridded flat plate (+Y and -Y faces with shared grid vertices).
        Achieves ~1.0 vertex per triangle while preserving flat normals for crisp specular glints.
        """
        rx, ry, rz = rot_deg
        cx, cy, cz = center

        for sign_y in (1.0, -1.0):
            n_world = rotate_euler_xyz((0.0, sign_y, 0.0), rx, ry, rz)
            grid: List[List[int]] = []
            for iw in range(segs_w + 1):
                fx = -half_w + (2.0 * half_w * iw) / segs_w
                row: List[int] = []
                for il in range(segs_len + 1):
                    fz = -half_len + (2.0 * half_len * il) / segs_len
                    pt = v_add((cx, cy, cz), rotate_euler_xyz((fx, sign_y * half_thick, fz), rx, ry, rz))
                    row.append(self.add_vertex(pt, n_world, color))
                grid.append(row)

            for iw in range(segs_w):
                for il in range(segs_len):
                    a, b = grid[iw][il], grid[iw + 1][il]
                    c, d = grid[iw + 1][il + 1], grid[iw][il + 1]
                    self.add_tri(a, b, c)
                    self.add_tri(a, c, d)

    def add_lathe(
        self,
        origin: Vec3,
        axis_dir: Vec3,
        stations: Sequence[Tuple[float, float, Vec4]],
        sides: int,
        cap_start: bool = True,
        cap_end: bool = True,
    ) -> None:
        """
        Multi-section stepped cylinder/frustum sharing ring vertices when consecutive stations
        have matching material color (~0.55 vertices per triangle).
        Each station is (axial_offset, radius, color).
        """
        axis = v_norm(axis_dir)
        ref = (0.0, 1.0, 0.0) if abs(axis[1]) < 0.9 else (1.0, 0.0, 0.0)
        u = v_norm(v_cross(ref, axis))
        w = v_norm(v_cross(axis, u))
        rad_dirs = [
            v_add(v_scale(u, math.cos(2.0 * math.pi * i / sides)), v_scale(w, math.sin(2.0 * math.pi * i / sides)))
            for i in range(sides)
        ]

        rings: List[List[int]] = []
        for idx, (t, radius, col) in enumerate(stations):
            prev_t, prev_r, _ = stations[max(idx - 1, 0)]
            next_t, next_r, _ = stations[min(idx + 1, len(stations) - 1)]
            dt = next_t - prev_t
            slope = (prev_r - next_r) / dt if abs(dt) > 1e-5 else 0.0
            center = v_add(origin, v_scale(axis, t))
            ring: List[int] = []
            for i in range(sides):
                nrm = v_norm(v_add(rad_dirs[i], v_scale(axis, slope)))
                pos = v_add(center, v_scale(rad_dirs[i], radius))
                ring.append(self.add_vertex(pos, nrm, col))
            rings.append(ring)

        for seg in range(len(stations) - 1):
            r_a, r_b = rings[seg], rings[seg + 1]
            # Skip zero-length colour-jump steps unless radius also changes
            if abs(stations[seg + 1][0] - stations[seg][0]) < 1e-5 and abs(stations[seg + 1][1] - stations[seg][1]) < 1e-5:
                continue
            for i in range(sides):
                j = (i + 1) % sides
                self.add_tri(r_a[i], r_a[j], r_b[j])
                self.add_tri(r_a[i], r_b[j], r_b[i])

        if cap_start and stations[0][1] > 1e-5:
            t0, rad0, col0 = stations[0]
            p0 = v_add(origin, v_scale(axis, t0))
            n0 = v_scale(axis, -1.0)
            c0 = self.add_vertex(p0, n0, col0)
            cap0 = [self.add_vertex(v_add(p0, v_scale(rad_dirs[i], rad0)), n0, col0) for i in range(sides)]
            for i in range(sides):
                self.add_tri(c0, cap0[(i + 1) % sides], cap0[i])

        if cap_end and stations[-1][1] > 1e-5:
            t1, rad1, col1 = stations[-1]
            p1 = v_add(origin, v_scale(axis, t1))
            n1 = axis
            c1 = self.add_vertex(p1, n1, col1)
            cap1 = [self.add_vertex(v_add(p1, v_scale(rad_dirs[i], rad1)), n1, col1) for i in range(sides)]
            for i in range(sides):
                self.add_tri(c1, cap1[i], cap1[(i + 1) % sides])

    def add_cylinder(
        self,
        p0: Vec3,
        p1: Vec3,
        r0: float,
        r1: float,
        sides: int,
        color: Vec4,
        cap_start: bool = True,
        cap_end: bool = True,
    ) -> None:
        axis_vec = v_sub(p1, p0)
        length = math.sqrt(max(v_dot(axis_vec, axis_vec), 1e-12))
        self.add_lathe(
            origin=p0,
            axis_dir=axis_vec,
            stations=((0.0, r0, color), (length, r1, color)),
            sides=sides,
            cap_start=cap_start,
            cap_end=cap_end,
        )

    def add_ellipsoid(
        self,
        center: Vec3,
        radii: Vec3,
        stacks: int,
        slices: int,
        color: Vec4,
    ) -> None:
        rx, ry, rz = radii
        cx, cy, cz = center
        grid: List[List[int]] = []

        for st in range(stacks + 1):
            phi = math.pi * st / stacks
            sp, cp = math.sin(phi), math.cos(phi)
            row: List[int] = []
            for sl in range(slices):
                theta = 2.0 * math.pi * sl / slices
                ct, st_ang = math.cos(theta), math.sin(theta)
                ux, uy, uz = sp * ct, cp, sp * st_ang
                pos = (cx + rx * ux, cy + ry * uy, cz + rz * uz)
                nrm = v_norm((ux / max(rx, 1e-5), uy / max(ry, 1e-5), uz / max(rz, 1e-5)))
                row.append(self.add_vertex(pos, nrm, color))
            grid.append(row)

        for st in range(stacks):
            for sl in range(slices):
                nxt = (sl + 1) % slices
                a, b = grid[st][sl], grid[st][nxt]
                c, d = grid[st + 1][nxt], grid[st + 1][sl]
                if st > 0:
                    self.add_tri(a, d, c)
                if st < stacks - 1:
                    self.add_tri(a, c, b)

    def add_double_solar_wing(
        self,
        root: Vec3,
        direction_z: float,
        wing_length: float,
        blanket_half_w: float,
        mast_gap: float,
        segs_w: int = 1,
        segs_len: int = 3,
    ) -> None:
        """Adds a signature double-blanket solar array wing with a central copper-gold mast."""
        rx, ry, rz = root
        sign_z = 1.0 if direction_z >= 0.0 else -1.0

        yoke_len = 1.4
        span_center_z = rz + sign_z * (yoke_len + wing_length * 0.5)

        # Central copper-gold deployment mast
        self.add_cylinder(
            (rx, ry, rz),
            (rx, ry, rz + sign_z * (yoke_len + wing_length)),
            mast_gap * 0.58,
            mast_gap * 0.42,
            5,
            MAT_GOLD_MAST,
            cap_start=False,
            cap_end=False,
        )

        # Twin dark-blue photovoltaic blankets flanking the central mast
        offset_x = mast_gap + blanket_half_w
        for side in (-1.0, 1.0):
            self.add_panel_sheet(
                center=(rx + side * offset_x, ry, span_center_z),
                half_w=blanket_half_w,
                half_thick=0.14,
                half_len=wing_length * 0.49,
                color=MAT_SOLAR_BLUE,
                segs_w=segs_w,
                segs_len=segs_len,
            )

        # Gold cross-batten at tip
        self.add_cylinder(
            (rx - (offset_x + blanket_half_w), ry, rz + sign_z * (yoke_len + wing_length)),
            (rx + (offset_x + blanket_half_w), ry, rz + sign_z * (yoke_len + wing_length)),
            0.22,
            0.22,
            4,
            MAT_GOLD_MAST,
            cap_start=False,
            cap_end=False,
        )

    def normalize_to_unit_half_extent(self) -> float:
        max_abs = max(
            max(abs(p[0]), abs(p[1]), abs(p[2]))
            for p in self.positions
        )
        if max_abs <= 1e-8:
            raise ValueError(f"{self.name}: degenerate zero-size mesh")
        inv = 1.0 / max_abs
        self.positions = [(p[0] * inv, p[1] * inv, p[2] * inv) for p in self.positions]
        return max_abs

    @property
    def triangle_count(self) -> int:
        return len(self.indices) // 3

    def bounds(self) -> Tuple[Vec3, Vec3]:
        xs = [p[0] for p in self.positions]
        ys = [p[1] for p in self.positions]
        zs = [p[2] for p in self.positions]
        return (min(xs), min(ys), min(zs)), (max(xs), max(ys), max(zs))


def build_iss_mesh() -> MeshBuilder:
    """
    Procedural International Space Station (109 m x 73 m):
      - Integrated Truss S6..P6 along X (-54.5 .. +54.5 m)
      - 8 double Solar Array Wings (4 Port, 4 Starboard, forward +Z and aft -Z, -36.5 .. +36.5 m)
      - Radiators S1/P1 (triple panels) and S4/P4
      - Pressurized spine along Z: Zvezda, Zarya, Nauka+Prichal, Rassvet/Poisk,
        Unity, Tranquility+Cupola, Destiny, Harmony, Columbus (ESA), Kibo (JAXA)
    """
    m = MeshBuilder("ISS")
    truss_y = 2.1
    truss_z = 0.0

    # 1. Integrated Truss S6..P6 as a continuous multi-bay lathe (-54.5 .. +54.5 m)
    m.add_lathe(
        origin=(0.0, truss_y, truss_z),
        axis_dir=(1.0, 0.0, 0.0),
        stations=(
            (-54.5, 1.00, MAT_TRUSS_METAL),
            (-32.6, 1.15, MAT_TRUSS_METAL),
            (-32.5, 1.80, MAT_GOLD_MAST),
            (-29.5, 1.80, MAT_GOLD_MAST),
            (-29.4, 1.32, MAT_TRUSS_METAL),
            (-12.0, 1.35, MAT_TRUSS_METAL),
            (0.0, 1.55, MAT_MODULE_RING),
            (12.0, 1.35, MAT_TRUSS_METAL),
            (29.4, 1.32, MAT_TRUSS_METAL),
            (29.5, 1.80, MAT_GOLD_MAST),
            (32.5, 1.80, MAT_GOLD_MAST),
            (32.6, 1.15, MAT_TRUSS_METAL),
            (54.5, 1.00, MAT_TRUSS_METAL),
        ),
        sides=6,
        cap_start=True,
        cap_end=True,
    )

    # 2. 8 Double Solar Array Wings (4 Port, 4 Starboard -> Z in -36.5 .. +36.5 m = 73.0 m)
    for wx in (-49.8, -37.2, 37.2, 49.8):
        m.add_cylinder(
            (wx, truss_y, truss_z - 1.6),
            (wx, truss_y, truss_z + 1.6),
            1.02,
            1.02,
            6,
            MAT_GOLD_MAST,
            cap_start=False,
            cap_end=False,
        )
        m.add_double_solar_wing(
            root=(wx, truss_y, truss_z + 1.6),
            direction_z=1.0,
            wing_length=33.5,
            blanket_half_w=2.35,
            mast_gap=0.45,
            segs_w=2,
            segs_len=2,
        )
        m.add_double_solar_wing(
            root=(wx, truss_y, truss_z - 1.6),
            direction_z=-1.0,
            wing_length=33.5,
            blanket_half_w=2.35,
            mast_gap=0.45,
            segs_w=2,
            segs_len=2,
        )

    # 3. Thermal Radiators: triple aft radiators on P1/S1 + outboard radiators on P4/S4
    for sign_x in (-1.0, 1.0):
        for idx, offset in enumerate((-2.3, 0.0, 2.3)):
            rx = sign_x * (12.8 + offset)
            m.add_panel_sheet(
                center=(rx, truss_y - 1.2, truss_z - 9.6),
                half_w=0.92,
                half_thick=0.11,
                half_len=7.5,
                color=MAT_RADIATOR_SILVER,
                segs_w=1,
                segs_len=2,
                rot_deg=(0.0, 0.0, sign_x * (28.0 + idx * 3.0)),
            )
        m.add_panel_sheet(
            center=(sign_x * 43.5, truss_y - 1.1, truss_z - 6.6),
            half_w=1.75,
            half_thick=0.11,
            half_len=4.9,
            color=MAT_RADIATOR_SILVER,
            segs_w=1,
            segs_len=1,
            rot_deg=(0.0, 0.0, sign_x * 42.0),
        )

    # 4. Central Pressurized Spine along Z (Zvezda -> Zarya -> PMA-1 -> Unity -> Destiny -> Harmony -> PMA-2)
    m.add_lathe(
        origin=(0.0, -0.2, 0.0),
        axis_dir=(0.0, 0.0, 1.0),
        stations=(
            (-33.0, 1.40, MAT_MODULE_RING),
            (-30.5, 2.15, MAT_MODULE_WHITE),
            (-23.0, 2.15, MAT_MODULE_WHITE),
            (-20.8, 1.45, MAT_GOLD_MAST),
            (-19.5, 1.90, MAT_MODULE_WHITE),
            (-17.6, 2.05, MAT_MODULE_WHITE),
            (-12.6, 2.12, MAT_GOLD_MAST),
            (-10.6, 2.12, MAT_GOLD_MAST),
            (-6.0, 1.90, MAT_MODULE_WHITE),
            (-4.6, 1.35, MAT_MODULE_RING),
            (-3.4, 2.20, MAT_MODULE_WHITE),
            (1.8, 2.20, MAT_MODULE_WHITE),
            (10.6, 2.15, MAT_MODULE_WHITE),
            (17.6, 2.22, MAT_MODULE_WHITE),
            (20.4, 1.05, MAT_MODULE_RING),
        ),
        sides=10,
        cap_start=True,
        cap_end=True,
    )

    # Zvezda & Nauka small lateral solar wings
    for sign_x in (-1.0, 1.0):
        m.add_panel_sheet((sign_x * 6.2, -0.2, -26.2), 4.3, 0.12, 1.20, MAT_SOLAR_BLUE, 1, 1)
        m.add_panel_sheet((sign_x * 5.1, -7.8, -19.5), 3.3, 0.11, 1.00, MAT_SOLAR_BLUE, 1, 1)

    # Nauka (MLM) + spherical Prichal node (-Y), Poisk (+Y), Rassvet (-Y)
    m.add_lathe(
        origin=(0.0, 0.0, -19.5),
        axis_dir=(0.0, -1.0, 0.0),
        stations=(
            (-5.8, 1.15, MAT_MODULE_WHITE),
            (-1.5, 1.30, MAT_MODULE_WHITE),
            (1.6, 1.95, MAT_MODULE_WHITE),
            (12.4, 1.55, MAT_MODULE_WHITE),
            (13.8, 1.65, MAT_MODULE_RING),
            (15.2, 0.90, MAT_MODULE_RING),
        ),
        sides=8,
        cap_start=True,
        cap_end=True,
    )
    m.add_cylinder((0.0, -1.8, -11.6), (0.0, -7.0, -11.6), 1.20, 1.15, 8, MAT_MODULE_WHITE, cap_start=False)

    # Tranquility (Node 3) + nadir Cupola (-X)
    m.add_cylinder((-1.8, -0.2, -0.8), (-8.6, -0.2, -0.8), 2.10, 2.05, 8, MAT_MODULE_WHITE, cap_start=False)
    m.add_cylinder((-5.6, -2.1, -0.8), (-5.6, -3.6, -0.8), 1.45, 0.95, 8, MAT_GOLD_MAST, cap_start=False)

    # Transverse Columbus (ESA +X) through Harmony to Kibo (JAXA -X) + ELM-PS + Exposed Facility
    m.add_lathe(
        origin=(0.0, -0.2, 14.2),
        axis_dir=(1.0, 0.0, 0.0),
        stations=(
            (-13.4, 2.20, MAT_MODULE_WHITE),
            (-2.0, 2.22, MAT_MODULE_WHITE),
            (2.0, 2.10, MAT_MODULE_WHITE),
            (9.2, 2.05, MAT_MODULE_WHITE),
        ),
        sides=10,
        cap_start=True,
        cap_end=True,
    )
    m.add_cylinder((-8.5, 1.6, 14.2), (-8.5, 5.8, 14.2), 1.95, 1.90, 8, MAT_MODULE_WHITE, cap_start=False)
    m.add_panel_sheet((-15.8, -0.4, 14.2), 2.3, 0.30, 1.8, MAT_RADIATOR_SILVER, 1, 1)

    m.normalize_to_unit_half_extent()
    return m


def build_tianhe_mesh() -> MeshBuilder:
    """
    Procedural Chinese Space Station Tiangong / CSS (55 m x 39 m, unmistakable T-silhouette):
      - Forward spherical docking hub + Wentian (-X) & Mengtian (+X) lab arms forming the T-bar
      - Stepped two-diameter Tianhe core module extending aft (-Z) with tail solar wings
      - Large end double solar array wings on the outer tips of Wentian & Mengtian (55 m X span)
      - Thermal radiator panels on Tianhe, Wentian, and Mengtian
    """
    m = MeshBuilder("Tiangong_CSS")
    hub_z = 8.2

    # 1. Forward Spherical Multi-Port Docking Hub + zenith/nadir docking ports
    m.add_ellipsoid((0.0, 0.0, hub_z), (2.35, 2.35, 2.35), 5, 10, MAT_MODULE_WHITE)
    m.add_lathe(
        origin=(0.0, 0.0, hub_z),
        axis_dir=(0.0, 1.0, 0.0),
        stations=(
            (-3.3, 1.10, MAT_GOLD_MAST),
            (-1.9, 1.25, MAT_GOLD_MAST),
            (1.9, 1.20, MAT_MODULE_RING),
            (3.2, 1.05, MAT_MODULE_RING),
        ),
        sides=8,
        cap_start=True,
        cap_end=True,
    )

    # 2. Tianhe Core Module (stem of the T along Z: forward port +11.6 m down to aft -19.5 m)
    m.add_lathe(
        origin=(0.0, 0.0, 0.0),
        axis_dir=(0.0, 0.0, 1.0),
        stations=(
            (-19.5, 0.95, MAT_GOLD_MAST),
            (-17.6, 1.55, MAT_MODULE_WHITE),
            (-9.8, 1.55, MAT_MODULE_WHITE),
            (-7.8, 2.15, MAT_MODULE_WHITE),
            (-2.7, 2.24, MAT_GOLD_MAST),
            (-1.4, 2.24, MAT_GOLD_MAST),
            (3.4, 2.15, MAT_MODULE_WHITE),
            (6.2, 1.55, MAT_MODULE_RING),
            (10.2, 1.35, MAT_MODULE_RING),
            (11.6, 1.10, MAT_MODULE_RING),
        ),
        sides=12,
        cap_start=True,
        cap_end=True,
    )

    # Tianhe tail solar array wings (spanning X = -10.5 .. +10.5 m at Z = -14.2 m) + radiator
    for sign_x in (-1.0, 1.0):
        m.add_panel_sheet((sign_x * 6.2, 0.0, -14.2), 4.3, 0.13, 1.45, MAT_SOLAR_BLUE, 1, 2)
    m.add_cylinder((-10.6, 0.0, -14.2), (10.6, 0.0, -14.2), 0.20, 0.20, 5, MAT_GOLD_MAST, cap_start=False, cap_end=False)
    m.add_panel_sheet((0.0, -2.55, -3.5), 0.12, 1.15, 4.2, MAT_RADIATOR_SILVER, 1, 2)

    # 3. Wentian (-X) and Mengtian (+X) Laboratory Modules + end copper booms (-27.5 .. +27.5 m = 55.0 m)
    m.add_lathe(
        origin=(0.0, 0.0, hub_z),
        axis_dir=(1.0, 0.0, 0.0),
        stations=(
            (-27.5, 0.55, MAT_GOLD_MAST),
            (-20.6, 0.72, MAT_GOLD_MAST),
            (-20.5, 1.30, MAT_GOLD_MAST),
            (-16.0, 1.45, MAT_GOLD_MAST),
            (-15.9, 2.10, MAT_MODULE_WHITE),
            (-4.2, 2.10, MAT_MODULE_WHITE),
            (-2.0, 1.35, MAT_MODULE_RING),
            (2.0, 1.35, MAT_MODULE_RING),
            (4.2, 2.10, MAT_MODULE_WHITE),
            (15.9, 2.10, MAT_MODULE_WHITE),
            (16.0, 1.45, MAT_GOLD_MAST),
            (20.5, 1.30, MAT_GOLD_MAST),
            (20.6, 0.72, MAT_GOLD_MAST),
            (27.5, 0.55, MAT_GOLD_MAST),
        ),
        sides=10,
        cap_start=True,
        cap_end=True,
    )

    for sign_x in (-1.0, 1.0):
        # Lab thermal radiator panel
        m.add_panel_sheet(
            center=(sign_x * 10.5, -2.45, hub_z - 1.2),
            half_w=4.2,
            half_thick=0.12,
            half_len=1.15,
            color=MAT_RADIATOR_SILVER,
            segs_w=2,
            segs_len=1,
            rot_deg=(24.0, 0.0, 0.0),
        )
        # Large end double solar array wings (+Z to +19.5 m, -Z to -19.5 m -> exact 39.0 m Z span!)
        wing_x = sign_x * 23.4
        m.add_double_solar_wing(
            root=(wing_x, 0.0, hub_z + 0.5),
            direction_z=1.0,
            wing_length=9.4,
            blanket_half_w=1.80,
            mast_gap=0.50,
            segs_w=2,
            segs_len=2,
        )
        m.add_double_solar_wing(
            root=(wing_x, 0.0, hub_z - 0.5),
            direction_z=-1.0,
            wing_length=25.8,
            blanket_half_w=1.80,
            mast_gap=0.50,
            segs_w=2,
            segs_len=3,
        )

    m.normalize_to_unit_half_extent()
    return m


def export_glb(mesh: MeshBuilder, out_path: Path) -> int:
    v_count = len(mesh.positions)
    i_count = len(mesh.indices)
    if v_count == 0 or i_count == 0 or i_count % 3 != 0:
        raise ValueError(f"{mesh.name}: invalid geometry counts V={v_count}, I={i_count}")

    pos_bytes = bytearray()
    norm_bytes = bytearray()
    col_bytes = bytearray()
    for p, n, c in zip(mesh.positions, mesh.normals, mesh.colors):
        pos_bytes.extend(struct.pack("<fff", p[0], p[1], p[2]))
        norm_bytes.extend(struct.pack("<fff", n[0], n[1], n[2]))
        col_bytes.extend(struct.pack("<ffff", c[0], c[1], c[2], c[3]))

    idx_bytes = bytearray()
    for idx in mesh.indices:
        idx_bytes.extend(struct.pack("<H", idx))
    while len(idx_bytes) % 4 != 0:
        idx_bytes.append(0)

    off_pos = 0
    off_norm = off_pos + len(pos_bytes)
    off_col = off_norm + len(norm_bytes)
    off_idx = off_col + len(col_bytes)

    bin_chunk = bytes(pos_bytes + norm_bytes + col_bytes + idx_bytes)
    min_b, max_b = mesh.bounds()

    gltf = {
        "asset": {
            "version": "2.0",
            "generator": "Earth3DWallpaper tools/prepare_station_models.py",
            "copyright": "CC0-1.0 OR GPL-3.0-or-later (Original procedural geometry)",
        },
        "scene": 0,
        "scenes": [{"nodes": [0]}],
        "nodes": [{"name": mesh.name, "mesh": 0}],
        "meshes": [
            {
                "name": mesh.name,
                "primitives": [
                    {
                        "attributes": {
                            "POSITION": 0,
                            "NORMAL": 1,
                            "COLOR_0": 2,
                        },
                        "indices": 3,
                        "mode": 4,
                    }
                ],
            }
        ],
        "buffers": [{"byteLength": len(bin_chunk)}],
        "bufferViews": [
            {"buffer": 0, "byteOffset": off_pos, "byteLength": len(pos_bytes), "target": 34962},
            {"buffer": 0, "byteOffset": off_norm, "byteLength": len(norm_bytes), "target": 34962},
            {"buffer": 0, "byteOffset": off_col, "byteLength": len(mesh.colors) * 16, "target": 34962},
            {"buffer": 0, "byteOffset": off_idx, "byteLength": i_count * 2, "target": 34963},
        ],
        "accessors": [
            {
                "bufferView": 0,
                "byteOffset": 0,
                "componentType": 5126,
                "count": v_count,
                "type": "VEC3",
                "min": [round(min_b[0], 6), round(min_b[1], 6), round(min_b[2], 6)],
                "max": [round(max_b[0], 6), round(max_b[1], 6), round(max_b[2], 6)],
            },
            {
                "bufferView": 1,
                "byteOffset": 0,
                "componentType": 5126,
                "count": v_count,
                "type": "VEC3",
            },
            {
                "bufferView": 2,
                "byteOffset": 0,
                "componentType": 5126,
                "count": v_count,
                "type": "VEC4",
            },
            {
                "bufferView": 3,
                "byteOffset": 0,
                "componentType": 5123,
                "count": i_count,
                "type": "SCALAR",
            },
        ],
    }

    json_raw = json.dumps(gltf, separators=(",", ":"), ensure_ascii=True).encode("ascii")
    pad_json = (4 - (len(json_raw) % 4)) % 4
    json_chunk = json_raw + (b" " * pad_json)

    total_length = 12 + 8 + len(json_chunk) + 8 + len(bin_chunk)
    out_path.parent.mkdir(parents=True, exist_ok=True)
    with out_path.open("wb") as f:
        f.write(struct.pack("<III", 0x46546C67, 2, total_length))
        f.write(struct.pack("<II", len(json_chunk), 0x4E4F534A))
        f.write(json_chunk)
        f.write(struct.pack("<II", len(bin_chunk), 0x004E4942))
        f.write(bin_chunk)

    return total_length


def main() -> None:
    repo_root = Path(__file__).resolve().parent.parent
    models_dir = repo_root / "app" / "src" / "main" / "assets" / "models"

    iss = build_iss_mesh()
    tianhe = build_tianhe_mesh()

    iss_path = models_dir / "iss.glb"
    tianhe_path = models_dir / "tianhe.glb"

    iss_bytes = export_glb(iss, iss_path)
    tianhe_bytes = export_glb(tianhe, tianhe_path)
    total_bytes = iss_bytes + tianhe_bytes

    iss_min, iss_max = iss.bounds()
    th_min, th_max = tianhe.bounds()

    print(
        f"iss.glb    : {iss_bytes:6d} B | verts={len(iss.positions):4d} | "
        f"tris={iss.triangle_count:4d} | "
        f"bounds=({iss_min[0]:.3f}..{iss_max[0]:.3f}, {iss_min[1]:.3f}..{iss_max[1]:.3f}, {iss_min[2]:.3f}..{iss_max[2]:.3f})"
    )
    print(
        f"tianhe.glb : {tianhe_bytes:6d} B | verts={len(tianhe.positions):4d} | "
        f"tris={tianhe.triangle_count:4d} | "
        f"bounds=({th_min[0]:.3f}..{th_max[0]:.3f}, {th_min[1]:.3f}..{th_max[1]:.3f}, {th_min[2]:.3f}..{th_max[2]:.3f})"
    )
    print(f"total      : {total_bytes:6d} B ({total_bytes / 1024.0:.2f} KiB)")

    if not (900 <= iss.triangle_count <= 1700):
        raise SystemExit(f"ERROR: iss.glb triangle count {iss.triangle_count} outside 900..1700")
    if not (600 <= tianhe.triangle_count <= 1100):
        raise SystemExit(f"ERROR: tianhe.glb triangle count {tianhe.triangle_count} outside 600..1100")
    if total_bytes >= 100_000:
        raise SystemExit(f"ERROR: combined GLB weight {total_bytes} B >= 100 KB limit")


if __name__ == "__main__":
    main()
