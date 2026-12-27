package com.ecosystem.earthwallpaper.gl

import android.content.Context
import android.opengl.GLES30
import com.ecosystem.earthwallpaper.model.GlTextureBundle
import java.io.FileInputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import kotlin.math.max

data class KtxHeader(
    val endianness: Int,
    val glType: Int,
    val glTypeSize: Int,
    val glFormat: Int,
    val glInternalFormat: Int,
    val glBaseInternalFormat: Int,
    val pixelWidth: Int,
    val pixelHeight: Int,
    val pixelDepth: Int,
    val numberOfArrayElements: Int,
    val numberOfFaces: Int,
    val numberOfMipmapLevels: Int,
    val bytesOfKeyValueData: Int,
)

data class MipLevelSlice(
    val level: Int,
    val width: Int,
    val height: Int,
    val offset: Int,
    val size: Int,
)

object KtxTextureLoader {
    const val KTX_HEADER_SIZE: Int = 64
    const val KTX_ENDIANNESS_LE: Int = 0x04030201
    const val GL_COMPRESSED_RGB8_ETC2: Int = 0x9274
    const val GL_COMPRESSED_RGBA8_ETC2_EAC: Int = 0x9278

    const val ASSET_DAY: String = "textures/earth_day.ktx"
    const val ASSET_NIGHT: String = "textures/earth_night.ktx"
    const val ASSET_CLOUDS: String = "textures/earth_clouds.ktx"
    const val ASSET_NORM_SPEC: String = "textures/earth_norm_spec.ktx"

    private val KTX1_MAGIC = byteArrayOf(
        0xAB.toByte(),
        0x4B,
        0x54,
        0x58,
        0x20,
        0x31,
        0x31,
        0xBB.toByte(),
        0x0D,
        0x0A,
        0x1A,
        0x0A,
    )

    fun parseHeader(buffer: ByteBuffer): KtxHeader {
        val dup = buffer.duplicate().order(ByteOrder.LITTLE_ENDIAN)
        require(dup.remaining() >= KTX_HEADER_SIZE) {
            "Buffer too small for KTX1 header: ${dup.remaining()} < $KTX_HEADER_SIZE"
        }

        val magic = ByteArray(KTX1_MAGIC.size)
        dup.get(magic)
        require(magic.contentEquals(KTX1_MAGIC)) {
            "Invalid KTX1 magic bytes"
        }

        val endianness = dup.getInt()
        require(endianness == KTX_ENDIANNESS_LE) {
            "Unsupported KTX1 endianness: 0x${endianness.toUInt().toString(16)}"
        }

        val glType = dup.getInt()
        val glTypeSize = dup.getInt()
        val glFormat = dup.getInt()
        val glInternalFormat = dup.getInt()
        val glBaseInternalFormat = dup.getInt()
        val pixelWidth = dup.getInt()
        val pixelHeight = dup.getInt()
        val pixelDepth = dup.getInt()
        val numberOfArrayElements = dup.getInt()
        val numberOfFaces = dup.getInt()
        val numberOfMipmapLevels = dup.getInt()
        val bytesOfKeyValueData = dup.getInt()

        require(pixelWidth > 0 && pixelHeight > 0) {
            "Invalid KTX1 dimensions: ${pixelWidth}x$pixelHeight"
        }
        require(numberOfMipmapLevels >= 1) {
            "Invalid KTX1 mipmap level count: $numberOfMipmapLevels"
        }
        require(numberOfFaces >= 1) {
            "Invalid KTX1 face count: $numberOfFaces"
        }
        require(bytesOfKeyValueData >= 0) {
            "Negative KTX1 keyValueData size: $bytesOfKeyValueData"
        }

        return KtxHeader(
            endianness = endianness,
            glType = glType,
            glTypeSize = glTypeSize,
            glFormat = glFormat,
            glInternalFormat = glInternalFormat,
            glBaseInternalFormat = glBaseInternalFormat,
            pixelWidth = pixelWidth,
            pixelHeight = pixelHeight,
            pixelDepth = pixelDepth,
            numberOfArrayElements = numberOfArrayElements,
            numberOfFaces = numberOfFaces,
            numberOfMipmapLevels = numberOfMipmapLevels,
            bytesOfKeyValueData = bytesOfKeyValueData,
        )
    }

    fun computeMipOffsets(header: KtxHeader, buffer: ByteBuffer): List<MipLevelSlice> {
        val dup = buffer.duplicate().order(ByteOrder.LITTLE_ENDIAN)
        val mipStart = KTX_HEADER_SIZE + header.bytesOfKeyValueData
        require(mipStart <= dup.limit()) {
            "KTX1 key-value section exceeds buffer limit: $mipStart > ${dup.limit()}"
        }
        dup.position(mipStart)

        val slices = ArrayList<MipLevelSlice>(header.numberOfMipmapLevels)
        for (level in 0 until header.numberOfMipmapLevels) {
            require(dup.remaining() >= Int.SIZE_BYTES) {
                "Truncated KTX1 mip level $level imageSize"
            }
            val imageSize = dup.getInt()
            require(imageSize > 0) {
                "Invalid KTX1 mip level $level imageSize: $imageSize"
            }
            val dataOffset = dup.position()
            require(dup.limit() - dataOffset >= imageSize) {
                "Truncated KTX1 mip level $level data: need $imageSize, have ${dup.limit() - dataOffset}"
            }

            val w = max(1, header.pixelWidth ushr level)
            val h = max(1, header.pixelHeight ushr level)
            slices.add(
                MipLevelSlice(
                    level = level,
                    width = w,
                    height = h,
                    offset = dataOffset,
                    size = imageSize,
                ),
            )

            val paddedSize = (imageSize + 3) and 3.inv()
            val nextPos = dataOffset + paddedSize
            if (level < header.numberOfMipmapLevels - 1) {
                require(nextPos <= dup.limit()) {
                    "Truncated KTX1 mip padding at level $level"
                }
                dup.position(nextPos)
            }
        }
        return slices
    }

    fun computeFirstMipLevel(
        width: Int,
        levels: Int,
        requestedSkip: Int,
        maxTexSize: Int,
    ): Int {
        require(width > 0) { "Texture width must be positive: $width" }
        require(levels >= 1) { "Mipmap levels must be >= 1: $levels" }

        val clampedRequested = requestedSkip.coerceIn(0, levels - 1)
        if (maxTexSize <= 0) {
            return clampedRequested
        }

        var minSkipForMaxSize = 0
        while ((width ushr minSkipForMaxSize) > maxTexSize && minSkipForMaxSize < levels - 1) {
            minSkipForMaxSize++
        }
        return max(clampedRequested, minSkipForMaxSize)
    }

    fun loadTexture(
        context: Context,
        assetPath: String,
        textureUnit: Int,
        requestedMipSkip: Int,
    ): Int {
        val buffer = mapOrReadAsset(context, assetPath)
        val header = parseHeader(buffer)
        val slices = computeMipOffsets(header, buffer)

        val maxTexSizeArr = IntArray(1)
        GLES30.glGetIntegerv(GLES30.GL_MAX_TEXTURE_SIZE, maxTexSizeArr, 0)
        val maxDim = max(header.pixelWidth, header.pixelHeight)
        val firstLevel = computeFirstMipLevel(
            width = maxDim,
            levels = header.numberOfMipmapLevels,
            requestedSkip = requestedMipSkip,
            maxTexSize = maxTexSizeArr[0],
        )

        val texIds = IntArray(1)
        GLES30.glGenTextures(1, texIds, 0)
        val texId = texIds[0]
        check(texId != 0) { "glGenTextures failed for $assetPath" }

        GLES30.glActiveTexture(GLES30.GL_TEXTURE0 + textureUnit)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texId)

        GLES30.glTexParameteri(
            GLES30.GL_TEXTURE_2D,
            GLES30.GL_TEXTURE_MIN_FILTER,
            GLES30.GL_LINEAR_MIPMAP_LINEAR,
        )
        GLES30.glTexParameteri(
            GLES30.GL_TEXTURE_2D,
            GLES30.GL_TEXTURE_MAG_FILTER,
            GLES30.GL_LINEAR,
        )
        GLES30.glTexParameteri(
            GLES30.GL_TEXTURE_2D,
            GLES30.GL_TEXTURE_WRAP_S,
            GLES30.GL_REPEAT,
        )
        GLES30.glTexParameteri(
            GLES30.GL_TEXTURE_2D,
            GLES30.GL_TEXTURE_WRAP_T,
            GLES30.GL_CLAMP_TO_EDGE,
        )
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_BASE_LEVEL, 0)
        GLES30.glTexParameteri(
            GLES30.GL_TEXTURE_2D,
            GLES30.GL_TEXTURE_MAX_LEVEL,
            (slices.size - 1) - firstLevel,
        )

        for (level in firstLevel until slices.size) {
            val slice = slices[level]
            val sliceBuf = buffer.duplicate().apply {
                position(slice.offset)
                limit(slice.offset + slice.size)
            }.slice()
            GLES30.glCompressedTexImage2D(
                GLES30.GL_TEXTURE_2D,
                level - firstLevel,
                header.glInternalFormat,
                slice.width,
                slice.height,
                0,
                slice.size,
                sliceBuf,
            )
        }

        return texId
    }

    /**
     * Rev 0002: [ASSET_CLOUDS] is no longer uploaded (`cloudsTexId = 0`, ~11.2 MB VRAM saved in 4K);
     * clouds come from `ProceduralCloudLayer` / `SatelliteCloudLayer`. The asset stays in the APK.
     */
    fun loadBundle(context: Context, mipSkip: Int): GlTextureBundle {
        val dayId = loadTexture(context, ASSET_DAY, textureUnit = 0, requestedMipSkip = mipSkip)
        val nightId = loadTexture(context, ASSET_NIGHT, textureUnit = 1, requestedMipSkip = mipSkip)
        val cloudsId = 0
        val normSpecId = loadTexture(context, ASSET_NORM_SPEC, textureUnit = 3, requestedMipSkip = mipSkip)
        return GlTextureBundle(
            dayTexId = dayId,
            nightTexId = nightId,
            cloudsTexId = cloudsId,
            normSpecTexId = normSpecId,
            loadedMipSkip = mipSkip,
        )
    }

    /** Skips `0` ids (e.g. the never-uploaded `cloudsTexId`). */
    fun deleteBundle(bundle: GlTextureBundle) {
        val ids = intArrayOf(
            bundle.dayTexId,
            bundle.nightTexId,
            bundle.cloudsTexId,
            bundle.normSpecTexId,
        ).filter { it > 0 }.toIntArray()
        if (ids.isNotEmpty()) {
            GLES30.glDeleteTextures(ids.size, ids, 0)
        }
    }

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
