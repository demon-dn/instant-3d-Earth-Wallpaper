package com.ecosystem.earthwallpaper.astronomy

import com.ecosystem.earthwallpaper.gl.KtxTextureLoader
import com.ecosystem.earthwallpaper.settings.StarCatalogTier
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class StarCatalogLoaderTest {

    @Test
    fun parseCatalogReadsValidSyntheticStr1BufferZeroCopy() {
        val buf = buildSyntheticStr1(
            stars = listOf(
                floatArrayOf(0f, 1f, 0f, -1.46f, 0.0f),
                floatArrayOf(0f, 0f, 1f, 2.02f, 0.6f),
            ),
        )

        val header = StarCatalogLoader.parseHeader(buf)
        assertEquals(StarCatalogLoader.EXPECTED_VERSION, header.version)
        assertEquals(2, header.starCount)
        assertEquals(StarCatalogLoader.RECORD_SIZE_BYTES, header.recordSize)

        val catalog = StarCatalogLoader.parseCatalog(buf, StarCatalogTier.BSC5_STANDARD)
        assertEquals(StarCatalogTier.BSC5_STANDARD, catalog.tier)
        assertEquals(2, catalog.starCount)
        assertEquals(2 * StarCatalogLoader.RECORD_SIZE_BYTES, catalog.vertexFloatBuffer.remaining())
        assertEquals(ByteOrder.LITTLE_ENDIAN, catalog.vertexFloatBuffer.order())

        val floats = catalog.vertexFloatBuffer.asFloatBuffer()
        assertEquals(0f, floats.get(0), 1e-6f)
        assertEquals(1f, floats.get(1), 1e-6f)
        assertEquals(0f, floats.get(2), 1e-6f)
        assertEquals(-1.46f, floats.get(3), 1e-6f)
        assertEquals(0.0f, floats.get(4), 1e-6f)
    }

    @Test
    fun parseCatalogRejectsCorruptedHeaderAndTruncatedPayload() {
        val badMagic = buildSyntheticStr1(listOf(floatArrayOf(0f, 1f, 0f, 1.0f, 0.5f)))
        badMagic.put(0, 'X'.code.toByte())
        assertThrowsIllegalArgument { StarCatalogLoader.parseHeader(badMagic) }

        val badVersion = buildSyntheticStr1(listOf(floatArrayOf(0f, 1f, 0f, 1.0f, 0.5f)))
        badVersion.order(ByteOrder.LITTLE_ENDIAN).putInt(4, 2)
        assertThrowsIllegalArgument { StarCatalogLoader.parseHeader(badVersion) }

        val badRecordSize = buildSyntheticStr1(listOf(floatArrayOf(0f, 1f, 0f, 1.0f, 0.5f)))
        badRecordSize.order(ByteOrder.LITTLE_ENDIAN).putInt(12, 28)
        assertThrowsIllegalArgument { StarCatalogLoader.parseHeader(badRecordSize) }

        val truncatedPayload = ByteBuffer.allocate(StarCatalogLoader.HEADER_SIZE_BYTES + 12)
            .order(ByteOrder.LITTLE_ENDIAN)
        truncatedPayload.put("STR1".toByteArray(Charsets.US_ASCII))
        truncatedPayload.putInt(1)
        truncatedPayload.putInt(1)
        truncatedPayload.putInt(StarCatalogLoader.RECORD_SIZE_BYTES)
        truncatedPayload.flip()
        assertThrowsIllegalArgument {
            StarCatalogLoader.parseCatalog(truncatedPayload, StarCatalogTier.BSC5_STANDARD)
        }
    }

    @Test
    fun realBsc5AndHygBinAssetsAreValidAndAstronomicallyAccurate() {
        verifyRealCatalog(
            fileName = "bsc5.bin",
            tier = StarCatalogTier.BSC5_STANDARD,
            minStars = 8_500,
        )
        verifyRealCatalog(
            fileName = "hyg_high.bin",
            tier = StarCatalogTier.HYG_HIGH,
            minStars = 85_000,
        )
    }

    @Test
    fun realMilkyWayAndMoonKtxAssetsHaveValidHeadersAndMips() {
        val milkyWayFile = resolveAssetFile("textures/milky_way.ktx")
        assertTrue("Missing KTX asset: ${milkyWayFile.absolutePath}", milkyWayFile.exists())
        val milkyWayBuf = ByteBuffer.wrap(milkyWayFile.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
        val milkyWayHeader = KtxTextureLoader.parseHeader(milkyWayBuf)
        assertEquals(2048, milkyWayHeader.pixelWidth)
        assertEquals(1024, milkyWayHeader.pixelHeight)
        assertEquals(12, milkyWayHeader.numberOfMipmapLevels)
        assertEquals(KtxTextureLoader.GL_COMPRESSED_RGB8_ETC2, milkyWayHeader.glInternalFormat)
        val milkyWaySlices = KtxTextureLoader.computeMipOffsets(milkyWayHeader, milkyWayBuf)
        assertEquals(12, milkyWaySlices.size)
        assertEquals(1, milkyWaySlices.last().width)
        assertEquals(1, milkyWaySlices.last().height)

        val moonFile = resolveAssetFile("textures/moon_albedo_norm.ktx")
        assertTrue("Missing KTX asset: ${moonFile.absolutePath}", moonFile.exists())
        val moonBuf = ByteBuffer.wrap(moonFile.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
        val moonHeader = KtxTextureLoader.parseHeader(moonBuf)
        assertEquals(1024, moonHeader.pixelWidth)
        assertEquals(512, moonHeader.pixelHeight)
        assertEquals(11, moonHeader.numberOfMipmapLevels)
        assertEquals(KtxTextureLoader.GL_COMPRESSED_RGBA8_ETC2_EAC, moonHeader.glInternalFormat)
        val moonSlices = KtxTextureLoader.computeMipOffsets(moonHeader, moonBuf)
        assertEquals(11, moonSlices.size)
        assertEquals(1, moonSlices.last().width)
        assertEquals(1, moonSlices.last().height)
    }

    @Test
    fun deepSkyCatalogContainsAllRequiredObjectsWithUnitVectors() {
        val expectedIds = listOf("M31", "M42", "M45", "LMC", "SMC", "M51", "M8", "M13")
        val all = StarCatalogLoader.deepSkyObjects()
        assertEquals(expectedIds.size, all.size)

        for (id in expectedIds) {
            val obj = DeepSkyCatalog.findById(id)
            assertNotNull("Missing DeepSkyObjectDef $id", obj)
            obj!!
            val len = sqrt(obj.eqX * obj.eqX + obj.eqY * obj.eqY + obj.eqZ * obj.eqZ)
            assertEquals("Unit vector length for $id", 1.0f, len, 1e-5f)
            assertTrue("Angular radius positive for $id", obj.baseAngularRadiusRad > 0f)
            assertTrue("RU name non-blank for $id", obj.defaultNameRu.isNotBlank())
            assertTrue("EN name non-blank for $id", obj.defaultNameEn.isNotBlank())

            val expectedRaRad = obj.raHours * (Math.PI / 12.0)
            val expectedDecRad = Math.toRadians(obj.decDeg.toDouble())
            assertEquals(cos(expectedDecRad) * sin(expectedRaRad), obj.eqX.toDouble(), 1e-5)
            assertEquals(sin(expectedDecRad), obj.eqY.toDouble(), 1e-5)
            assertEquals(cos(expectedDecRad) * cos(expectedRaRad), obj.eqZ.toDouble(), 1e-5)
        }
    }

    private fun verifyRealCatalog(
        fileName: String,
        tier: StarCatalogTier,
        minStars: Int,
    ) {
        val file = resolveAssetFile("catalogs/$fileName")
        assertTrue("Missing catalog asset: ${file.absolutePath}", file.exists())
        val bytes = file.readBytes()
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val catalog = StarCatalogLoader.parseCatalog(buf, tier)

        assertTrue("$fileName starCount ${catalog.starCount} < $minStars", catalog.starCount >= minStars)
        assertEquals(
            catalog.starCount * StarCatalogLoader.RECORD_SIZE_BYTES,
            catalog.vertexFloatBuffer.remaining(),
        )

        val floats = catalog.vertexFloatBuffer.asFloatBuffer()
        var prevVmag = Float.NEGATIVE_INFINITY
        var foundPolaris = false
        var foundBetelgeuse = false
        var foundRigel = false

        val polarisMinY = sin(Math.toRadians(89.0)).toFloat()
        val betelgeuseVec = DeepSkyCatalog.equatorialUnitVector(5.9195f, 7.407f)
        val rigelVec = DeepSkyCatalog.equatorialUnitVector(5.2423f, -8.202f)

        // Brightest star (index 0) must be Sirius (vmag < -1.4)
        val siriusX = floats.get(0)
        val siriusY = floats.get(1)
        val siriusZ = floats.get(2)
        val siriusMag = floats.get(3)
        assertTrue("$fileName Sirius vmag=$siriusMag >= -1.4", siriusMag < -1.4f)
        val siriusRaHours = ((atan2(siriusX.toDouble(), siriusZ.toDouble()) * 12.0 / Math.PI) + 24.0) % 24.0
        assertEquals("$fileName Sirius RA", 6.752, siriusRaHours, 0.05)
        assertEquals("$fileName Sirius Dec sin", sin(Math.toRadians(-16.716)), siriusY.toDouble(), 0.005)

        for (i in 0 until catalog.starCount) {
            val base = i * StarCatalogLoader.FLOATS_PER_STAR
            val eqX = floats.get(base)
            val eqY = floats.get(base + 1)
            val eqZ = floats.get(base + 2)
            val vmag = floats.get(base + 3)
            val bv = floats.get(base + 4)

            assertTrue(
                "$fileName star $i non-finite",
                eqX.isFinite() && eqY.isFinite() && eqZ.isFinite() && vmag.isFinite() && bv.isFinite(),
            )
            val len = sqrt(eqX * eqX + eqY * eqY + eqZ * eqZ)
            assertTrue("$fileName star $i non-unit len=$len", abs(len - 1.0f) < 1e-4f)
            assertTrue("$fileName star $i not sorted ascending", vmag >= prevVmag)
            prevVmag = vmag

            if (eqY > polarisMinY && vmag in 1.5f..2.5f) {
                foundPolaris = true
            }
            if (vmag in 0.2f..0.8f && dot(eqX, eqY, eqZ, betelgeuseVec) > 0.9999f) {
                foundBetelgeuse = true
            }
            if (vmag in -0.1f..0.4f && dot(eqX, eqY, eqZ, rigelVec) > 0.9999f) {
                foundRigel = true
            }
        }

        assertTrue("$fileName missing Polaris (Dec > 89 deg)", foundPolaris)
        assertTrue("$fileName missing Betelgeuse (Orion)", foundBetelgeuse)
        assertTrue("$fileName missing Rigel (Orion)", foundRigel)
    }

    private fun dot(x: Float, y: Float, z: Float, target: FloatArray): Float =
        x * target[0] + y * target[1] + z * target[2]

    private fun resolveAssetFile(relativeAssetPath: String): File {
        val candidates = listOf(
            File("src/main/assets/$relativeAssetPath"),
            File("app/src/main/assets/$relativeAssetPath"),
        )
        return candidates.firstOrNull { it.exists() } ?: candidates.first()
    }

    private fun buildSyntheticStr1(stars: List<FloatArray>): ByteBuffer {
        val total = StarCatalogLoader.HEADER_SIZE_BYTES + stars.size * StarCatalogLoader.RECORD_SIZE_BYTES
        val buf = ByteBuffer.allocate(total).order(ByteOrder.LITTLE_ENDIAN)
        buf.put("STR1".toByteArray(Charsets.US_ASCII))
        buf.putInt(StarCatalogLoader.EXPECTED_VERSION)
        buf.putInt(stars.size)
        buf.putInt(StarCatalogLoader.RECORD_SIZE_BYTES)
        for (star in stars) {
            require(star.size == StarCatalogLoader.FLOATS_PER_STAR)
            for (v in star) buf.putFloat(v)
        }
        buf.flip()
        return buf
    }

    private fun assertThrowsIllegalArgument(block: () -> Unit) {
        try {
            block()
            fail("Expected IllegalArgumentException")
        } catch (_: IllegalArgumentException) {
            // Expected
        }
    }
}
