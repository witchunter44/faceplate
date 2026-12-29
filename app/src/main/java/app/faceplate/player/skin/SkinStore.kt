// SPDX-License-Identifier: GPL-3.0-or-later
package app.faceplate.player.skin

import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.Typeface
import android.media.ExifInterface
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

data class SkinEntry(val id: String, val name: String, val author: String, val builtIn: Boolean)

class SkinException(message: String) : Exception(message)

/** The skins on this phone: the ones that come with the app and the ones people made. */
class SkinStore(private val context: Context) {
    private val home = File(context.filesDir, "skins")
    private val entries = MutableStateFlow(list())
    val flow: StateFlow<List<SkinEntry>> = entries.asStateFlow()
    val baseLayout: String by lazy { context.assets.open("layout.json").use { it.readBytes().decodeToString() } }

    internal fun list(): List<SkinEntry> {
        val own = home.listFiles().orEmpty().filter { File(it, "panel.png").exists() }.map { dir ->
            val f = runCatching { Layout.json.decodeFromString<SkinFile>(File(dir, "skin.json").readText()) }.getOrDefault(SkinFile())
            SkinEntry(dir.name, f.name, f.author, false)
        }
        return BUILT_IN.filter { (id, _) -> runCatching { context.assets.open("skins/$id/skin.json").close() }.isSuccess }.map { (id, name) -> SkinEntry(id, name, "Faceplate", true) } + own.sortedBy { it.name.lowercase() }
    }

    fun refresh() { entries.value = list() }
    fun folder(id: String) = File(home, id)
    fun isBuiltIn(id: String) = BUILT_IN.any { it.first == id }

    fun open(id: String, file: String): InputStream? = runCatching {
        if (isBuiltIn(id)) context.assets.open("skins/$id/$file") else File(folder(id), file.substringAfterLast('/')).inputStream()
    }.getOrNull()

    fun read(id: String): SkinFile = open(id, "skin.json")?.use { Layout.json.decodeFromString<SkinFile>(it.readBytes().decodeToString()) } ?: throw SkinException("This skin has no skin.json")

    fun raster(id: String, file: String): Raster? = open(id, file)?.use { decode(it.readBytes()) }

    /** Falls back to the default skin, because the player must never end up without a face. */
    suspend fun load(id: String): Skin = withContext(Dispatchers.IO) {
        try {
            build(id, read(id)) { open(id, it) }
        } catch (e: Exception) {
            Log.w("Faceplate", "Skin $id cannot be used", e)
            build(DEFAULT, read(DEFAULT)) { open(DEFAULT, it) }
        }
    }

    /** A skin that is not saved yet, for looking at. */
    suspend fun preview(file: SkinFile, files: Map<String, ByteArray>): Skin = withContext(Dispatchers.Default) { build(DRAFT, file) { files[it]?.inputStream() } }

    /** The same for a skin that is being changed: [pictures] are there already and need no unpacking. */
    suspend fun preview(file: SkinFile, files: Map<String, ByteArray>, pictures: Map<String, Raster>): Skin = withContext(Dispatchers.Default) { build(DRAFT, file, pictures) { files[it]?.inputStream() } }

    suspend fun editor(id: String): SkinEditor = withContext(Dispatchers.Default) {
        val file = read(id)
        val skin = build(id, file) { open(id, it) }
        SkinEditor(
            file, skin.layout, skin.panel.bitmap.toRaster(), skin.pressed.bitmap.toRaster(), skin.strip.bitmap.toRaster(), skin.window.bitmap.toRaster(),
            if (file.shapes) raster(id, "map.png") else null, file.frames.values.mapNotNull { f -> raster(id, f.file)?.let { f.file to it } }.toMap(), skin.colors, open(id, "window.png")?.use { true } == true, raster(id, "bare.png"),
        )
    }

    private fun build(id: String, file: SkinFile, ready: Map<String, Raster> = emptyMap(), open: (String) -> InputStream?): Skin {
        fun raster(name: String): Raster? = ready[name] ?: open(name)?.use { decode(it.readBytes()) }
        val layout = Layout.parse(baseLayout, file.layout)
        val panel = raster("panel.png") ?: throw SkinException("This skin has no panel.png")
        val d = panel.w / layout.width
        if (d < 1 || panel.w != layout.width * d || panel.h < layout.panelHeight * d) throw SkinException("panel.png has the wrong size")
        val painted = raster("strip.png")?.takeIf { it.w == layout.width * (it.w / layout.width) && it.w >= layout.width }
        val sd = painted?.let { it.w / layout.width } ?: d
        val ground = raster("window.png")?.takeIf { it.w >= 270 && it.w % 270 == 0 && it.h >= SkinMaker.WINDOW_HEIGHT * (it.w / 270) }
        // what is written on the other windows has to stand out from them, not from the panel
        val colors = colorsOf(panel, painted, layout, d, sd, file.colors, !isBuiltIn(id)).let { c -> ground?.mainColor(SkinMaker.scaled(SkinMaker.BODY, ground.w / 270))?.takeIf { it != 0 }?.let { c.copy(case = it) } ?: c }
        val strip = painted ?: Raster(layout.width * d, layout.strip * d).also { SkinMaker.knobs(it, layout, d, colors) }
        val pressed = raster("pressed.png")?.takeIf { it.w == panel.w && it.h >= layout.panelHeight * d } ?: SkinMaker.pressed(panel, layout, d, colors)
        val window = ground ?: SkinMaker.window(colors)
        val list = outline(open, id, file.fonts["list"]) ?: builtInFont("ostry-waski-11.ttf", 11f)
        val small = outline(open, id, file.fonts["small"]) ?: builtInFont("silkscreen.ttf", 8f)
        val display = outline(open, id, file.fonts["display"]) ?: small
        val shapes = if (file.shapes) raster("map.png")?.takeIf { it.w % layout.width == 0 } else null
        return Skin(
            id = id, file = file, builtIn = isBuiltIn(id), layout = layout,
            panel = Sprite(panel.toBitmap(), d), pressed = Sprite(pressed.toBitmap(), d), strip = Sprite(strip.toBitmap(), sd), window = Sprite(window.toBitmap(), window.w / 270), bar = window.mainColor(SkinMaker.scaled(SkinMaker.TITLE, window.w / 270)),
            edges = if (file.tile) 0 to 0 else SkinMaker.edges(panel, layout, d),
            colors = colors, spectrum = file.spectrum.mapNotNull(::parseColor).ifEmpty { bars(colors) },
            display = glyphs(::raster, file.fonts["display"], display) ?: display, small = glyphs(::raster, file.fonts["small"], small) ?: small, list = glyphs(::raster, file.fonts["list"], list) ?: list,
            clock = glyphs(::raster, file.fonts["clock"], display) ?: outline(open, id, file.fonts["clock"]) ?: glyphs({ raster(DEFAULT, it) }, read(DEFAULT).fonts["clock"]?.copy(tint = true), display) ?: display,
            listFace = list, smallFace = small,
            frames = file.frames.mapNotNull { (key, f) -> raster(f.file)?.let { key to (Sprite(it.toBitmap(), d) to f.count.coerceAtLeast(1)) } }.toMap(),
            curve = file.curve.mapNotNull(::parseColor).ifEmpty { null } ?: file.spectrum.mapNotNull(::parseColor).ifEmpty { bars(colors) },
            peak = file.colors["peak"]?.let(::parseColor) ?: mix(colors.playing, colors.glass, .3f),
            shapes = shapes, shapeColors = MapColors.of(layout.elements.keys),
        )
    }

    private fun colorsOf(panel: Raster, strip: Raster?, layout: Layout, d: Int, sd: Int, given: Map<String, String>, strict: Boolean): SkinColors =
        SkinMaker.colors(panel, if (strip != null && sd != d) strip.resized(layout.width * d, strip.h * d / sd) else strip, layout, d, given, strict)

    private fun bars(c: SkinColors) = List(16) { i -> val t = i / 15f; if (t < .5f) mix(c.low, c.mid, t * 2) else mix(c.mid, c.high, t * 2 - 1) }

    // ------------------------------------------------------------ fonts

    private fun builtInFont(file: String, size: Float) = OutlineFont(Typeface.createFromAsset(context.assets, "fonts/$file"), size, pixel = true)

    private fun outline(open: (String) -> InputStream?, id: String, spec: FontSpec?): OutlineFont? {
        val name = spec?.file ?: return null
        val own = if (isBuiltIn(id)) null else open(name)?.use { it.readBytes() }
        val face = runCatching {
            if (own == null) Typeface.createFromAsset(context.assets, "fonts/$name") else {
                val temp = File.createTempFile("font", null, context.cacheDir)
                try {
                    temp.writeBytes(own)
                    Typeface.Builder(temp).build()
                } finally {
                    temp.delete()
                }
            }
        }.getOrNull() ?: return null
        return OutlineFont(face, spec.size.takeIf { it in 4f..60f } ?: 11f, pixel = own == null && (name.startsWith("silkscreen") || name.startsWith("ostry")), spec.upper, spec.spacing.toFloat())
    }

    private fun glyphs(raster: (String) -> Raster?, spec: FontSpec?, fallback: SkinFont): SkinFont? {
        val sheet = spec?.glyphs?.let { raster(it) } ?: return null
        val total = spec.widths.sum()
        if (total <= 0 || spec.widths.size != spec.chars.length || sheet.w % total != 0) return null
        val d = sheet.w / total
        val height = sheet.h / d
        var x = 0
        val map = HashMap<Char, Area>()
        spec.chars.forEachIndexed { i, c ->
            map[c] = Area(x, 0, spec.widths[i], height)
            x += spec.widths[i]
        }
        return GlyphFont(Sprite(sheet.toBitmap(), d), map, height, spec.tint, spec.spacing, fallback)
    }

    // ------------------------------------------------------------ adding, sharing, removing

    fun newId(name: String): String {
        val base = name.lowercase().map { if (it in 'a'..'z' || it in '0'..'9') it else '-' }.joinToString("").replace(Regex("-+"), "-").trim('-').take(40).ifEmpty { "skin" }
        return generateSequence(1) { it + 1 }.map { if (it == 1) "my-$base" else "my-$base-$it" }.first { !folder(it).exists() }
    }

    /** Writes a whole skin at once: a half-written one never shows up. */
    suspend fun save(id: String, file: SkinFile, files: Map<String, ByteArray>) = withContext(Dispatchers.IO) {
        val temp = File(home, ".$id").apply { deleteRecursively(); mkdirs() }
        for ((name, bytes) in files) File(temp, safeName(name) ?: continue).writeBytes(bytes)
        File(temp, "skin.json").writeText(Layout.json.encodeToString(file))
        folder(id).deleteRecursively()
        if (!temp.renameTo(folder(id))) throw SkinException("The skin could not be saved")
        refresh()
    }

    suspend fun files(id: String): Map<String, ByteArray> = withContext(Dispatchers.IO) {
        val names = if (isBuiltIn(id)) context.assets.list("skins/$id").orEmpty().toList() else folder(id).list().orEmpty().toList()
        names.filter { it != "skin.json" }.mapNotNull { n -> open(id, n)?.use { n to it.readBytes() } }.toMap()
    }

    suspend fun delete(id: String) = withContext(Dispatchers.IO) {
        if (!isBuiltIn(id)) folder(id).deleteRecursively()
        refresh()
    }

    /** One .faceplate file: a ZIP with skin.json and the pictures. */
    suspend fun export(id: String, out: OutputStream) = withContext(Dispatchers.IO) {
        ZipOutputStream(out).use { zip ->
            zip.putNextEntry(ZipEntry("skin.json"))
            zip.write(Layout.json.encodeToString(read(id)).encodeToByteArray())
            for ((name, bytes) in files(id)) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
            }
        }
    }

    suspend fun import(input: InputStream, title: String = ""): String = withContext(Dispatchers.IO) {
        val files = unzip(input)
        val json = files["skin.json"]
        if (json == null) {
            val (file, pictures) = WinampSkin.convert(files, title.ifBlank { "Winamp skin" }, Layout.parse(baseLayout), ::decode)
            return@withContext newId(file.name).also { save(it, file, pictures.mapValues { p -> png(p.value) }) }
        }
        val file = runCatching { Layout.json.decodeFromString<SkinFile>(json.decodeToString()) }.getOrNull() ?: throw SkinException("skin.json cannot be read")
        val layout = runCatching { Layout.parse(baseLayout, file.layout) }.getOrNull() ?: throw SkinException("The layout in skin.json cannot be read")
        val panel = files["panel.png"]?.let(::decode) ?: throw SkinException("panel.png is missing or damaged")
        if (panel.w % layout.width != 0 || panel.h < layout.panelHeight * (panel.w / layout.width)) throw SkinException("panel.png should be ${layout.width} x ${layout.panelHeight} pixels, or a whole number of times larger")
        val id = newId(file.name)
        save(id, file, files - "skin.json")
        id
    }

    companion object {
        const val DEFAULT = "deck2000"
        const val DRAFT = "draft"
        val BUILT_IN = listOf("deck2000" to "Deck 2000", "jelly" to "Jelly", "bakelite" to "Bakelite", "bathyscaphe" to "Bathyscaphe", "minidisc" to "Minidisc", "ballpoint" to "Ballpoint")
        private const val MAX_FILE = 24 * 1024 * 1024
        private const val MAX_TOTAL = 64 * 1024 * 1024

        /** A bare file name, or null for anything that tries to leave its folder. */
        fun safeName(name: String): String? = name.replace('\\', '/').substringAfterLast('/').takeIf { it.isNotEmpty() && it.length < 100 && !it.startsWith('.') && it.none { c -> c.code < 32 || c in ":*?\"<>|" } }

        /** Unpacks a skin somebody else made: folders are ignored, sizes are limited. */
        fun unzip(input: InputStream): Map<String, ByteArray> {
            val out = LinkedHashMap<String, ByteArray>()
            var total = 0
            try {
                ZipInputStream(input).use { zip ->
                    while (true) {
                        val entry = zip.nextEntry ?: break
                        val name = safeName(entry.name) ?: continue
                        if (entry.isDirectory || out.size >= 200) continue
                        val buffer = ByteArrayOutputStream()
                        val chunk = ByteArray(16384)
                        while (true) {
                            val n = zip.read(chunk)
                            if (n < 0) break
                            buffer.write(chunk, 0, n)
                            total += n
                            if (buffer.size() > MAX_FILE || total > MAX_TOTAL) throw SkinException("This file is too large to be a skin")
                        }
                        out[name.lowercase()] = buffer.toByteArray()
                    }
                }
            } catch (e: SkinException) {
                throw e
            } catch (e: Exception) {
                if (out.isEmpty()) throw SkinException("This file is damaged, or it is not a skin")
            }
            if (out.isEmpty()) throw SkinException("This file is not a skin")
            return out
        }

        /** Null for something that is not a picture, or one that would not fit in memory. */
        fun decode(bytes: ByteArray): Raster? {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth !in 1..8192 || bounds.outHeight !in 1..8192 || bounds.outWidth.toLong() * bounds.outHeight > 24_000_000) return null
            val options = BitmapFactory.Options().apply { inScaled = false; inPreferredConfig = android.graphics.Bitmap.Config.ARGB_8888 }
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)?.toRaster()
        }

        /** A photo, at most [long] pixels long and the right way up. */
        fun photo(bytes: ByteArray, long: Int = 3200): Raster? {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            val options = BitmapFactory.Options().apply { inScaled = false; inPreferredConfig = android.graphics.Bitmap.Config.ARGB_8888; inSampleSize = 1 }
            while (maxOf(bounds.outWidth, bounds.outHeight) / options.inSampleSize > long) options.inSampleSize *= 2
            val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) ?: return null
            val turn = runCatching { ExifInterface(bytes.inputStream()).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1) }.getOrDefault(1)
            val degrees = when (turn) { ExifInterface.ORIENTATION_ROTATE_90 -> 90f; ExifInterface.ORIENTATION_ROTATE_180 -> 180f; ExifInterface.ORIENTATION_ROTATE_270 -> 270f; else -> 0f }
            return (if (degrees == 0f) bitmap else android.graphics.Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, android.graphics.Matrix().apply { postRotate(degrees) }, false)).toRaster()
        }

        fun png(raster: Raster): ByteArray = ByteArrayOutputStream().also { raster.toBitmap().compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
    }
}
