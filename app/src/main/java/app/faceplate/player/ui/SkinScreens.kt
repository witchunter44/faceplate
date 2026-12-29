// SPDX-License-Identifier: GPL-3.0-or-later
package app.faceplate.player.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.faceplate.player.App
import app.faceplate.player.app
import app.faceplate.player.skin.BaseSkin
import app.faceplate.player.skin.Fill
import app.faceplate.player.skin.FontSpec
import app.faceplate.player.skin.Layout
import app.faceplate.player.skin.MapColors
import app.faceplate.player.skin.Part
import app.faceplate.player.skin.PhotoReader
import app.faceplate.player.skin.Raster
import app.faceplate.player.skin.Sheet
import app.faceplate.player.skin.SheetReader
import app.faceplate.player.skin.Skin
import app.faceplate.player.skin.SkinBuilder
import app.faceplate.player.skin.SkinEntry
import app.faceplate.player.skin.SkinException
import app.faceplate.player.skin.SkinFile
import app.faceplate.player.skin.SkinStore
import app.faceplate.player.skin.Spot
import app.faceplate.player.skin.Template
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Something to make a skin of that came from outside the app. */
data class ImportSource(val uri: Uri)

/** A visualizer caught in the middle of a song. */
fun still() = Animation().also { a -> for (i in a.levels.indices) { a.levels[i] = ((kotlin.math.sin(i * .9) + 1.4) / 3.2 * (1 - i / 50.0)).toFloat().coerceIn(.05f, 1f); a.peaks[i] = a.levels[i] + .08f } }

/** The player as it would look with this skin, smaller and without reacting to anything. */
@Composable
fun SkinPreview(skin: Skin, deck: Deck, width: Int, modifier: Modifier = Modifier, parts: List<Part> = listOf(Part.PLAYER, Part.EQ)) {
    val outer = LocalUi.current
    val anim = remember { still() }
    val u = outer.u * width / skin.layout.width
    CompositionLocalProvider(LocalUi provides remember(skin, u) { Ui(skin, u, 1f) }) {
        Column(modifier.semantics { contentDescription = "Preview of ${skin.name}" }) { for (p in parts) PanelPart(p, deck, anim, interactive = false) }
    }
}

@Composable
fun SkinsScreen(deck: Deck, nav: Nav) {
    val app = LocalContext.current.app
    val entries by app.skins.flow.collectAsStateWithLifecycle()
    val current = deck.settings.skin
    val import = rememberSkinImport(nav)
    Window("Change faceplate", nav::back) {
        Row(Modifier.fillMaxWidth().padding(6.un), Arrangement.spacedBy(2.un)) {
            PushButton("Draw your own", Modifier.weight(1f)) { nav.open(Screen.Draw) }
            PushButton("Import a file", Modifier.weight(1f), onClick = import)
        }
        BoxWithConstraints(Modifier.weight(1f)) {
            // a tablet shows several next to each other
            val side = (maxWidth / 248.un).toInt().coerceAtLeast(1)
            Column(Modifier.verticalScroll(rememberScrollState())) {
                for (row in entries.chunked(side)) Row {
                    for (e in row) key(e.id) { Choice(e, e.id == current, deck, nav, Modifier.weight(1f)) }
                    if (row.size < side) Spacer(Modifier.weight((side - row.size).toFloat()))
                }
            }
        }
    }
}

@Composable
private fun Choice(e: SkinEntry, used: Boolean, deck: Deck, nav: Nav, modifier: Modifier) {
    val app = LocalContext.current.app
    val version by app.skinVersion.collectAsStateWithLifecycle()
    val skin by produceState<Skin?>(null, e.id, version) { value = app.skins.load(e.id) }
    val source = remember { MutableInteractionSource() }
    Column(modifier.padding(horizontal = 6.un, vertical = 5.un)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Label(e.name + if (used) "  (in use)" else "", Modifier.weight(1f).padding(start = 4.un), color = LocalUi.current.onCase)
            IconButton(Icons.MORE, "Menu of ${e.name}") { nav.popup = { SkinMenu(e.id, e.name, e.builtIn, nav) } }
        }
        Box(Modifier.fillMaxWidth().tap(source, label = "Use ${e.name}") { app.settings.update { it.copy(skin = e.id) } }.padding(top = 2.un), Alignment.Center) {
            val s = skin
            if (s != null) SkinPreview(s, deck, 236) else Box(Modifier.height(200.un))
        }
    }
}

@Composable
private fun SkinMenu(id: String, name: String, builtIn: Boolean, nav: Nav) {
    val app = LocalContext.current.app
    Popup(nav::close, name) {
        MenuItem("Use it") { nav.close(); app.settings.update { it.copy(skin = id) } }
        MenuItem("Edit: move things, colours, fonts...") { nav.open(Screen.Edit(id)) }
        MenuItem("Save as a .faceplate file...") { nav.saving = Saving.skin(id, name) }
        if (!builtIn) {
            Divider()
            MenuItem("Delete...") {
                nav.popup = {
                    Confirm("Delete faceplate", "Delete \"$name\" from this phone?", "Delete", nav) {
                        if (app.settings.value.skin == id) app.settings.update { it.copy(skin = SkinStore.DEFAULT) }
                        app.scope.launch { app.skins.delete(id) }
                    }
                }
            }
        }
    }
}

/** Opens whatever a skin can be made of: the content decides what it is. */
@Composable
fun rememberSkinImport(nav: Nav): () -> Unit {
    val app = LocalContext.current.app
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) importSkin(app, uri, nav) }
    return { launcher.launch(arrayOf("*/*")) }
}

fun importSkin(app: App, uri: Uri, nav: Nav) {
    app.scope.launch {
        val head = withContext(Dispatchers.IO) { runCatching { app.contentResolver.openInputStream(uri)!!.use { s -> ByteArray(4).also { s.read(it) } } }.getOrNull() }
        if (head == null) { nav.note = "The file cannot be opened"; return@launch }
        if (head[0] != 'P'.code.toByte() || head[1] != 'K'.code.toByte()) {
            withContext(Dispatchers.Main) { nav.open(Screen.Import(ImportSource(uri))) }
            return@launch
        }
        val id = try {
            withContext(Dispatchers.IO) { app.contentResolver.openInputStream(uri)!!.use { app.skins.import(it, displayName(app, uri).substringBeforeLast('.')) } }
        } catch (e: Exception) {
            nav.note = (e as? SkinException)?.message ?: "This file is not a skin"
            return@launch
        }
        app.settings.update { it.copy(skin = id) }
        app.skinVersion.value++
        nav.note = "Imported. Tap MENU, then Change faceplate, to go back to another one."
        withContext(Dispatchers.Main) { nav.home() }
    }
}

// ------------------------------------------------------------ drawing your own

/** A skin in the making. */
@Stable
class Workshop(private val app: App) {
    /** [source]: the photo the sheet was read from, for correcting its corners. */
    class Page(val raster: Raster, val paper: Boolean, val source: Uri? = null, val corners: List<Spot>? = null)

    val pages = mutableStateMapOf<Sheet, Page>()
    val fonts = mutableStateMapOf<String, Pair<String, ByteArray>>()
    val sizes = mutableStateMapOf<String, Float>()
    var fill by mutableStateOf(Fill.BASE)
    var name by mutableStateOf("")
    var author by mutableStateOf("")
    var result by mutableStateOf<Result?>(null)
    var error by mutableStateOf<String?>(null)
    var busy by mutableStateOf(false)
    var changes by mutableIntStateOf(0)
    var corners by mutableStateOf<Corners?>(null)

    class Result(val file: SkinFile, val files: Map<String, ByteArray>, val skin: Skin, val notes: List<String>)

    private val layout: Layout by lazy { Layout.parse(app.skins.baseLayout) }
    private val template by lazy { Template(app, layout) }

    fun template() = template
    val width: Int get() = layout.width
    val height: Int get() = layout.sheetHeight

    private fun bytes(uri: Uri): ByteArray = runCatching { app.contentResolver.openInputStream(uri)?.use { it.readBytes() } }.getOrNull() ?: throw SkinException("The picture cannot be opened")

    /** Runs one job at a time and turns its trouble into a line of text. */
    private suspend fun <T> work(job: suspend () -> T): T? {
        busy = true
        error = null
        return try {
            withContext(Dispatchers.Default) { job() }
        } catch (e: SkinException) {
            error = e.message
            null
        } catch (e: OutOfMemoryError) {
            error = "This picture is too large for this phone"
            null
        } finally {
            busy = false
        }
    }

    /** Takes in a drawing or a photo of one. False when somebody has to show where the corners of the sheet are. */
    suspend fun put(sheet: Sheet, uri: Uri): Boolean {
        var lost: Corners? = null
        val page = work {
            val bytes = bytes(uri)
            val whole = SkinStore.decode(bytes)
            if (whole != null && (1..4).any { whole.w == layout.width * it && whole.h == layout.sheetHeight * it }) return@work Page(SheetReader.normalize(whole, layout), false)
            val photo = SkinStore.photo(bytes) ?: throw SkinException("This is not a picture that can be read. PNG and JPG work best.")
            val found = if (sheet == Sheet.MAP) null else PhotoReader.find(photo, layout)
            when {
                found != null -> Page(PhotoReader.straighten(photo, found, layout), true, uri, found)
                sheet == Sheet.MAP || SheetReader.fits(photo, layout) -> Page(SheetReader.normalize(whole ?: photo, layout), false)
                else -> { lost = Corners(sheet, uri, photo, null); null }
            }
        }
        if (page != null) { pages[sheet] = page; changes++ }
        corners = lost
        return lost == null
    }

    /** Opens the photo of a sheet once more, to move its corners. */
    suspend fun reopen(sheet: Sheet): Boolean {
        val page = pages[sheet] ?: return false
        val uri = page.source ?: return false
        corners = work { SkinStore.photo(bytes(uri))?.let { Corners(sheet, uri, it, page.corners) } }
        return corners != null
    }

    suspend fun straighten(job: Corners): Boolean {
        val page = work { Page(PhotoReader.straighten(job.picture, job.points, layout), true, job.uri, job.points.takeIf { job.turns == 0 }) } ?: return false
        pages[job.sheet] = page
        changes++
        return true
    }

    suspend fun build() {
        val panel = pages[Sheet.PANEL]
        if (panel == null) { result = null; return }
        busy = true
        error = null
        try {
            result = withContext(Dispatchers.Default) { make(panel) }
        } catch (e: SkinException) {
            error = e.message
        } finally {
            busy = false
        }
    }

    private suspend fun make(panel: Page): Result {
        val notes = ArrayList<String>()
        val map = pages[Sheet.MAP]?.let { MapColors.read(it.raster, layout) }
        fun read(sheet: Sheet, p: Page) = SheetReader.read(p.raster, template.raster(sheet, p.raster.w / layout.width), layout, p.paper)
        val face = read(Sheet.PANEL, panel)
        val down = pages[Sheet.PRESSED]?.let { read(Sheet.PRESSED, it) }
        val letters = pages[Sheet.LETTERS]?.let { p -> SheetReader.letters(SheetReader.read(p.raster, template.raster(Sheet.LETTERS, p.raster.w / layout.width), layout, p.paper, emptyMap()).picture, p.raster.w / layout.width) }
        val own = SkinStore.DEFAULT
        val base = BaseSkin(app.skins.raster(own, "panel.png")!!, app.skins.raster(own, "pressed.png")!!, app.skins.raster(own, "strip.png")!!, 1)
        val parts = SkinBuilder.build(name, author, layout, face, down, map, letters, fill, base, own)
        val missing = if (map == null) layout.elements.filter { !it.value.hidden && it.key !in face.painted }.values.map { it.name } else map.missing.mapNotNull { layout.elements[it]?.name }
        if (missing.isNotEmpty()) notes += if (map == null) "Not painted: ${missing.joinToString(", ")}." else "Not on the map, so hidden: ${missing.joinToString(", ")}."
        if (pages[Sheet.PRESSED] != null && parts.clock == null) notes += "The clock uses a ready set of digits, because not all ten were painted."
        var file = parts.file
        for ((key, f) in fonts) file = file.copy(fonts = file.fonts + (key to FontSpec(file = f.first, size = sizes[key] ?: if (key == "clock") 24f else 10f)))
        val files = buildMap {
            put("panel.png", SkinStore.png(parts.panel))
            put("pressed.png", SkinStore.png(parts.pressed))
            put("strip.png", SkinStore.png(parts.strip))
            parts.map?.let { put("map.png", SkinStore.png(it)) }
            parts.clock?.let { put("clock.png", SkinStore.png(it.sheet)) }
            parts.letters?.let { put("letters.png", SkinStore.png(it.sheet)) }
            for (f in fonts.values) put(f.first, f.second)
        }
        return Result(file, files, app.skins.preview(file, files), notes)
    }
}

@Composable
fun DrawScreen(shop: Workshop, deck: Deck, nav: Nav, start: ImportSource? = null) {
    val app = LocalContext.current.app
    val ui = LocalUi.current
    LaunchedEffect(start) {
        if (start != null && shop.pages.isEmpty()) add(shop, Sheet.PANEL, start.uri, nav)
    }
    LaunchedEffect(shop.changes, shop.fill) { shop.build() }
    Window("Draw your own", nav::back) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            val r = shop.result
            if (r != null) {
                Box(Modifier.fillMaxWidth().padding(top = 8.un), Alignment.Center) { SkinPreview(r.skin, deck, 200, parts = listOf(Part.PLAYER, Part.EQ, Part.LIST_TITLE, Part.LIST_FOOTER)) }
                for (n in r.notes) Note(n)
            } else Note("Save a template, paint over it in any drawing program, then add the picture here. Or print it, draw with pens, and take a photo. The first sheet is enough.", Modifier.padding(top = 6.un))
            shop.error?.let { Note(it) }
            if (shop.busy) Note("Looking at your drawing...")
            for (sheet in Sheet.entries) SheetSlot(sheet, shop, nav)
            Divider()
            if (r != null) {
                Heading("Places you left empty")
                Choice(listOf(Fill.BASE to "As in Deck 2000", Fill.PLAIN to "In my colours"), shop.fill) { shop.fill = it }
                Heading("Fonts")
                FontRow("display", "Song title", shop)
                FontRow("clock", "Clock", shop)
                FontRow("list", "Playlist and windows", shop)
                Heading("Name")
                Field(shop.name, "Name of the faceplate", Modifier.fillMaxWidth().padding(horizontal = 8.un), hint = "My faceplate") { shop.name = it.take(60) }
                Heading("Drawn by")
                Field(shop.author, "Author", Modifier.fillMaxWidth().padding(horizontal = 8.un)) { shop.author = it.take(60) }
            }
        }
        if (r(shop) != null) Row(Modifier.fillMaxWidth().padding(6.un), Arrangement.spacedBy(4.un)) {
            PushButton("Save and use", Modifier.weight(1f)) {
                val made = shop.result ?: return@PushButton
                app.scope.launch {
                    val file = made.file.copy(name = shop.name.trim().ifEmpty { "My faceplate" }, author = shop.author.trim())
                    val id = app.skins.newId(file.name)
                    app.skins.save(id, file, made.files)
                    app.settings.update { it.copy(skin = id) }
                    withContext(Dispatchers.Main) { nav.home() }
                }
            }
        }
    }
}

private fun r(shop: Workshop) = shop.result

private suspend fun add(shop: Workshop, sheet: Sheet, uri: Uri, nav: Nav) {
    if (!shop.put(sheet, uri)) nav.open(Screen.Corners)
}

/** An empty file for the camera app to fill. */
private fun photoFile(app: App): Uri {
    val folder = java.io.File(app.cacheDir, "photos").apply { mkdirs() }
    // older photos are not needed once their sheets were read, except the ones whose corners may still be moved
    folder.listFiles().orEmpty().sortedByDescending { it.lastModified() }.drop(4).forEach { it.delete() }
    return FileProvider.getUriForFile(app, app.packageName + ".files", java.io.File(folder, "sheet-${System.currentTimeMillis()}.jpg"))
}

@Composable
private fun SheetSlot(sheet: Sheet, shop: Workshop, nav: Nav) {
    val app = LocalContext.current.app
    fun take(uri: Uri) = app.scope.launch(Dispatchers.Main) { add(shop, sheet, uri, nav) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) take(uri) }
    var photo by rememberSaveable { mutableStateOf<Uri?>(null) }
    val shoot = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { done -> photo?.let { if (done) take(it) } }
    val page = shop.pages[sheet]
    Heading("Sheet ${sheet.number}: ${sheet.title}" + if (sheet == Sheet.PANEL) "" else " (optional)")
    Note(sheet.hint)
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.un, vertical = 3.un), Arrangement.spacedBy(2.un)) {
        PushButton("Get template", Modifier.weight(1f)) { nav.popup = { TemplateMenu(sheet, shop, nav) } }
        PushButton(if (page != null) "Change drawing" else "Add drawing", Modifier.weight(1f)) { pick.launch(arrayOf("image/*")) }
        if (page != null) IconButton(Icons.CROSS, "Take sheet ${sheet.number} out") { shop.pages.remove(sheet); shop.changes++ }
    }
    if (sheet != Sheet.MAP) Row(Modifier.fillMaxWidth().padding(horizontal = 8.un, vertical = 1.un), Arrangement.spacedBy(2.un)) {
        PushButton("Photograph paper", Modifier.weight(1f)) {
            val uri = photoFile(app)
            photo = uri
            runCatching { shoot.launch(uri) }.onFailure { nav.note = "There is no camera app on this phone. Add the photo as a drawing instead." }
        }
        if (page?.source != null) PushButton("Move corners", Modifier.weight(1f)) { app.scope.launch(Dispatchers.Main) { if (shop.reopen(sheet)) nav.open(Screen.Corners) } }
    }
}

@Composable
private fun TemplateMenu(sheet: Sheet, shop: Workshop, nav: Nav) {
    Popup(nav::close, "Template: ${sheet.title}") {
        MenuItem("For a drawing program", "PNG ${shop.width * 4} x ${shop.height * 4}") { nav.saving = Saving.template(sheet, "4") }
        MenuItem("For pixel art", "PNG ${shop.width} x ${shop.height}") { nav.saving = Saving.template(sheet, "1") }
        if (sheet != Sheet.MAP) {
            MenuItem("For printing on A4", "PDF") { nav.saving = Saving.template(sheet, "a4") }
            MenuItem("For printing on Letter", "PDF") { nav.saving = Saving.template(sheet, "letter") }
        } else Note("The map arrives painted with the usual layout. Move and reshape the spots, but keep their exact colours: draw without smoothing.")
    }
}

@Composable
private fun FontRow(key: String, title: String, shop: Workshop) {
    val app = LocalContext.current.app
    val chosen = shop.fonts[key]
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) app.scope.launch(Dispatchers.Main) {
            val bytes = withContext(Dispatchers.IO) { runCatching { app.contentResolver.openInputStream(uri)!!.use { it.readBytes() } }.getOrNull() }
            val name = SkinStore.safeName(displayName(app, uri).lowercase())
            if (bytes == null || name == null || bytes.size > 20_000_000 || !isFont(bytes)) shop.error = "This is not a TTF or OTF font" else { shop.fonts[key] = name to bytes; shop.error = null; shop.changes++ }
        }
    }
    val size = shop.sizes[key] ?: if (key == "clock") 24f else 10f
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.un, vertical = 3.un), Arrangement.spacedBy(2.un), Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Label(title, color = LocalUi.current.onCase)
            Label(chosen?.first ?: "ready font", color = LocalUi.current.onCaseDim)
        }
        if (chosen != null) {
            PushButton("-") { shop.sizes[key] = (size - 1).coerceAtLeast(5f); shop.changes++ }
            Label(size.toInt().toString(), Modifier.width(16.un), color = LocalUi.current.onCase, align = androidx.compose.ui.text.style.TextAlign.Center)
            PushButton("+") { shop.sizes[key] = (size + 1).coerceAtMost(40f); shop.changes++ }
            IconButton(Icons.CROSS, "Use the ready font for $title") { shop.fonts.remove(key); shop.changes++ }
        } else PushButton("Choose") { pick.launch(arrayOf("font/*", "application/x-font-ttf", "application/x-font-otf", "application/vnd.ms-opentype", "application/octet-stream")) }
    }
}

fun isFont(b: ByteArray): Boolean = b.size > 100 && (b[0] == 0.toByte() && b[1] == 1.toByte() && b[2] == 0.toByte() && b[3] == 0.toByte() || String(b, 0, 4, Charsets.ISO_8859_1) in setOf("OTTO", "true", "ttcf"))
