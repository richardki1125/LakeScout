package com.lakescout.app.ui.map

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.util.LruCache
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt

data class PinIcon(
    val drawable: BitmapDrawable,
    val anchorU: Float,
    val anchorV: Float
)

class MapIconFactory(context: Context) {

    private val resources = context.resources
    private val density = resources.displayMetrics.density
    private val bitmapCache = LruCache<String, Bitmap>(MAX_CACHE_ENTRIES)

    private fun dp(value: Float): Float = value * density

    /**
     * Modern blue GPS dot with translucent radar halo replacing osmdroid's default stick figure.
     */
    fun createUserLocationDotBitmap(): Bitmap {
        val key = "user:dot"
        return bitmapCache.get(key) ?: renderUserLocationBitmap(withDirectionCone = false).also {
            bitmapCache.put(key, it)
        }
    }

    /**
     * Modern blue GPS dot with forward directional cone for moving / heading updates.
     */
    fun createUserDirectionBitmap(): Bitmap {
        val key = "user:dir"
        return bitmapCache.get(key) ?: renderUserLocationBitmap(withDirectionCone = true).also {
            bitmapCache.put(key, it)
        }
    }

    fun createClusterIcon(count: Int): PinIcon {
        val label = formatClusterCount(count)
        val tier = when {
            count >= 250 -> 3
            count >= 50 -> 2
            count >= 10 -> 1
            else -> 0
        }
        val key = "cluster:$tier:$label"
        val bitmap = bitmapCache.get(key) ?: renderClusterBitmap(label, tier).also {
            bitmapCache.put(key, it)
        }
        return PinIcon(
            drawable = BitmapDrawable(resources, bitmap),
            anchorU = 0.5f,
            anchorV = 0.5f
        )
    }

    fun createMiniDotIcon(selected: Boolean): PinIcon {
        val key = "dot:$selected"
        val bitmap = bitmapCache.get(key) ?: renderMiniDotBitmap(selected).also {
            bitmapCache.put(key, it)
        }
        return PinIcon(
            drawable = BitmapDrawable(resources, bitmap),
            anchorU = 0.5f,
            anchorV = 0.5f
        )
    }

    fun createLakePinIcon(
        label: String?,
        selected: Boolean
    ): PinIcon {
        val cleanLabel = label?.let(::truncateLabel)?.takeIf { it.isNotEmpty() }
        val key = if (cleanLabel != null) {
            "pin_lbl:$selected:$cleanLabel"
        } else {
            "pin:$selected"
        }

        val pinRadius = dp(if (selected) 16f else 13f)
        val pinHeight = pinRadius * 2.55f
        val topPad = dp(5f)
        val pinTipY = topPad + pinHeight

        val bitmap = bitmapCache.get(key) ?: renderPinBitmap(
            label = cleanLabel,
            selected = selected,
            pinRadius = pinRadius,
            pinHeight = pinHeight,
            topPad = topPad
        ).also { bitmapCache.put(key, it) }

        val anchorV = (pinTipY / bitmap.height.toFloat()).coerceIn(0f, 1f)
        return PinIcon(
            drawable = BitmapDrawable(resources, bitmap),
            anchorU = 0.5f,
            anchorV = anchorV
        )
    }

    private fun renderUserLocationBitmap(withDirectionCone: Boolean): Bitmap {
        val size = ceil(dp(if (withDirectionCone) 60f else 48f)).toInt()
        val cx = size / 2f
        val cy = size / 2f
        val haloRadius = dp(20f)
        val coreOuterRadius = dp(9.5f)
        val coreInnerRadius = dp(6.8f)

        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        // Optional directional heading beam pointing upward (0 degrees = North)
        if (withDirectionCone) {
            val beamRadius = dp(27f)
            val beamPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = RadialGradient(
                    cx,
                    cy,
                    beamRadius,
                    intArrayOf(
                        Color.argb(135, 37, 99, 235),
                        Color.argb(45, 59, 130, 246),
                        Color.TRANSPARENT
                    ),
                    floatArrayOf(0.25f, 0.72f, 1f),
                    Shader.TileMode.CLAMP
                )
                style = Paint.Style.FILL
            }
            val arcRect = RectF(cx - beamRadius, cy - beamRadius, cx + beamRadius, cy + beamRadius)
            canvas.drawArc(arcRect, -122f, 64f, true, beamPaint)
        }

        // Soft radar halo
        val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                cx,
                cy,
                haloRadius,
                intArrayOf(
                    Color.argb(72, 37, 99, 235),
                    Color.argb(26, 37, 99, 235),
                    Color.TRANSPARENT
                ),
                floatArrayOf(0.35f, 0.75f, 1f),
                Shader.TileMode.CLAMP
            )
            style = Paint.Style.FILL
        }
        canvas.drawCircle(cx, cy, haloRadius, haloPaint)

        // Subtle drop shadow under white ring
        val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(60, 15, 23, 42)
            style = Paint.Style.FILL
        }
        canvas.drawCircle(cx, cy + dp(1.2f), coreOuterRadius + dp(0.5f), shadowPaint)

        // Crisp white ring
        val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.FILL
        }
        canvas.drawCircle(cx, cy, coreOuterRadius, ringPaint)

        // Vibrant azure core
        val corePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                cx,
                cy - coreInnerRadius,
                cx,
                cy + coreInnerRadius,
                COLOR_USER_BLUE_TOP,
                COLOR_USER_BLUE_BOTTOM,
                Shader.TileMode.CLAMP
            )
            style = Paint.Style.FILL
        }
        canvas.drawCircle(cx, cy, coreInnerRadius, corePaint)

        // Subtle specular highlight
        val glintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(120, 255, 255, 255)
            style = Paint.Style.FILL
        }
        canvas.drawCircle(cx - dp(2.1f), cy - dp(2.1f), dp(1.8f), glintPaint)

        return bitmap
    }

    private fun renderClusterBitmap(label: String, tier: Int): Bitmap {
        val coreDiameter = dp(
            when (tier) {
                3 -> 48f
                2 -> 43f
                1 -> 38f
                else -> 34f
            }
        )
        val haloPadding = dp(8f)
        val size = ceil(coreDiameter + haloPadding * 2f).toInt()
        val cx = size / 2f
        val cy = size / 2f
        val coreRadius = coreDiameter / 2f

        val (topColor, bottomColor) = when (tier) {
            3 -> COLOR_CLUSTER_HUGE_TOP to COLOR_CLUSTER_HUGE_BOTTOM
            2 -> COLOR_CLUSTER_LARGE_TOP to COLOR_CLUSTER_LARGE_BOTTOM
            1 -> COLOR_CLUSTER_MEDIUM_TOP to COLOR_CLUSTER_MEDIUM_BOTTOM
            else -> COLOR_CLUSTER_SMALL_TOP to COLOR_CLUSTER_SMALL_BOTTOM
        }

        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        // Soft outer luminous halo
        val outerHalo = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = bottomColor
            alpha = 45
            style = Paint.Style.FILL
        }
        canvas.drawCircle(cx, cy, coreRadius + dp(6.5f), outerHalo)

        val innerHalo = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = bottomColor
            alpha = 72
            style = Paint.Style.FILL
        }
        canvas.drawCircle(cx, cy, coreRadius + dp(3f), innerHalo)

        // Drop shadow
        val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(52, 0, 0, 0)
            style = Paint.Style.FILL
        }
        canvas.drawCircle(cx, cy + dp(1.5f), coreRadius + dp(0.5f), shadowPaint)

        // Gradient core circle
        val corePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                cx,
                cy - coreRadius,
                cx,
                cy + coreRadius,
                topColor,
                bottomColor,
                Shader.TileMode.CLAMP
            )
            style = Paint.Style.FILL
        }
        canvas.drawCircle(cx, cy, coreRadius, corePaint)

        // Crisp white ring
        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeWidth = dp(2.2f)
        }
        canvas.drawCircle(cx, cy, coreRadius - dp(1.1f), strokePaint)

        // Centered bold count label
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textAlign = Paint.Align.CENTER
            textSize = dp(if (label.length >= 4) 11.5f else 13.5f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val textOffset = (textPaint.descent() + textPaint.ascent()) / 2f
        canvas.drawText(label, cx, cy - textOffset, textPaint)

        return bitmap
    }

    private fun renderMiniDotBitmap(selected: Boolean): Bitmap {
        val radius = dp(if (selected) 9.5f else 6.8f)
        val pad = dp(4.5f)
        val size = ceil((radius + pad) * 2f).toInt()
        val cx = size / 2f
        val cy = size / 2f

        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(55, 0, 0, 0)
            style = Paint.Style.FILL
        }
        canvas.drawCircle(cx, cy + dp(1f), radius + dp(0.5f), shadowPaint)

        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                cx,
                cy - radius,
                cx,
                cy + radius,
                if (selected) COLOR_PIN_SELECTED_TOP else COLOR_PIN_PRIMARY_TOP,
                if (selected) COLOR_PIN_SELECTED_BOTTOM else COLOR_PIN_PRIMARY_BOTTOM,
                Shader.TileMode.CLAMP
            )
            style = Paint.Style.FILL
        }
        canvas.drawCircle(cx, cy, radius, fillPaint)

        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeWidth = dp(if (selected) 2.5f else 2.1f)
        }
        canvas.drawCircle(cx, cy, radius - borderPaint.strokeWidth / 2f, borderPaint)

        return bitmap
    }

    private fun renderPinBitmap(
        label: String?,
        selected: Boolean,
        pinRadius: Float,
        pinHeight: Float,
        topPad: Float
    ): Bitmap {
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (selected) Color.WHITE else COLOR_TEXT_DARK
            textSize = dp(11.5f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }

        val pinBoxWidth = pinRadius * 2f + dp(12f)
        val pillGap = dp(4f)
        val pillHeight = dp(23f)
        val pillHorizPad = dp(10f)
        val pillWidth = if (label != null) {
            textPaint.measureText(label) + pillHorizPad * 2f
        } else {
            0f
        }

        val width = ceil(max(pinBoxWidth, pillWidth + dp(8f))).toInt()
        val pinTipY = topPad + pinHeight
        val bottomPad = dp(5f)
        val height = if (label != null) {
            ceil(pinTipY + pillGap + pillHeight + bottomPad).toInt()
        } else {
            ceil(pinTipY + bottomPad).toInt()
        }

        val cx = width / 2f
        val headCy = topPad + pinRadius

        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        // Subtle ground shadow under the pin tip
        val groundShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(52, 10, 30, 42)
            style = Paint.Style.FILL
        }
        canvas.drawOval(
            RectF(
                cx - pinRadius * 0.56f,
                pinTipY - dp(2f),
                cx + pinRadius * 0.56f,
                pinTipY + dp(2.3f)
            ),
            groundShadowPaint
        )

        // Warm sunrise aura behind selected pin head
        if (selected) {
            val selectedGlow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = COLOR_PIN_SELECTED_BOTTOM
                alpha = 68
                style = Paint.Style.FILL
            }
            canvas.drawCircle(cx, headCy, pinRadius + dp(4.5f), selectedGlow)
        }

        // Sleek teardrop pin silhouette
        val pinPath = Path().apply {
            moveTo(cx, pinTipY)
            cubicTo(
                cx - pinRadius * 0.42f,
                headCy + pinRadius * 1.05f,
                cx - pinRadius,
                headCy + pinRadius * 0.45f,
                cx - pinRadius,
                headCy
            )
            arcTo(
                RectF(cx - pinRadius, headCy - pinRadius, cx + pinRadius, headCy + pinRadius),
                180f,
                180f,
                false
            )
            cubicTo(
                cx + pinRadius,
                headCy + pinRadius * 0.45f,
                cx + pinRadius * 0.42f,
                headCy + pinRadius * 1.05f,
                cx,
                pinTipY
            )
            close()
        }

        val pinFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                cx,
                headCy - pinRadius,
                cx,
                pinTipY,
                if (selected) COLOR_PIN_SELECTED_TOP else COLOR_PIN_PRIMARY_TOP,
                if (selected) COLOR_PIN_SELECTED_BOTTOM else COLOR_PIN_PRIMARY_BOTTOM,
                Shader.TileMode.CLAMP
            )
            style = Paint.Style.FILL
        }
        canvas.drawPath(pinPath, pinFill)

        val pinBorder = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeWidth = dp(if (selected) 2.2f else 1.8f)
            strokeJoin = Paint.Join.ROUND
        }
        canvas.drawPath(pinPath, pinBorder)

        // Stylized minimalist white fish emblem inside the pin head
        drawFishEmblem(canvas, cx, headCy, pinRadius * 0.56f, selected)

        // Optional pill badge below the pin tip
        if (label != null) {
            val pillTop = pinTipY + pillGap
            val pillLeft = cx - pillWidth / 2f
            val pillRect = RectF(pillLeft, pillTop, pillLeft + pillWidth, pillTop + pillHeight)
            val cornerRadius = pillHeight / 2f

            val pillShadow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(44, 0, 0, 0)
                style = Paint.Style.FILL
            }
            val shadowRect = RectF(
                pillRect.left,
                pillRect.top + dp(1.2f),
                pillRect.right,
                pillRect.bottom + dp(1.8f)
            )
            canvas.drawRoundRect(shadowRect, cornerRadius, cornerRadius, pillShadow)

            val pillFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = if (selected) COLOR_PIN_SELECTED_BOTTOM else Color.argb(248, 255, 255, 255)
                style = Paint.Style.FILL
            }
            canvas.drawRoundRect(pillRect, cornerRadius, cornerRadius, pillFill)

            val pillBorder = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = if (selected) Color.WHITE else COLOR_PILL_BORDER
                style = Paint.Style.STROKE
                strokeWidth = dp(1f)
            }
            canvas.drawRoundRect(pillRect, cornerRadius, cornerRadius, pillBorder)

            val baselineOffset = (textPaint.descent() + textPaint.ascent()) / 2f
            canvas.drawText(label, cx, pillRect.centerY() - baselineOffset, textPaint)
        }

        return bitmap
    }

    private fun drawFishEmblem(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        r: Float,
        selected: Boolean
    ) {
        val fishPath = Path().apply {
            // Nose facing right
            moveTo(cx + r * 0.92f, cy)
            // Upper curve to tail waist
            cubicTo(
                cx + r * 0.45f, cy - r * 0.72f,
                cx - r * 0.18f, cy - r * 0.62f,
                cx - r * 0.52f, cy - r * 0.16f
            )
            // Upper tail fin
            lineTo(cx - r * 0.96f, cy - r * 0.54f)
            lineTo(cx - r * 0.78f, cy)
            // Lower tail fin
            lineTo(cx - r * 0.96f, cy + r * 0.54f)
            lineTo(cx - r * 0.52f, cy + r * 0.16f)
            // Lower curve back to nose
            cubicTo(
                cx - r * 0.18f, cy + r * 0.62f,
                cx + r * 0.45f, cy + r * 0.72f,
                cx + r * 0.92f, cy
            )
            close()
        }

        val fishPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.FILL
        }
        canvas.drawPath(fishPath, fishPaint)

        // Tiny eye cutout matching pin color
        val eyePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (selected) COLOR_PIN_SELECTED_BOTTOM else COLOR_PIN_PRIMARY_BOTTOM
            style = Paint.Style.FILL
        }
        canvas.drawCircle(cx + r * 0.44f, cy - r * 0.12f, r * 0.13f, eyePaint)
    }

    companion object {
        private const val MAX_CACHE_ENTRIES = 200
        private const val MAX_LABEL_CHARS = 18

        private const val COLOR_USER_BLUE_TOP = 0xFF3B82F6.toInt()
        private const val COLOR_USER_BLUE_BOTTOM = 0xFF1D4ED8.toInt()

        private const val COLOR_CLUSTER_SMALL_TOP = 0xFF3596B5.toInt()
        private const val COLOR_CLUSTER_SMALL_BOTTOM = 0xFF1E6880.toInt()
        private const val COLOR_CLUSTER_MEDIUM_TOP = 0xFF1E6880.toInt()
        private const val COLOR_CLUSTER_MEDIUM_BOTTOM = 0xFF144B5E.toInt()
        private const val COLOR_CLUSTER_LARGE_TOP = 0xFF144B5E.toInt()
        private const val COLOR_CLUSTER_LARGE_BOTTOM = 0xFF0A2E3D.toInt()
        private const val COLOR_CLUSTER_HUGE_TOP = 0xFFF4A261.toInt()
        private const val COLOR_CLUSTER_HUGE_BOTTOM = 0xFFE76F51.toInt()

        private const val COLOR_PIN_PRIMARY_TOP = 0xFF217A96.toInt()
        private const val COLOR_PIN_PRIMARY_BOTTOM = 0xFF144B5E.toInt()
        private const val COLOR_PIN_SELECTED_TOP = 0xFFF4A261.toInt()
        private const val COLOR_PIN_SELECTED_BOTTOM = 0xFFE76F51.toInt()

        private const val COLOR_PILL_BORDER = 0xFFD0DFE6.toInt()
        private const val COLOR_TEXT_DARK = 0xFF0F2630.toInt()

        fun formatClusterCount(count: Int): String = when {
            count >= 10_000 -> "${count / 1000}k"
            count >= 1_000 -> {
                val tenths = ((count / 100.0).roundToInt()) / 10.0
                if (tenths % 1.0 == 0.0) {
                    "${tenths.toInt()}k"
                } else {
                    String.format(Locale.US, "%.1fk", tenths)
                }
            }

            else -> count.toString()
        }

        fun truncateLabel(raw: String): String {
            val clean = raw.trim()
            if (clean.length <= MAX_LABEL_CHARS) return clean
            return clean.take(MAX_LABEL_CHARS - 1).trimEnd() + "…"
        }
    }
}
