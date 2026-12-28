package com.ecosystem.earthwallpaper.gl

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.opengl.GLES30
import android.opengl.GLUtils
import com.ecosystem.earthwallpaper.model.DeepSkyObjectDef
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.max

data class LabelAtlasRegion(
    val u0: Float,
    val v0: Float,
    val u1: Float,
    val v1: Float,
    val aspectWidthToHeight: Float,
)

/**
 * Universal localized 1-line or 2-line HUD capsule entry for [GlLabelAtlas].
 * When [subtitleRu]/[subtitleEn] is null or blank, a compact 1-line capsule is rendered without "—".
 */
data class GlLabelEntry(
    val id: String,
    val titleRu: String,
    val titleEn: String,
    val subtitleRu: String? = null,
    val subtitleEn: String? = null,
    val dotR: Float = 0.90f,
    val dotG: Float = 0.66f,
    val dotB: Float = 0.31f,
)

/**
 * Generates and caches a single crisp OpenGL ES 3.0 texture atlas of localized RU/EN
 * 1-line or 2-line HUD labels via Android [Canvas], recycling the temporary [Bitmap] immediately
 * after GPU upload and automatically rebuilding if [Locale.getDefault] or entry contents change.
 */
class GlLabelAtlas {

    private var textureId: Int = 0
    private var builtLanguageKey: String = ""
    private var builtEntriesSignature: Int = 0
    private val regions = HashMap<String, LabelAtlasRegion>(16)

    fun ensureAtlas(
        objects: List<DeepSkyObjectDef>,
        locale: Locale = Locale.getDefault(),
    ): Int {
        if (objects.isEmpty()) return 0
        val entries = objects.map { obj ->
            val titleRu = formatDeepSkyTitle(obj.id, obj.defaultNameRu)
            val titleEn = formatDeepSkyTitle(obj.id, obj.defaultNameEn)
            GlLabelEntry(
                id = obj.id,
                titleRu = titleRu,
                titleEn = titleEn,
                dotR = obj.r,
                dotG = obj.g,
                dotB = obj.b,
            )
        }
        return ensureEntries(entries, locale)
    }

    fun ensureEntries(
        entries: List<GlLabelEntry>,
        locale: Locale = Locale.getDefault(),
    ): Int {
        if (entries.isEmpty()) return 0

        val isRussian = locale.language.equals("ru", ignoreCase = true)
        val langKey = if (isRussian) "ru" else "en"
        val signature = computeSignature(entries, isRussian)

        if (textureId != 0 && builtLanguageKey == langKey && builtEntriesSignature == signature) {
            return textureId
        }

        if (textureId != 0) {
            GLES30.glDeleteTextures(1, intArrayOf(textureId), 0)
            textureId = 0
        }
        regions.clear()

        val bitmap = Bitmap.createBitmap(ATLAS_WIDTH, ATLAS_HEIGHT, Bitmap.Config.ARGB_8888)
        try {
            bitmap.eraseColor(Color.TRANSPARENT)
            val canvas = Canvas(bitmap)

            val titleFillPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
                color = COLOR_TEXT_FILL
                textSize = TEXT_SIZE_PX
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                style = Paint.Style.FILL
                letterSpacing = 0.02f
            }
            val titleStrokePaint = Paint(titleFillPaint).apply {
                color = COLOR_TEXT_HALO
                style = Paint.Style.STROKE
                strokeWidth = 4.0f
                strokeJoin = Paint.Join.ROUND
            }
            val subtitleFillPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
                color = COLOR_SUBTITLE_FILL
                textSize = SUBTITLE_TEXT_SIZE_PX
                typeface = Typeface.create("sans-serif", Typeface.NORMAL)
                style = Paint.Style.FILL
                letterSpacing = 0.01f
            }
            val subtitleStrokePaint = Paint(subtitleFillPaint).apply {
                color = COLOR_TEXT_HALO
                style = Paint.Style.STROKE
                strokeWidth = 3.0f
                strokeJoin = Paint.Join.ROUND
            }
            val pillFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = COLOR_PILL_BG
                style = Paint.Style.FILL
            }
            val pillBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = COLOR_PILL_BORDER
                style = Paint.Style.STROKE
                strokeWidth = 1.5f
            }
            val accentDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.FILL
            }

            val titleFm = titleFillPaint.fontMetrics
            val titleHeight = titleFm.descent - titleFm.ascent
            val subtitleFm = subtitleFillPaint.fontMetrics
            val subtitleHeight = subtitleFm.descent - subtitleFm.ascent

            val singleLineHeight = ceil(titleHeight + PADDING_Y_PX * 2.0f).toInt().coerceAtLeast(48)
            val twoLineHeight = ceil(titleHeight + LINE_GAP_PX + subtitleHeight + PADDING_Y_PX * 2.0f)
                .toInt()
                .coerceAtLeast(66)

            var cursorX = CELL_MARGIN_PX
            var cursorY = CELL_MARGIN_PX
            var rowHeight = 0
            val pillRect = RectF()

            for (entry in entries) {
                val titleText = (if (isRussian) entry.titleRu else entry.titleEn).trim().ifEmpty { entry.id }
                val rawSubtitle = (if (isRussian) entry.subtitleRu else entry.subtitleEn)?.trim()
                val hasSubtitle = !rawSubtitle.isNullOrEmpty()

                val measuredTitleW = titleFillPaint.measureText(titleText)
                val measuredSubtitleW = if (hasSubtitle) subtitleFillPaint.measureText(rawSubtitle!!) else 0f
                val maxTextW = max(measuredTitleW, measuredSubtitleW)

                val cellHeight = if (hasSubtitle) twoLineHeight else singleLineHeight
                val cellWidth = ceil(maxTextW + PADDING_X_PX * 2.0f + DOT_AREA_PX)
                    .toInt()
                    .coerceIn(64, ATLAS_WIDTH - CELL_MARGIN_PX * 2)

                if (cursorX + cellWidth + CELL_MARGIN_PX > ATLAS_WIDTH) {
                    cursorX = CELL_MARGIN_PX
                    cursorY += rowHeight + CELL_MARGIN_PX
                    rowHeight = 0
                }
                if (cursorY + cellHeight + CELL_MARGIN_PX > ATLAS_HEIGHT) {
                    break
                }

                pillRect.set(
                    cursorX + 1.5f,
                    cursorY + 1.5f,
                    cursorX + cellWidth - 1.5f,
                    cursorY + cellHeight - 1.5f,
                )
                val cornerR = if (hasSubtitle) TWO_LINE_CORNER_RADIUS_PX else (cellHeight - 3.0f) * 0.5f
                canvas.drawRoundRect(pillRect, cornerR, cornerR, pillFillPaint)
                canvas.drawRoundRect(pillRect, cornerR, cornerR, pillBorderPaint)

                accentDotPaint.color = Color.argb(
                    235,
                    (entry.dotR.coerceIn(0f, 1f) * 255f).toInt().coerceIn(90, 255),
                    (entry.dotG.coerceIn(0f, 1f) * 255f).toInt().coerceIn(110, 255),
                    (entry.dotB.coerceIn(0f, 1f) * 255f).toInt().coerceIn(140, 255),
                )
                val dotCx = cursorX + PADDING_X_PX + 5.0f
                val dotCy = cursorY + cellHeight * 0.5f
                canvas.drawCircle(dotCx, dotCy, 4.2f, accentDotPaint)

                val textX = cursorX + PADDING_X_PX + DOT_AREA_PX
                if (hasSubtitle) {
                    val blockH = titleHeight + LINE_GAP_PX + subtitleHeight
                    val blockTop = cursorY + (cellHeight - blockH) * 0.5f
                    val titleBaselineY = blockTop - titleFm.ascent
                    val subtitleBaselineY = blockTop + titleHeight + LINE_GAP_PX - subtitleFm.ascent
                    canvas.drawText(titleText, textX, titleBaselineY, titleStrokePaint)
                    canvas.drawText(titleText, textX, titleBaselineY, titleFillPaint)
                    canvas.drawText(rawSubtitle!!, textX, subtitleBaselineY, subtitleStrokePaint)
                    canvas.drawText(rawSubtitle, textX, subtitleBaselineY, subtitleFillPaint)
                } else {
                    val baselineY = cursorY + (cellHeight - titleHeight) * 0.5f - titleFm.ascent
                    canvas.drawText(titleText, textX, baselineY, titleStrokePaint)
                    canvas.drawText(titleText, textX, baselineY, titleFillPaint)
                }

                regions[entry.id] = LabelAtlasRegion(
                    u0 = cursorX.toFloat() / ATLAS_WIDTH.toFloat(),
                    v0 = cursorY.toFloat() / ATLAS_HEIGHT.toFloat(),
                    u1 = (cursorX + cellWidth).toFloat() / ATLAS_WIDTH.toFloat(),
                    v1 = (cursorY + cellHeight).toFloat() / ATLAS_HEIGHT.toFloat(),
                    aspectWidthToHeight = cellWidth.toFloat() / cellHeight.toFloat(),
                )

                cursorX += cellWidth + CELL_MARGIN_PX
                if (cellHeight > rowHeight) rowHeight = cellHeight
            }

            val texIds = IntArray(1)
            GLES30.glGenTextures(1, texIds, 0)
            val generatedId = texIds[0]
            if (generatedId != 0) {
                GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
                GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, generatedId)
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
                    GLES30.GL_CLAMP_TO_EDGE,
                )
                GLES30.glTexParameteri(
                    GLES30.GL_TEXTURE_2D,
                    GLES30.GL_TEXTURE_WRAP_T,
                    GLES30.GL_CLAMP_TO_EDGE,
                )
                GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, bitmap, 0)
                GLES30.glGenerateMipmap(GLES30.GL_TEXTURE_2D)
                textureId = generatedId
                builtLanguageKey = langKey
                builtEntriesSignature = signature
            }
        } finally {
            bitmap.recycle()
        }

        return textureId
    }

    fun regionFor(id: String): LabelAtlasRegion? = regions[id]

    fun release(contextLost: Boolean) {
        if (!contextLost && textureId != 0) {
            GLES30.glDeleteTextures(1, intArrayOf(textureId), 0)
        }
        textureId = 0
        builtLanguageKey = ""
        builtEntriesSignature = 0
        regions.clear()
    }

    private fun formatDeepSkyTitle(id: String, rawName: String): String {
        val raw = rawName.trim()
        if (raw.isEmpty()) return id
        return if (raw.contains(id, ignoreCase = true)) {
            raw
        } else {
            "$id · $raw"
        }
    }

    private fun computeSignature(entries: List<GlLabelEntry>, isRussian: Boolean): Int {
        var hash = if (isRussian) 17 else 31
        for (entry in entries) {
            hash = 31 * hash + entry.id.hashCode()
            hash = 31 * hash + (if (isRussian) entry.titleRu else entry.titleEn).hashCode()
            hash = 31 * hash + ((if (isRussian) entry.subtitleRu else entry.subtitleEn) ?: "").hashCode()
        }
        return hash
    }

    companion object {
        private const val ATLAS_WIDTH: Int = 1024
        private const val ATLAS_HEIGHT: Int = 512
        private const val TEXT_SIZE_PX: Float = 25.0f
        private const val SUBTITLE_TEXT_SIZE_PX: Float = 20.0f
        private const val LINE_GAP_PX: Float = 4.0f
        private const val TWO_LINE_CORNER_RADIUS_PX: Float = 14.0f
        private const val PADDING_X_PX: Float = 16.0f
        private const val PADDING_Y_PX: Float = 10.0f
        private const val DOT_AREA_PX: Float = 16.0f
        private const val CELL_MARGIN_PX: Int = 6

        private const val COLOR_TEXT_FILL: Int = 0xFFF0F6FF.toInt()
        private const val COLOR_SUBTITLE_FILL: Int = 0xFFD9C39E.toInt()
        private const val COLOR_TEXT_HALO: Int = 0xD9000000.toInt()
        private const val COLOR_PILL_BG: Int = 0x80060B14.toInt()
        private const val COLOR_PILL_BORDER: Int = 0x597AA8F2
    }
}
