package com.ecosystem.earthwallpaper.clouds

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.ecosystem.earthwallpaper.settings.ProCloudSource
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Properties

/** Persisted validators and bookkeeping of the cached `curr_cloud.img`. */
data class CloudCacheMeta(
    val etag: String?,
    val lastModified: String?,
    val fetchedAtEpochMs: Long,
    val lastCheckedAtEpochMs: Long,
    val source: ProCloudSource,
    val width: Int,
    val height: Int,
    val generationId: Long,
)

/**
 * Compressed cloud images (`curr`/`prev`) plus `Properties` metadata under [cacheRootDir].
 * Blocking file I/O: call from an I/O dispatcher.
 */
class DiskCloudCache(
    private val cacheRootDir: File,
    private val rasterDecoder: (ByteArray, CloudRasterResolution) -> ByteBuffer? = ::decodeLuminance,
) {
    private val currFile get() = File(cacheRootDir, "curr_cloud.img")
    private val prevFile get() = File(cacheRootDir, "prev_cloud.img")
    private val tmpFile get() = File(cacheRootDir, "tmp_cloud.img")
    private val metaFile get() = File(cacheRootDir, "cloud_meta.properties")

    @Synchronized
    fun readMeta(): CloudCacheMeta? = try {
        val p = Properties()
        metaFile.inputStream().use { p.load(it) }
        val source = ProCloudSource.entries.firstOrNull { it.name == p.getProperty("source") }
        val width = p.getProperty("width")?.toIntOrNull()
        val height = p.getProperty("height")?.toIntOrNull()
        if (source == null || width == null || height == null || !currFile.isFile) {
            null
        } else {
            CloudCacheMeta(
                etag = p.getProperty("etag")?.ifEmpty { null },
                lastModified = p.getProperty("lastModified")?.ifEmpty { null },
                fetchedAtEpochMs = p.getProperty("fetchedAtEpochMs")?.toLongOrNull() ?: 0L,
                lastCheckedAtEpochMs = p.getProperty("lastCheckedAtEpochMs")?.toLongOrNull() ?: 0L,
                source = source,
                width = width,
                height = height,
                generationId = p.getProperty("generationId")?.toLongOrNull() ?: 0L,
            )
        }
    } catch (_: Exception) {
        null
    }

    /** Shifts `curr -> prev`, atomically writes [bytes] as the new `curr` and its [meta]. */
    @Synchronized
    fun store(bytes: ByteArray, meta: CloudCacheMeta) {
        ensureDir()
        tmpFile.writeBytes(bytes)
        if (currFile.exists()) {
            prevFile.delete()
            currFile.renameTo(prevFile)
        }
        if (!tmpFile.renameTo(currFile)) {
            tmpFile.delete()
            throw IOException("Cannot publish cloud cache file")
        }
        writeMeta(meta)
    }

    @Synchronized
    fun touchChecked(checkedAtEpochMs: Long) {
        readMeta()?.let { writeMeta(it.copy(lastCheckedAtEpochMs = checkedAtEpochMs)) }
    }

    fun decode(
        bytes: ByteArray,
        resolution: CloudRasterResolution,
        generationId: Long,
        fetchedAtEpochMs: Long,
        source: ProCloudSource,
    ): CloudLuminanceFrame? {
        val buffer = rasterDecoder(bytes, resolution) ?: return null
        return CloudLuminanceFrame(generationId, resolution.width, resolution.height, fetchedAtEpochMs, source, buffer)
    }

    /** Decodes cached `prev` and `curr`; `curr` is `null` when absent or undecodable. */
    @Synchronized
    fun loadFrames(): Pair<CloudLuminanceFrame?, CloudLuminanceFrame?> {
        val meta = readMeta() ?: return null to null
        val resolution = CloudRasterResolution.entries.firstOrNull { it.width == meta.width && it.height == meta.height }
            ?: return null to null
        fun load(file: File, generationId: Long): CloudLuminanceFrame? = try {
            if (file.isFile) decode(file.readBytes(), resolution, generationId, meta.fetchedAtEpochMs, meta.source) else null
        } catch (_: IOException) {
            null
        }
        val curr = load(currFile, meta.generationId) ?: return null to null
        return load(prevFile, meta.generationId - 1) to curr
    }

    private fun writeMeta(meta: CloudCacheMeta) {
        val p = Properties().apply {
            setProperty("etag", meta.etag.orEmpty())
            setProperty("lastModified", meta.lastModified.orEmpty())
            setProperty("fetchedAtEpochMs", meta.fetchedAtEpochMs.toString())
            setProperty("lastCheckedAtEpochMs", meta.lastCheckedAtEpochMs.toString())
            setProperty("source", meta.source.name)
            setProperty("width", meta.width.toString())
            setProperty("height", meta.height.toString())
            setProperty("generationId", meta.generationId.toString())
        }
        val tmp = File(cacheRootDir, "cloud_meta.properties.tmp")
        tmp.outputStream().use { p.store(it, null) }
        Files.move(tmp.toPath(), metaFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
    }

    private fun ensureDir() {
        if (!cacheRootDir.isDirectory && !cacheRootDir.mkdirs()) throw IOException("Cannot create $cacheRootDir")
    }
}

/** PNG -> ARGB_8888 (alpha matters), JPEG -> RGB_565. Output is `width * height` luminance bytes. */
internal fun decodeLuminance(bytes: ByteArray, resolution: CloudRasterResolution): ByteBuffer? {
    val isPng = bytes.size > 4 && bytes[0] == 0x89.toByte() && bytes[1] == 'P'.code.toByte()
    val options = BitmapFactory.Options().apply {
        inPreferredConfig = if (isPng) Bitmap.Config.ARGB_8888 else Bitmap.Config.RGB_565
    }
    var bitmap: Bitmap? = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) ?: return null
    try {
        if (bitmap!!.width != resolution.width || bitmap.height != resolution.height) {
            val scaled = Bitmap.createScaledBitmap(bitmap, resolution.width, resolution.height, true)
            if (scaled !== bitmap) bitmap.recycle()
            bitmap = scaled
        }
        val w = bitmap.width
        val h = bitmap.height
        val out = ByteBuffer.allocateDirect(w * h)
        val row = IntArray(w)
        for (y in 0 until h) {
            bitmap.getPixels(row, 0, w, 0, y, w, 1)
            for (x in 0 until w) {
                val argb = row[x]
                val alpha = argb ushr 24
                if (alpha < 16) {
                    out.put(0)
                } else {
                    val r = (argb shr 16) and 0xFF
                    val g = (argb shr 8) and 0xFF
                    val b = argb and 0xFF
                    out.put((((r * 77 + g * 150 + b * 29) * alpha) / (255 * 256)).toByte())
                }
            }
        }
        out.rewind()
        return out
    } finally {
        bitmap?.recycle()
    }
}
