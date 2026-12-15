package com.nesktf.guemaps.ui.map

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.drawable.BitmapDrawable

/*
 * Marcadores del mapa con el estilo de la aplicación oficial SAETA:
 *  - Parada: cuadrado ámbar de esquinas redondeadas con una "P" blanca.
 *  - Colectivo: pictograma azul oscuro visto de frente + flecha de rumbo grande. Se mantiene el
 *    número de interno (en una etiqueta del color de la línea) para distinguir varias líneas a la vez.
 *  - Usuario: punto azul con anillo blanco y halo.
 *
 * Las funciones que devuelven Bitmap solo dependen de la densidad de pantalla (sin Context), para
 * poder probarlas fuera de Android. Los colores salen de las capturas de la app oficial.
 */

private val SAETA_AMBER = 0xFFF7BA31.toInt()
private val SAETA_ORANGE = 0xFFFB5605.toInt()
private val SAETA_NAVY = 0xFF22457F.toInt()
private val SAETA_USER_BLUE = 0xFF01458E.toInt()
private val DARK_TEXT = 0xFF0F172A.toInt()

private fun fillPaint(color: Int): Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    this.color = color
    style = Paint.Style.FILL
}

private fun strokePaint(color: Int, width: Float): Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    this.color = color
    style = Paint.Style.STROKE
    strokeWidth = width
    strokeJoin = Paint.Join.ROUND
    strokeCap = Paint.Cap.ROUND
}

/** Elige texto oscuro o blanco según la luminosidad del fondo, para que el número siempre se lea. */
private fun contrastingTextColor(background: Int): Int {
    val luminance = (0.299f * Color.red(background) +
        0.587f * Color.green(background) +
        0.114f * Color.blue(background)) / 255f
    return if (luminance > 0.5f) DARK_TEXT else Color.WHITE
}

// ---------------------------------------------------------------------------------------------
// Parada
// ---------------------------------------------------------------------------------------------

/**
 * Insignia de parada: cuadrado ámbar con "P" blanca y sombra suave.
 * Si [selected], es más grande y lleva un aro naranja.
 */
fun createSaetaStopBadgeBitmap(density: Float, selected: Boolean): Bitmap {
    val side = (if (selected) 24f else 20f) * density
    val ring = if (selected) 3f * density else 0f
    val pad = 2f * density // lugar para la sombra
    val total = (side + 2f * ring + 2f * pad).toInt()
    val bitmap = Bitmap.createBitmap(total, total, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)

    val c = total / 2f
    val half = side / 2f
    val corner = side * 0.22f
    val badge = RectF(c - half, c - half, c + half, c + half)

    // Sombra suave (apenas desplazada hacia abajo)
    val shadow = RectF(badge.left, badge.top + 1.2f * density, badge.right, badge.bottom + 1.2f * density)
    canvas.drawRoundRect(shadow, corner, corner, fillPaint(0x40000000))

    // Aro de selección (por fuera del cuadrado)
    if (selected) {
        val ringRect = RectF(
            badge.left - ring / 2f, badge.top - ring / 2f,
            badge.right + ring / 2f, badge.bottom + ring / 2f
        )
        canvas.drawRoundRect(ringRect, corner + ring / 2f, corner + ring / 2f, strokePaint(SAETA_ORANGE, ring))
    }

    canvas.drawRoundRect(badge, corner, corner, fillPaint(SAETA_AMBER))

    val letter = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = side * 0.74f
        isFakeBoldText = true
        textAlign = Paint.Align.CENTER
    }
    val baseline = c - (letter.descent() + letter.ascent()) / 2f
    canvas.drawText("P", c, baseline, letter)
    return bitmap
}

// ---------------------------------------------------------------------------------------------
// Colectivo
// ---------------------------------------------------------------------------------------------

/**
 * Marcador de colectivo. El centro del bitmap es el centro del colectivo (así el marcador queda
 * anclado en su posición real), con espacio de sobra a los cuatro lados para la flecha y la etiqueta.
 *
 * @param orientacion rumbo en grados desde el norte, en sentido horario; null o negativo = sin flecha.
 */
fun createSaetaBusMarkerBitmap(
    density: Float,
    busNumber: String,
    hasRamp: Boolean,
    colorHex: String,
    orientacion: Float?,
    isSelected: Boolean
): Bitmap {
    val d = density
    val s = 1.1f // escala del pictograma respecto del diseño base
    val sa = 1.15f // escala de la flecha de rumbo
    val lineColor = try {
        Color.parseColor(colorHex)
    } catch (_: Exception) {
        SAETA_NAVY
    }

    // Etiqueta con el número de interno (y ♿ si tiene rampa)
    val labelText = if (hasRamp) "\u267F $busNumber" else busNumber
    val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = contrastingTextColor(lineColor)
        textSize = 9.5f * d
        isFakeBoldText = true
        textAlign = Paint.Align.CENTER
    }
    val labelW = maxOf(26f * d, labelPaint.measureText(labelText) + 12f * d)
    val labelH = 15f * d

    val halfX = maxOf(35f * d, labelW / 2f + 3f * d)
    val halfY = 35f * d
    val width = (halfX * 2f).toInt()
    val height = (halfY * 2f).toInt()
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val cx = width / 2f
    val cy = height / 2f

    fun rect(l: Float, t: Float, r: Float, b: Float) =
        RectF(cx + l * d * s, cy + t * d * s, cx + r * d * s, cy + b * d * s)

    val halo = strokePaint(Color.WHITE, 3f * d)
    val navy = fillPaint(SAETA_NAVY)

    // 1. Ruedas, retrovisores y carrocería (con halo blanco para que se vea sobre cualquier recorrido)
    val wheelL = rect(-8.5f, 9.5f, -5f, 12.5f)
    val wheelR = rect(5f, 9.5f, 8.5f, 12.5f)
    val mirrorL = rect(-13.2f, -8f, -11f, -3f)
    val mirrorR = rect(11f, -8f, 13.2f, -3f)
    val body = rect(-11f, -12f, 11f, 10f)
    for (r in listOf(wheelL, wheelR, mirrorL, mirrorR)) {
        canvas.drawRoundRect(r, 1.2f * d * s, 1.2f * d * s, halo)
    }
    canvas.drawRoundRect(body, 5f * d * s, 5f * d * s, halo)
    for (r in listOf(wheelL, wheelR, mirrorL, mirrorR)) {
        canvas.drawRoundRect(r, 1.2f * d * s, 1.2f * d * s, navy)
    }
    canvas.drawRoundRect(body, 5f * d * s, 5f * d * s, navy)

    if (isSelected) {
        val ringRect = rect(-12.5f, -13.5f, 12.5f, 11.5f)
        canvas.drawRoundRect(ringRect, 6.5f * d * s, 6.5f * d * s, strokePaint(SAETA_ORANGE, 3f * d))
    }

    // 2. Parabrisas y luces
    canvas.drawRoundRect(rect(-8f, -9f, 8f, -0.5f), 2f * d * s, 2f * d * s, fillPaint(Color.WHITE))
    val light = fillPaint(Color.WHITE)
    canvas.drawCircle(cx - 6.2f * d * s, cy + 5.2f * d * s, 2.2f * d * s, light)
    canvas.drawCircle(cx + 6.2f * d * s, cy + 5.2f * d * s, 2.2f * d * s, light)

    // 3. Flecha de rumbo (triángulo grande, como en la app oficial)
    var labelBelow = true
    if (orientacion != null && orientacion >= 0f) {
        val angle = Math.toRadians(orientacion.toDouble())
        val dirX = Math.sin(angle).toFloat()
        val dirY = -Math.cos(angle).toFloat()
        // Si el colectivo va hacia el sur, la etiqueta pasa arriba para no taparse con la flecha
        labelBelow = dirY <= 0.35f

        val dist = 15.5f * d * s
        canvas.save()
        canvas.translate(cx + dirX * dist, cy + dirY * dist)
        canvas.rotate(orientacion)
        val arrow = Path().apply {
            moveTo(0f, -12f * d * sa)
            lineTo(8.5f * d * sa, 7f * d * sa)
            lineTo(-8.5f * d * sa, 7f * d * sa)
            close()
        }
        canvas.drawPath(arrow, strokePaint(Color.WHITE, 3f * d))
        canvas.drawPath(arrow, navy)
        canvas.restore()
    }

    // 4. Etiqueta con el número de interno
    val labelCenterY = if (labelBelow) 19f else -19f
    val label = rect(0f, labelCenterY - 7.5f / s, 0f, labelCenterY + 7.5f / s)
    label.left = cx - labelW / 2f
    label.right = cx + labelW / 2f
    canvas.drawRoundRect(label, labelH / 2f, labelH / 2f, fillPaint(lineColor))
    canvas.drawRoundRect(
        label, labelH / 2f, labelH / 2f,
        strokePaint(if (isSelected) SAETA_ORANGE else Color.WHITE, 1.6f * d)
    )
    val textBaseline = label.centerY() - (labelPaint.descent() + labelPaint.ascent()) / 2f
    canvas.drawText(labelText, label.centerX(), textBaseline, labelPaint)

    return bitmap
}

private val saetaBusDrawableCache = mutableMapOf<String, BitmapDrawable>()

/** Misma firma que el marcador original de Güemaps, para poder cambiarlo sin tocar la lógica. */
fun createSaetaBusMarkerDrawable(
    context: Context,
    busNumber: String,
    hasRamp: Boolean,
    colorHex: String = "#E50806",
    orientacion: Float? = null,
    isSelected: Boolean = false
): BitmapDrawable {
    val angleKey = orientacion?.let { ((Math.round(it / 10f) * 10) % 360).toInt() } ?: -1
    val cacheKey = "${busNumber}_${hasRamp}_${colorHex}_${angleKey}_${isSelected}"
    saetaBusDrawableCache[cacheKey]?.let { return it }

    val density = context.resources.displayMetrics.density
    val bitmap = createSaetaBusMarkerBitmap(
        density = density,
        busNumber = busNumber,
        hasRamp = hasRamp,
        colorHex = colorHex,
        orientacion = orientacion,
        isSelected = isSelected
    )
    val drawable = BitmapDrawable(context.resources, bitmap)
    saetaBusDrawableCache[cacheKey] = drawable
    return drawable
}

// ---------------------------------------------------------------------------------------------
// Usuario
// ---------------------------------------------------------------------------------------------

/** Punto azul con anillo blanco y halo translúcido, como la ubicación del usuario en la app oficial. */
fun createSaetaUserLocationBitmap(density: Float): Bitmap {
    val size = (32f * density).toInt()
    val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val c = size / 2f

    canvas.drawCircle(c, c, 15f * density, fillPaint(0x3801458E))
    canvas.drawCircle(c, c, 11f * density, fillPaint(Color.WHITE))
    canvas.drawCircle(c, c, 9f * density, fillPaint(SAETA_USER_BLUE))
    return bitmap
}

fun createSaetaUserLocationBitmap(context: Context): Bitmap =
    createSaetaUserLocationBitmap(context.resources.displayMetrics.density)
