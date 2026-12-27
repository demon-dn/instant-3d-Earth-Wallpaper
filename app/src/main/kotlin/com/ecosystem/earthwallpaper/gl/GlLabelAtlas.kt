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

data class LabelAtlasRegion(
    val u0: Float,
    val v0: Float,
    val u1: Float,
    val v1: Float,
    val aspectWidthToHeight: Float,
)

/**
 * Generates and caches a single crisp OpenGL ES 3.0 texture atlas of localized RU/EN Deep Sky Object
 * HUD labels via Android [Canvas], recycling the temporary [Bitmap] immediately after GPU upload
 * and automatically rebuilding if [Locale.getDefault] changes.
 */
class GlLabelAtlas {

    private var textureId: Int = 0
    private var builtLanguageKey: String = ""
    private var builtObjectsSignature: Int = 0
    private val regions = HashMap<String, LabelAtlasRegion>(16)

    fun ensureAtlas(
        objects: List<DeepSkyObjectDef>,
        locale: Locale = Locale.getDefault(),
    ): Int {
        if (objects.isEmpty()) return 0

        val isRussian = locale.language.equals("ru", ignoreCase = true)
        val langKey = if (isRussian) "ru" else "en"
        val signature = computeSignature(objects, isRussian)

        if (textureId != 0 && builtLanguageKey == langKey && builtObjectsSignature == signature) {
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

            val textFillPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
                color = COLOR_TEXT_FILL
                textSize = TEXT_SIZE_PX
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                style = Paint.Style.FILL
                letterSpacing = 0.02f
            }
            val textStrokePaint = Paint(textFillPaint).apply {
                color = COLOR_TEXT_HALO
                style = Paint.Style.STROKE
                strokeWidth = 4.0f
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

            val fm = textFillPaint.fontMetrics
            val textHeight = fm.descent - fm.ascent
            val cellHeight = ceil(textHeight + PADDING_Y_PX * 2.0f).toInt().coerceAtLeast(48)

            var cursorX = CELL_MARGIN_PX
            var cursorY = CELL_MARGIN_PX
            val pillRect = RectF()

            for (obj in objects) {
                val labelText = formatLocalizedTitle(obj, isRussian)
                val measuredTextW = textFillPaint.measureText(labelText)
                val cellWidth = ceil(measuredTextW + PADDING_X_PX * 2.0f + DOT_AREA_PX)
                    .toInt()
                    .coerceIn(64, ATLAS_WIDTH - CELL_MARGIN_PX * 2)

                if (cursorX + cellWidth + CELL_MARGIN_PX > ATLAS_WIDTH) {
                    cursorX = CELL_MARGIN_PX
                    cursorY += cellHeight + CELL_MARGIN_PX
                }
                if (cursorY + cellHeight + CELL_MARGIN_PX > ATLAS_HEIGHT) {
                    break
                }

                pillRect.set(
                    cursorX + 1.5f,
                    cursorY + 1.5f,
                    (cursorX + cellWidth - 1.5f),
                    (cursorY + cellHeight - 1.5f),
                )
                val cornerR = (cellHeight - 3.0f) * 0.5f
                canvas.drawRoundRect(pillRect, cornerR, cornerR, pillFillPaint)
                canvas.drawRoundRect(pillRect, cornerR, cornerR, pillBorderPaint)

                accentDotPaint.color = Color.argb(
                    235,
                    (obj.r.coerceIn(0f, 1f) * 255f).toInt().coerceIn(90, 255),
                    (obj.g.coerceIn(0f, 1f) * 255f).toInt().coerceIn(110, 255),
                    (obj.b.coerceIn(0f, 1f) * 255f).toInt().coerceIn(140, 255),
                )
                val dotCx = cursorX + PADDING_X_PX + 5.0f
                val dotCy = cursorY + cellHeight * 0.5f
                canvas.drawCircle(dotCx, dotCy, 4.2f, accentDotPaint)

                val textX = cursorX + PADDING_X_PX + DOT_AREA_PX
                val baselineY = cursorY + (cellHeight - textHeight) * 0.5f - fm.ascent
                canvas.drawText(labelText, textX, baselineY, textStrokePaint)
                canvas.drawText(labelText, textX, baselineY, textFillPaint)

                regions[obj.id] = LabelAtlasRegion(
                    u0 = cursorX.toFloat() / ATLAS_WIDTH.toFloat(),
                    v0 = cursorY.toFloat() / ATLAS_HEIGHT.toFloat(),
                    u1 = (cursorX + cellWidth).toFloat() / ATLAS_WIDTH.toFloat(),
                    v1 = (cursorY + cellHeight).toFloat() / ATLAS_HEIGHT.toFloat(),
                    aspectWidthToHeight = cellWidth.toFloat() / cellHeight.toFloat(),
                )

                cursorX += cellWidth + CELL_MARGIN_PX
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
                builtObjectsSignature = signature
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
        builtObjectsSignature = 0
        regions.clear()
    }

    private fun formatLocalizedTitle(obj: DeepSkyObjectDef, isRussian: Boolean): String {
        val raw = (if (isRussian) obj.defaultNameRu else obj.defaultNameEn).trim()
        if (raw.isEmpty()) return obj.id
        return if (raw.contains(obj.id, ignoreCase = true)) {
            raw
        } else {
            "${obj.id} · $raw"
        }
    }

    private fun computeSignature(objects: List<DeepSkyObjectDef>, isRussian: Boolean): Int {
        var hash = if (isRussian) 17 else 31
        for (obj in objects) {
            hash = 31 * hash + obj.id.hashCode()
            hash = 31 * hash + (if (isRussian) obj.defaultNameRu else obj.defaultNameEn).hashCode()
        }
        return hash
    }

    companion object {
        private const val ATLAS_WIDTH: Int = 1024
        private const val ATLAS_HEIGHT: Int = 512
        private const val TEXT_SIZE_PX: Float = 26.0f
        private const val PADDING_X_PX: Float = 16.0f
        private const val PADDING_Y_PX: Float = 10.0f
        private const val DOT_AREA_PX: Float = 16.0f
        private const val CELL_MARGIN_PX: Int = 6

        private const val COLOR_TEXT_FILL: Int = 0xFFF0F6FF.toInt()
        private const val COLOR_TEXT_HALO: Int = 0xD9000000.toInt()
        private const val COLOR_PILL_BG: Int = 0x80060B14.toInt()
        private const val COLOR_PILL_BORDER: Int = 0x597AA8F2
    }
}
