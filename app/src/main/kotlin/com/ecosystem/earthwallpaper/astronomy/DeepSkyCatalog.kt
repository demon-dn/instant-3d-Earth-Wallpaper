package com.ecosystem.earthwallpaper.astronomy

import com.ecosystem.earthwallpaper.model.DeepSkyObjectDef
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

object DeepSkyCatalog {
    val objects: List<DeepSkyObjectDef> = listOf(
        entry(
            id = "M31",
            raHours = 0.7123f,
            decDeg = 41.2689f,
            baseAngularRadiusRad = 0.028f,
            kind = DeepSkyObjectDef.KIND_GALAXY,
            r = 1.00f,
            g = 0.90f,
            b = 0.78f,
            defaultNameRu = "Галактика Андромеды (M31)",
            defaultNameEn = "Andromeda Galaxy (M31)",
        ),
        entry(
            id = "M42",
            raHours = 5.5881f,
            decDeg = -5.3911f,
            baseAngularRadiusRad = 0.015f,
            kind = DeepSkyObjectDef.KIND_NEBULA,
            r = 0.95f,
            g = 0.45f,
            b = 0.72f,
            defaultNameRu = "Туманность Ориона (M42)",
            defaultNameEn = "Orion Nebula (M42)",
        ),
        entry(
            id = "M45",
            raHours = 3.7900f,
            decDeg = 24.1167f,
            baseAngularRadiusRad = 0.018f,
            kind = DeepSkyObjectDef.KIND_CLUSTER,
            r = 0.58f,
            g = 0.78f,
            b = 1.00f,
            defaultNameRu = "Плеяды (M45)",
            defaultNameEn = "Pleiades (M45)",
        ),
        entry(
            id = "LMC",
            raHours = 5.3929f,
            decDeg = -69.7561f,
            baseAngularRadiusRad = 0.055f,
            kind = DeepSkyObjectDef.KIND_GALAXY,
            r = 0.84f,
            g = 0.88f,
            b = 1.00f,
            defaultNameRu = "Большое Магелланово Облако",
            defaultNameEn = "Large Magellanic Cloud",
        ),
        entry(
            id = "SMC",
            raHours = 0.8791f,
            decDeg = -72.8286f,
            baseAngularRadiusRad = 0.032f,
            kind = DeepSkyObjectDef.KIND_GALAXY,
            r = 0.82f,
            g = 0.86f,
            b = 0.98f,
            defaultNameRu = "Малое Магелланово Облако",
            defaultNameEn = "Small Magellanic Cloud",
        ),
        entry(
            id = "M51",
            raHours = 13.4980f,
            decDeg = 47.1953f,
            baseAngularRadiusRad = 0.010f,
            kind = DeepSkyObjectDef.KIND_GALAXY,
            r = 0.86f,
            g = 0.88f,
            b = 1.00f,
            defaultNameRu = "Галактика Водоворот (M51)",
            defaultNameEn = "Whirlpool Galaxy (M51)",
        ),
        entry(
            id = "M8",
            raHours = 18.0603f,
            decDeg = -24.3867f,
            baseAngularRadiusRad = 0.014f,
            kind = DeepSkyObjectDef.KIND_NEBULA,
            r = 0.98f,
            g = 0.42f,
            b = 0.58f,
            defaultNameRu = "Туманность Лагуна (M8)",
            defaultNameEn = "Lagoon Nebula (M8)",
        ),
        entry(
            id = "M13",
            raHours = 16.6948f,
            decDeg = 36.4597f,
            baseAngularRadiusRad = 0.010f,
            kind = DeepSkyObjectDef.KIND_CLUSTER,
            r = 1.00f,
            g = 0.92f,
            b = 0.76f,
            defaultNameRu = "Скопление Геркулеса (M13)",
            defaultNameEn = "Hercules Cluster (M13)",
        ),
    )

    fun findById(id: String): DeepSkyObjectDef? = objects.firstOrNull { it.id == id }

    fun equatorialUnitVector(raHours: Float, decDeg: Float): FloatArray {
        val raRad = raHours.toDouble() * (Math.PI / 12.0)
        val decRad = Math.toRadians(decDeg.toDouble())
        val cosDec = cos(decRad)
        val x = cosDec * sin(raRad)
        val y = sin(decRad)
        val z = cosDec * cos(raRad)
        val invLen = 1.0 / sqrt(x * x + y * y + z * z)
        return floatArrayOf(
            (x * invLen).toFloat(),
            (y * invLen).toFloat(),
            (z * invLen).toFloat(),
        )
    }

    private fun entry(
        id: String,
        raHours: Float,
        decDeg: Float,
        baseAngularRadiusRad: Float,
        kind: Int,
        r: Float,
        g: Float,
        b: Float,
        defaultNameRu: String,
        defaultNameEn: String,
    ): DeepSkyObjectDef {
        val eq = equatorialUnitVector(raHours, decDeg)
        return DeepSkyObjectDef(
            id = id,
            raHours = raHours,
            decDeg = decDeg,
            eqX = eq[0],
            eqY = eq[1],
            eqZ = eq[2],
            baseAngularRadiusRad = baseAngularRadiusRad,
            kind = kind,
            r = r,
            g = g,
            b = b,
            defaultNameRu = defaultNameRu,
            defaultNameEn = defaultNameEn,
        )
    }
}
