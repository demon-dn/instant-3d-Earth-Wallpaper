package com.ecosystem.earthwallpaper.astronomy

import android.content.Context
import com.ecosystem.earthwallpaper.model.DeepSkyObjectDef
import com.ecosystem.earthwallpaper.model.StarCatalogData
import com.ecosystem.earthwallpaper.model.StarCatalogProvider
import com.ecosystem.earthwallpaper.settings.StarCatalogTier
import java.io.FileInputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel

data class StarCatalogHeader(
    val version: Int,
    val starCount: Int,
    val recordSize: Int,
)

object StarCatalogLoader : StarCatalogProvider {
    const val HEADER_SIZE_BYTES: Int = 16
    const val EXPECTED_VERSION: Int = 1
    const val RECORD_SIZE_BYTES: Int = 20
    const val FLOATS_PER_STAR: Int = 5

    const val ASSET_BSC5: String = "catalogs/bsc5.bin"
    const val ASSET_HYG_HIGH: String = "catalogs/hyg_high.bin"

    private val STR1_MAGIC = byteArrayOf(
        'S'.code.toByte(),
        'T'.code.toByte(),
        'R'.code.toByte(),
        '1'.code.toByte(),
    )

    fun assetPathFor(tier: StarCatalogTier): String = when (tier) {
        StarCatalogTier.BSC5_STANDARD -> ASSET_BSC5
        StarCatalogTier.HYG_HIGH -> ASSET_HYG_HIGH
    }

    fun parseHeader(buffer: ByteBuffer): StarCatalogHeader {
        val dup = buffer.duplicate().order(ByteOrder.LITTLE_ENDIAN)
        require(dup.remaining() >= HEADER_SIZE_BYTES) {
            "Buffer too small for STR1 header: ${dup.remaining()} < $HEADER_SIZE_BYTES"
        }

        val magic = ByteArray(STR1_MAGIC.size)
        dup.get(magic)
        require(magic.contentEquals(STR1_MAGIC)) {
            "Invalid STR1 magic bytes"
        }

        val version = dup.getInt()
        require(version == EXPECTED_VERSION) {
            "Unsupported STR1 version: $version"
        }

        val starCount = dup.getInt()
        require(starCount >= 0) {
            "Negative STR1 starCount: $starCount"
        }

        val recordSize = dup.getInt()
        require(recordSize == RECORD_SIZE_BYTES) {
            "Unsupported STR1 recordSize: $recordSize (expected $RECORD_SIZE_BYTES)"
        }

        return StarCatalogHeader(
            version = version,
            starCount = starCount,
            recordSize = recordSize,
        )
    }

    fun parseCatalog(buffer: ByteBuffer, tier: StarCatalogTier): StarCatalogData {
        val dup = buffer.duplicate().order(ByteOrder.LITTLE_ENDIAN)
        val header = parseHeader(dup)
        val payloadBytesLong = header.starCount.toLong() * header.recordSize.toLong()
        val requiredTotal = HEADER_SIZE_BYTES.toLong() + payloadBytesLong
        require(dup.remaining().toLong() >= requiredTotal) {
            "Truncated STR1 payload: need $requiredTotal bytes, have ${dup.remaining()}"
        }

        val basePosition = dup.position()
        val payloadSlice = dup.duplicate().apply {
            position(basePosition + HEADER_SIZE_BYTES)
            limit(basePosition + HEADER_SIZE_BYTES + payloadBytesLong.toInt())
        }.slice().asReadOnlyBuffer().order(ByteOrder.LITTLE_ENDIAN)

        return StarCatalogData(
            tier = tier,
            starCount = header.starCount,
            vertexFloatBuffer = payloadSlice,
        )
    }

    override fun loadCatalog(context: Context, tier: StarCatalogTier): StarCatalogData {
        val buffer = mapOrReadAsset(context, assetPathFor(tier))
        return parseCatalog(buffer, tier)
    }

    override fun deepSkyObjects(): List<DeepSkyObjectDef> = DeepSkyCatalog.objects

    private fun mapOrReadAsset(context: Context, assetPath: String): ByteBuffer {
        try {
            context.assets.openFd(assetPath).use { afd ->
                FileInputStream(afd.fileDescriptor).use { fis ->
                    return fis.channel.map(
                        FileChannel.MapMode.READ_ONLY,
                        afd.startOffset,
                        afd.length,
                    ).order(ByteOrder.LITTLE_ENDIAN)
                }
            }
        } catch (_: IOException) {
            val bytes = context.assets.open(assetPath).use { it.readBytes() }
            return ByteBuffer.allocateDirect(bytes.size)
                .order(ByteOrder.LITTLE_ENDIAN)
                .apply {
                    put(bytes)
                    flip()
                }
        }
    }
}
