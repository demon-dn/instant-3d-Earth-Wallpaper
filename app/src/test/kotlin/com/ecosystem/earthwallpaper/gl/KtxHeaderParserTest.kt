package com.ecosystem.earthwallpaper.gl

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class KtxHeaderParserTest {

    @Test
    fun parseHeaderReadsValidSyntheticHeader() {
        val buf = buildSyntheticKtx(
            width = 4096,
            height = 2048,
            levels = 13,
            internalFormat = KtxTextureLoader.GL_COMPRESSED_RGB8_ETC2,
            mipSizes = List(13) { level ->
                val w = maxOf(1, 4096 ushr level)
                val h = maxOf(1, 2048 ushr level)
                ((w + 3) / 4) * ((h + 3) / 4) * 8
            },
            payloadIncluded = false,
        )

        val header = KtxTextureLoader.parseHeader(buf)
        assertEquals(KtxTextureLoader.KTX_ENDIANNESS_LE, header.endianness)
        assertEquals(0, header.glType)
        assertEquals(1, header.glTypeSize)
        assertEquals(0, header.glFormat)
        assertEquals(KtxTextureLoader.GL_COMPRESSED_RGB8_ETC2, header.glInternalFormat)
        assertEquals(4096, header.pixelWidth)
        assertEquals(2048, header.pixelHeight)
        assertEquals(13, header.numberOfMipmapLevels)
        assertEquals(0, header.bytesOfKeyValueData)
    }

    @Test
    fun parseHeaderRejectsCorruptedMagicAndInvalidEndianness() {
        val badMagic = buildSyntheticKtx(width = 64, height = 64, levels = 1, mipSizes = listOf(8), payloadIncluded = false)
        badMagic.put(0, 0x00)
        assertThrowsIllegalArgument { KtxTextureLoader.parseHeader(badMagic) }

        val badEndian = buildSyntheticKtx(width = 64, height = 64, levels = 1, mipSizes = listOf(8), payloadIncluded = false)
        badEndian.order(ByteOrder.LITTLE_ENDIAN).putInt(12, 0x01020304)
        assertThrowsIllegalArgument { KtxTextureLoader.parseHeader(badEndian) }
    }

    @Test
    fun computeMipOffsetsRespectsFourBytePadding() {
        // Deliberate unaligned mip sizes (5, 7, 1) to verify 4-byte padding offsets.
        val mipSizes = listOf(5, 7, 1)
        val buf = buildSyntheticKtx(
            width = 8,
            height = 4,
            levels = 3,
            internalFormat = KtxTextureLoader.GL_COMPRESSED_RGBA8_ETC2_EAC,
            mipSizes = mipSizes,
            payloadIncluded = true,
            keyValueBytes = 4,
        )

        val header = KtxTextureLoader.parseHeader(buf)
        val slices = KtxTextureLoader.computeMipOffsets(header, buf)

        assertEquals(3, slices.size)

        // Start after 64-byte header + 4-byte keyValueData = 68; level 0 imageSize at 68..71, data at 72.
        assertEquals(0, slices[0].level)
        assertEquals(8, slices[0].width)
        assertEquals(4, slices[0].height)
        assertEquals(72, slices[0].offset)
        assertEquals(5, slices[0].size)

        // Level 0 padded size = 8 -> next imageSize at 80..83, data at 84.
        assertEquals(1, slices[1].level)
        assertEquals(4, slices[1].width)
        assertEquals(2, slices[1].height)
        assertEquals(84, slices[1].offset)
        assertEquals(7, slices[1].size)

        // Level 1 padded size = 8 -> next imageSize at 92..95, data at 96.
        assertEquals(2, slices[2].level)
        assertEquals(2, slices[2].width)
        assertEquals(1, slices[2].height)
        assertEquals(96, slices[2].offset)
        assertEquals(1, slices[2].size)
    }

    @Test
    fun computeFirstMipLevelClampsByRequestedSkipAndMaxTextureSize() {
        assertEquals(0, KtxTextureLoader.computeFirstMipLevel(width = 4096, levels = 13, requestedSkip = 0, maxTexSize = 4096))
        assertEquals(1, KtxTextureLoader.computeFirstMipLevel(width = 4096, levels = 13, requestedSkip = 1, maxTexSize = 4096))
        assertEquals(2, KtxTextureLoader.computeFirstMipLevel(width = 4096, levels = 13, requestedSkip = 2, maxTexSize = 4096))

        // GPU capped at 2048 forces at least mipSkip = 1 even when user requested 4K (0).
        assertEquals(1, KtxTextureLoader.computeFirstMipLevel(width = 4096, levels = 13, requestedSkip = 0, maxTexSize = 2048))
        assertEquals(1, KtxTextureLoader.computeFirstMipLevel(width = 4096, levels = 13, requestedSkip = 1, maxTexSize = 2048))
        assertEquals(2, KtxTextureLoader.computeFirstMipLevel(width = 4096, levels = 13, requestedSkip = 2, maxTexSize = 2048))

        // GPU capped at 1024 forces at least mipSkip = 2.
        assertEquals(2, KtxTextureLoader.computeFirstMipLevel(width = 4096, levels = 13, requestedSkip = 0, maxTexSize = 1024))
    }

    @Test
    fun realTextureAssetsHaveValid4k13MipKtx1Headers() {
        val expectedFormats = mapOf(
            "earth_day.ktx" to KtxTextureLoader.GL_COMPRESSED_RGB8_ETC2,
            "earth_night.ktx" to KtxTextureLoader.GL_COMPRESSED_RGB8_ETC2,
            "earth_clouds.ktx" to KtxTextureLoader.GL_COMPRESSED_RGB8_ETC2,
            "earth_norm_spec.ktx" to KtxTextureLoader.GL_COMPRESSED_RGBA8_ETC2_EAC,
        )

        for ((fileName, expectedFormat) in expectedFormats) {
            val file = resolveTextureFile(fileName)
            assertTrue("Missing KTX asset: ${file.absolutePath}", file.exists())

            val bytes = file.readBytes()
            val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            val header = KtxTextureLoader.parseHeader(buf)

            assertEquals("$fileName width", 4096, header.pixelWidth)
            assertEquals("$fileName height", 2048, header.pixelHeight)
            assertEquals("$fileName mip levels", 13, header.numberOfMipmapLevels)
            assertEquals("$fileName internalFormat", expectedFormat, header.glInternalFormat)

            val slices = KtxTextureLoader.computeMipOffsets(header, buf)
            assertEquals("$fileName slice count", 13, slices.size)
            assertEquals(4096, slices.first().width)
            assertEquals(2048, slices.first().height)
            assertEquals(1, slices.last().width)
            assertEquals(1, slices.last().height)
        }
    }

    @Test
    fun allSixKtxAssetsKeepValidHeadersIncludingUnuploadedClouds() {
        // Rev 0002 skips the GPU upload of earth_clouds.ktx, but the asset must stay valid in the APK.
        data class Expected(val width: Int, val height: Int, val levels: Int, val format: Int)
        val expected = mapOf(
            "earth_day.ktx" to Expected(4096, 2048, 13, KtxTextureLoader.GL_COMPRESSED_RGB8_ETC2),
            "earth_night.ktx" to Expected(4096, 2048, 13, KtxTextureLoader.GL_COMPRESSED_RGB8_ETC2),
            "earth_clouds.ktx" to Expected(4096, 2048, 13, KtxTextureLoader.GL_COMPRESSED_RGB8_ETC2),
            "earth_norm_spec.ktx" to Expected(4096, 2048, 13, KtxTextureLoader.GL_COMPRESSED_RGBA8_ETC2_EAC),
            "milky_way.ktx" to Expected(2048, 1024, 12, KtxTextureLoader.GL_COMPRESSED_RGB8_ETC2),
            "moon_albedo_norm.ktx" to Expected(1024, 512, 11, KtxTextureLoader.GL_COMPRESSED_RGBA8_ETC2_EAC),
        )
        assertEquals("clouds asset path", "textures/earth_clouds.ktx", KtxTextureLoader.ASSET_CLOUDS)

        for ((fileName, exp) in expected) {
            val file = resolveTextureFile(fileName)
            assertTrue("Missing KTX asset: ${file.absolutePath}", file.exists())

            val buf = ByteBuffer.wrap(file.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
            val header = KtxTextureLoader.parseHeader(buf)
            assertEquals("$fileName width", exp.width, header.pixelWidth)
            assertEquals("$fileName height", exp.height, header.pixelHeight)
            assertEquals("$fileName mip levels", exp.levels, header.numberOfMipmapLevels)
            assertEquals("$fileName internalFormat", exp.format, header.glInternalFormat)

            val slices = KtxTextureLoader.computeMipOffsets(header, buf)
            assertEquals("$fileName slice count", exp.levels, slices.size)
            assertEquals("$fileName last mip width", 1, slices.last().width)
            assertEquals("$fileName last mip height", 1, slices.last().height)
        }
    }

    private fun resolveTextureFile(fileName: String): File {
        val candidates = listOf(
            File("src/main/assets/textures/$fileName"),
            File("app/src/main/assets/textures/$fileName"),
        )
        return candidates.firstOrNull { it.exists() } ?: candidates.first()
    }

    private fun assertThrowsIllegalArgument(block: () -> Unit) {
        try {
            block()
            fail("Expected IllegalArgumentException")
        } catch (_: IllegalArgumentException) {
            // Expected
        }
    }

    private fun buildSyntheticKtx(
        width: Int,
        height: Int,
        levels: Int,
        internalFormat: Int = KtxTextureLoader.GL_COMPRESSED_RGB8_ETC2,
        mipSizes: List<Int>,
        payloadIncluded: Boolean,
        keyValueBytes: Int = 0,
    ): ByteBuffer {
        val payloadBytes = if (payloadIncluded) {
            mipSizes.sumOf { size -> 4 + ((size + 3) and 3.inv()) }
        } else {
            0
        }
        val total = 64 + keyValueBytes + payloadBytes
        val buf = ByteBuffer.allocate(total).order(ByteOrder.LITTLE_ENDIAN)
        val magic = byteArrayOf(
            0xAB.toByte(), 0x4B, 0x54, 0x58, 0x20, 0x31, 0x31, 0xBB.toByte(), 0x0D, 0x0A, 0x1A, 0x0A,
        )
        buf.put(magic)
        buf.putInt(KtxTextureLoader.KTX_ENDIANNESS_LE)
        buf.putInt(0) // glType
        buf.putInt(1) // glTypeSize
        buf.putInt(0) // glFormat
        buf.putInt(internalFormat)
        buf.putInt(if (internalFormat == KtxTextureLoader.GL_COMPRESSED_RGBA8_ETC2_EAC) 0x1908 else 0x1907)
        buf.putInt(width)
        buf.putInt(height)
        buf.putInt(0) // pixelDepth
        buf.putInt(0) // numberOfArrayElements
        buf.putInt(1) // numberOfFaces
        buf.putInt(levels)
        buf.putInt(keyValueBytes)
        repeat(keyValueBytes) { buf.put(0) }
        if (payloadIncluded) {
            for (size in mipSizes) {
                buf.putInt(size)
                val padded = (size + 3) and 3.inv()
                repeat(padded) { buf.put(0x5A) }
            }
        }
        buf.flip()
        return buf
    }
}
