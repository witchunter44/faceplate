// SPDX-License-Identifier: GPL-3.0-or-later
package app.faceplate.player.skin

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.Rect
import android.graphics.Typeface
import kotlin.math.ceil
import kotlin.math.roundToInt

fun Raster.toBitmap(): Bitmap = Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)

fun Bitmap.toRaster(): Raster {
    val soft = if (config == Bitmap.Config.HARDWARE) copy(Bitmap.Config.ARGB_8888, false) else this
    return Raster(width, height).also { soft.getPixels(it.px, 0, width, 0, 0, width, height) }
}

/** A picture with a known number of pixels per unit. Its pixels stay square at every screen size. */
class Sprite(private val source: Bitmap, val density: Int) {
    val width: Int get() = source.width / density
    val height: Int get() = source.height / density
    val bitmap: Bitmap get() = source
    private var bitmapNow = source
    private var times = 1
    private var ready = 0f
    private val paint = Paint()
    private val from = Rect()
    private val to = Rect()

    /** [u]: screen pixels per unit. Coordinates are in units. */
    fun draw(canvas: Canvas, src: Area, x: Float, y: Float, w: Float, h: Float, u: Float, tint: Int? = null, alpha: Int = 255) {
        prepare(u)
        val d = density * times
        from.set(src.x * d, src.y * d, src.right * d, src.bottom * d)
        to.set((x * u).roundToInt(), (y * u).roundToInt(), ((x + w) * u).roundToInt(), ((y + h) * u).roundToInt())
        paint.colorFilter = tint?.let { PorterDuffColorFilter(it, PorterDuff.Mode.SRC_IN) }
        paint.alpha = alpha
        canvas.drawBitmap(bitmapNow, from, to, paint)
    }

    fun draw(canvas: Canvas, src: Area, x: Int, y: Int, u: Float) = draw(canvas, src, x.toFloat(), y.toFloat(), src.w.toFloat(), src.h.toFloat(), u)

    /** When a pixel does not cover a whole number of screen pixels: enlarge first, then smooth only the last bit. */
    private fun prepare(u: Float) {
        if (ready == u) return
        val ratio = u / density
        val whole = ratio >= 1 && ratio == ratio.roundToInt().toFloat()
        val wanted = if (whole || ratio <= 1 || density >= 3) 1 else ceil(ratio).toInt()
        if (wanted != times) bitmapNow = if (wanted == 1) source else Bitmap.createScaledBitmap(source, source.width * wanted, source.height * wanted, false)
        times = wanted
        paint.isFilterBitmap = !whole
        ready = u
    }
}

/** Letters of a skin, measured in units. */
sealed class SkinFont {
    /** Height of capitals. */
    abstract val cap: Float
    abstract fun width(text: String): Float
    /** [top]: where the capitals begin. */
    abstract fun draw(canvas: Canvas, text: String, x: Float, top: Float, u: Float, color: Int)

    fun fit(text: String, width: Float): String {
        if (width(text) <= width) return text
        var low = 0
        var high = text.length
        while (low < high) {
            val middle = (low + high + 1) / 2
            if (width(text.take(middle).trimEnd() + "...") <= width) low = middle else high = middle - 1
        }
        return text.take(low).trimEnd() + "..."
    }
}

/** A TTF or OTF font. Characters it lacks are drawn with the font of the system. */
class OutlineFont(val typeface: Typeface, val size: Float, private val pixel: Boolean, private val upper: Boolean = false, private val spacing: Float = 0f) : SkinFont() {
    private val paint = Paint(Paint.SUBPIXEL_TEXT_FLAG).apply { typeface = this@OutlineFont.typeface }
    private val bounds = Rect()
    override val cap: Float

    init {
        paint.textSize = size * PRECISE
        paint.getTextBounds("H", 0, 1, bounds)
        cap = bounds.height().toFloat().takeIf { it > 0 }?.div(PRECISE) ?: (size * .7f)
    }

    private fun shown(text: String) = if (upper) text.uppercase() else text

    override fun width(text: String): Float {
        paint.textSize = size * PRECISE
        paint.letterSpacing = spacing / size
        return paint.measureText(shown(text)) / PRECISE
    }

    override fun draw(canvas: Canvas, text: String, x: Float, top: Float, u: Float, color: Int) {
        paint.textSize = size * u
        paint.letterSpacing = spacing / size
        paint.color = color
        paint.isAntiAlias = !(pixel && u == u.roundToInt().toFloat())
        canvas.drawText(shown(text), (x * u).roundToInt().toFloat(), ((top + cap) * u).roundToInt().toFloat(), paint)
    }

    private companion object { const val PRECISE = 16f }
}

/** Letters painted by hand. */
class GlyphFont(private val sheet: Sprite, private val glyphs: Map<Char, Area>, private val height: Int, private val tint: Boolean, private val spacing: Int, private val fallback: SkinFont) : SkinFont() {
    override val cap: Float get() = height.toFloat()

    private fun find(c: Char): Area? = glyphs[c] ?: glyphs[c.uppercaseChar()] ?: glyphs[c.lowercaseChar()] ?: plain[c]?.let { glyphs[it] ?: glyphs[it.uppercaseChar()] }

    override fun width(text: String): Float {
        var w = 0f
        for (c in text) w += (find(c)?.w?.toFloat() ?: if (c == ' ') height / 2f else fallback.width(c.toString())) + spacing
        return (w - spacing).coerceAtLeast(0f)
    }

    override fun draw(canvas: Canvas, text: String, x: Float, top: Float, u: Float, color: Int) {
        var at = x
        for (c in text) {
            val g = find(c)
            if (g != null) sheet.draw(canvas, g, at, top, g.w.toFloat(), g.h.toFloat(), u, color.takeIf { tint })
            else if (c != ' ') fallback.draw(canvas, c.toString(), at, top + (height - fallback.cap).coerceAtLeast(0f), u, color)
            at += (g?.w?.toFloat() ?: if (c == ' ') height / 2f else fallback.width(c.toString())) + spacing
        }
    }

    private companion object {
        /** Letters without a painted version of their own borrow the plain one. */
        val plain: Map<Char, Char> = buildMap {
            val pairs = listOf("ąáàâäãåāă" to 'a', "ćčçĉ" to 'c', "ďđ" to 'd', "ęéèêëēě" to 'e', "ğĝģ" to 'g', "íìîïīįı" to 'i', "łľĺļ" to 'l', "ńňñņ" to 'n', "óòôöõøōő" to 'o', "řŕ" to 'r', "śšşșŝ" to 's', "ťţț" to 't', "úùûüūůűų" to 'u', "ýÿ" to 'y', "źżž" to 'z')
            for ((from, to) in pairs) for (c in from) { put(c, to); put(c.uppercaseChar(), to.uppercaseChar()) }
            put('’', '\''); put('‘', '\''); put('“', '"'); put('”', '"'); put('–', '-'); put('—', '-'); put('−', '-')
        }
    }
}

class Skin(
    val id: String,
    val file: SkinFile,
    val builtIn: Boolean,
    val layout: Layout,
    val panel: Sprite,
    val pressed: Sprite,
    val strip: Sprite,
    val window: Sprite,
    /** The title bar of a window, which may differ from the rest of it. */
    val bar: Int,
    /** Rows of the list area that are not repeated: at its top and at its bottom. */
    val edges: Pair<Int, Int>,
    val colors: SkinColors,
    /** Colours of the bars, from the lowest. */
    val spectrum: List<Int>,
    val display: SkinFont,
    val small: SkinFont,
    val list: SkinFont,
    val clock: SkinFont,
    /** Fonts for windows, which always use letters that can be typed. */
    val listFace: OutlineFont,
    val smallFace: OutlineFont,
    val frames: Map<String, Pair<Sprite, Int>>,
    val curve: List<Int>,
    val peak: Int,
    private val shapes: Raster?,
    private val shapeColors: Map<Int, String>,
) {
    val name: String get() = file.name

    /**
     * What is under a finger, in units of a part: the thing itself, or the nearest one within [slack],
     * because a finger is wider than a button from the year 2000.
     */
    fun hit(part: Part, x: Float, y: Float, slack: Float): String? {
        val here = layout.visible(part).filter { it.value.type !in PASSIVE }
        if (shapes != null) {
            val d = shapes.w / layout.width
            val px = (x * d).toInt()
            val py = ((y + layout.top(part)) * d).toInt()
            if (px in 0 until shapes.w && py in 0 until shapes.h) shapeColors[shapes[px, py]]?.takeIf { it in here }?.let { return it }
        }
        here.filter { it.value.type != Kind.ROLL && it.value.area.contains(x, y) }.minByOrNull { it.value.w * it.value.h }?.let { return it.key }
        here.filter { it.value.type != Kind.ROLL }.minByOrNull { it.value.area.distance(x, y) }?.takeIf { it.value.area.distance(x, y) <= slack && here.none { r -> r.value.type == Kind.ROLL && r.value.area.contains(x, y) && it.value.area.distance(x, y) > slack / 3 } }?.let { return it.key }
        return here.entries.firstOrNull { it.value.type == Kind.ROLL && it.value.area.contains(x, y) }?.key
    }

    val raised: Set<String> = layout.raised()

    companion object {
        val PASSIVE = setOf(Kind.STATE, Kind.CURVE, Kind.ROWS, Kind.LAMP)
    }
}
