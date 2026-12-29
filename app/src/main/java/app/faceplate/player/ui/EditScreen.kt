// SPDX-License-Identifier: GPL-3.0-or-later
package app.faceplate.player.ui

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import app.faceplate.player.App
import app.faceplate.player.app
import app.faceplate.player.skin.Area
import app.faceplate.player.skin.Edits
import app.faceplate.player.skin.Element
import app.faceplate.player.skin.FontSpec
import app.faceplate.player.skin.Kind
import app.faceplate.player.skin.Layout
import app.faceplate.player.skin.Part
import app.faceplate.player.skin.Skin
import app.faceplate.player.skin.SkinEditor
import app.faceplate.player.skin.SkinMaker
import app.faceplate.player.skin.SkinStore
import app.faceplate.player.skin.argb
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.roundToInt

/** A skin on the workbench: the original, what was changed on it so far, and how it looks now. */
class Bench(private val app: App, val id: String) {
    var editor by mutableStateOf<SkinEditor?>(null)
    var skin by mutableStateOf<Skin?>(null)
    var edits by mutableStateOf(Edits())
        private set
    var picked by mutableStateOf<String?>(null)
    var wiping by mutableStateOf(false)
    private val before = mutableStateListOf<Edits>()
    private val after = mutableStateListOf<Edits>()
    private var last: String? = null
    private var files: Map<String, ByteArray> = emptyMap()

    val builtIn: Boolean get() = app.skins.isBuiltIn(id)
    val dirty: Boolean get() = before.isNotEmpty()
    val canUndo: Boolean get() = before.isNotEmpty()
    val canRedo: Boolean get() = after.isNotEmpty()

    suspend fun open() {
        if (editor != null) return
        files = app.skins.files(id)
        skin = app.skins.load(id)
        editor = app.skins.editor(id)
    }

    /** What is where, at once, even before the picture has caught up. */
    fun layout(): Layout? = editor?.let { it.layout.copy(elements = it.layout.elements + edits.elements) }

    /** Changes with the same [kind] in a row count as one when they are taken back. */
    fun change(kind: String? = null, make: (Edits) -> Edits) {
        if (kind == null || kind != last) before += edits
        last = kind
        after.clear()
        edits = make(edits)
    }

    fun undo() { if (before.isNotEmpty()) { after += edits; edits = before.removeAt(before.lastIndex); last = null } }
    fun redo() { if (after.isNotEmpty()) { before += edits; edits = after.removeAt(after.lastIndex); last = null } }

    fun put(id: String, e: Element, kind: String? = null) = change(kind) { it.copy(elements = it.elements + (id to e)) }

    suspend fun rebuild() {
        val from = editor ?: return
        delay(40) // a slider sends many changes a second
        val now = edits
        val made = withContext(Dispatchers.Default) { from.apply(now) }
        skin = app.skins.preview(made.file, files + now.fontFiles, made.pictures)
    }

    suspend fun save(name: String, fresh: Boolean): String = withContext(Dispatchers.Default) {
        val made = editor!!.apply(edits)
        val target = if (fresh || builtIn) app.skins.newId(name) else id
        app.skins.save(target, made.file.copy(name = name, base = made.file.base.ifEmpty { if (builtIn) id else "" }), files + edits.fontFiles + made.pictures.mapValues { SkinStore.png(it.value) })
        target
    }
}

private enum class Bank(val title: String) { THINGS("Things"), COLOURS("Colours"), FONTS("Fonts") }

@Composable
fun EditScreen(id: String, deck: Deck, nav: Nav) {
    val app = LocalContext.current.app
    val bench = remember(id) { Bench(app, id) }
    var bank by remember { mutableStateOf(Bank.THINGS) }
    LaunchedEffect(bench) { runCatching { bench.open() }.onFailure { nav.back(); nav.note = "This faceplate cannot be opened" } }
    LaunchedEffect(bench.edits, bench.editor) { if (bench.dirty || bench.canRedo) bench.rebuild() }
    fun leave() {
        if (!bench.dirty) { nav.back(); return }
        nav.popup = { Confirm("Leave the workbench", "Your changes were not saved.", "Throw away", nav) { nav.back() } }
    }
    BackHandler(nav.popup == null) { leave() }
    Window("Edit faceplate", ::leave, {
        IconButton(Icons.UNDO, "Undo", enabled = bench.canUndo) { bench.undo() }
        IconButton(Icons.REDO, "Redo", enabled = bench.canRedo) { bench.redo() }
        PushButton("Save", enabled = bench.dirty) { nav.popup = { SaveMenu(bench, nav) } }
    }) {
        Choice(Bank.entries.map { it to it.title }, bank) { bank = it; bench.wiping = false }
        val skin = bench.skin
        val editor = bench.editor
        if (skin == null || editor == null) Note("Taking it apart...") else when (bank) {
            Bank.THINGS -> Things(bench, editor, skin, deck, nav)
            Bank.COLOURS -> Colours(bench, skin, deck, nav)
            Bank.FONTS -> Fonts(bench, skin, deck, nav)
        }
    }
}

@Composable
private fun SaveMenu(bench: Bench, nav: Nav) {
    val app = LocalContext.current.app
    fun save(name: String, fresh: Boolean) {
        nav.close()
        app.scope.launch {
            val saved = runCatching { bench.save(name, fresh) }.getOrNull()
            if (saved != null) { app.settings.update { it.copy(skin = saved) }; app.skinVersion.value++ }
            withContext(Dispatchers.Main) { if (saved == null) nav.note = "The faceplate could not be saved" else { nav.home(); nav.note = "Saved" } }
        }
    }
    val name = bench.editor?.file?.name.orEmpty()
    val fresh = { nav.popup = { NamePlaylist("My $name".take(60), "Save as a new faceplate", nav) { save(it, true) } } }
    Popup(nav::close, "Save") {
        if (bench.builtIn) Note("$name itself stays as it is. Your version becomes a faceplate of its own.")
        else MenuItem("Save \"$name\"") { save(name, false) }
        MenuItem("Save as a new faceplate...", onClick = fresh)
    }
}

// ------------------------------------------------------------ moving things

/** Handles, clockwise from the top left corner: which edges they pull. */
private val HANDLES = listOf(-1 to -1, 0 to -1, 1 to -1, 1 to 0, 1 to 1, 0 to 1, -1 to 1, -1 to 0)

private fun handle(a: Area, h: Pair<Int, Int>) = Offset(a.x + a.w * (h.first + 1) / 2f, a.y + a.h * (h.second + 1) / 2f)

@Composable
private fun ColumnScope.Things(bench: Bench, editor: SkinEditor, skin: Skin, deck: Deck, nav: Nav) {
    val outer = LocalUi.current
    val anim = remember { still() }
    val u = outer.u * 270 / skin.layout.width
    var live by remember { mutableStateOf<Element?>(null) }
    var spot by remember { mutableStateOf<Area?>(null) }
    var guides by remember { mutableStateOf<List<Pair<Boolean, Int>>>(emptyList()) }
    val layout = bench.layout() ?: return
    val picked = bench.picked?.takeIf { layout.elements[it]?.hidden == false }
    val now by rememberUpdatedState(layout)
    val scroll = rememberScrollState()
    val place = picked?.let { layout.onPanel(layout.elements.getValue(it)) }
    // what was dropped on the list settles beside it, and the list of all things knows what is out of sight
    LaunchedEffect(picked, place) {
        if (place == null) return@LaunchedEffect
        val margin = 8 * u
        val up = place.y * u - margin
        val down = place.bottom * u + margin - scroll.viewportSize
        if (scroll.value > up) scroll.animateScrollTo(up.roundToInt().coerceAtLeast(0)) else if (scroll.value < down) scroll.animateScrollTo(down.roundToInt())
    }
    Box(Modifier.weight(1f).fillMaxWidth().background(outer.desk).verticalScroll(scroll), Alignment.TopCenter) {
        CompositionLocalProvider(LocalUi provides remember(skin, u) { Ui(skin, u, 1f) }) {
            Column(Modifier.clearAndSetSemantics { contentDescription = "The faceplate. Use the list of all things to pick something without touching it." }) { for (p in Part.entries) PanelPart(p, deck, anim, interactive = false) }
        }
        Canvas(
            Modifier.size((skin.layout.width * u / outer.u).un, (skin.layout.panelHeight * u / outer.u).un).pointerInput(bench, editor, u) {
                val reach = 14 * density / u
                awaitEachGesture {
                    val down = awaitFirstDown()
                    val from = down.position / u
                    if (bench.wiping) {
                        down.consume()
                        fun area(to: Offset) = Area(minOf(from.x, to.x).toInt().coerceIn(0, now.width - 1), minOf(from.y, to.y).toInt().coerceIn(0, now.panelHeight - 1), abs(to.x - from.x).toInt() + 1, abs(to.y - from.y).toInt() + 1)
                        spot = area(from)
                        drag(down.id) { it.consume(); spot = area(it.position / u) }
                        spot?.takeIf { it.w > 1 && it.h > 1 }?.let { a -> bench.change { e -> e.copy(wiped = e.wiped + a) } }
                        spot = null
                        return@awaitEachGesture
                    }
                    val id = bench.picked?.takeIf { now.elements[it]?.hidden == false }
                    val e = id?.let { now.elements[it] }
                    val at = e?.let { now.onPanel(it) }
                    // a corner can be taken from outside, or from the outer third of the thing itself
                    val pull = if (at == null || !editor.canResize(id)) null else HANDLES.map { it to (handle(at, it) - from).getDistance() }.filter { (_, far) -> far <= reach && (!at.contains(from.x, from.y) || far <= minOf(at.w, at.h) / 3f) }.minByOrNull { it.second }?.first
                    if (e != null && at != null && (pull != null || at.contains(from.x, from.y))) {
                        down.consume()
                        var moved = false
                        drag(down.id) { change ->
                            change.consume()
                            moved = moved || (change.position - down.position).getDistance() > viewConfiguration.touchSlop
                            if (!moved) return@drag
                            val by = (change.position / u - from).let { it.x.roundToInt() to it.y.roundToInt() }
                            val (want, lines) = snap(at, pull, by.first, by.second, now, id)
                            guides = lines
                            live = editor.settle(id, want, e)
                        }
                        live?.let { bench.put(id, it) }
                        live = null
                        guides = emptyList()
                    } else {
                        // a tap picks what lies there, a longer way is for scrolling
                        var way = 0f
                        while (true) {
                            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: return@awaitEachGesture
                            way += change.positionChange().getDistance()
                            if (change.isConsumed) return@awaitEachGesture
                            if (!change.pressed) break
                        }
                        if (way < viewConfiguration.touchSlop) bench.picked = under(from, now, editor, reach)
                    }
                }
            },
        ) {
            val e = live ?: picked?.let { layout.elements.getValue(it) }
            if (e != null) {
                val a = layout.onPanel(e)
                val before = picked?.let { layout.onPanel(layout.elements.getValue(it)) }
                if (live != null && before != null) sprite { c -> skin.panel.draw(c, before, a.x.toFloat(), a.y.toFloat(), a.w.toFloat(), a.h.toFloat(), u, alpha = 200) }
                for ((upright, line) in guides) for (i in 0 until (if (upright) skin.layout.panelHeight else skin.layout.width) step 3) dot(if (upright) line else i, if (upright) i else line, Color(0xFF00FFFF), u)
                frame(a, u, if (picked != null && editor.canResize(picked)) HANDLES else emptyList())
            }
            spot?.let { frame(it, u, emptyList()) }
        }
    }
    Column(Modifier.fillMaxWidth().padding(6.un).heightIn(min = 76.un)) {
        if (bench.wiping) {
            Note("Drag a frame around something painted on the panel, such as a label, to wipe it off.")
            Row { PushButton("Done", Modifier.weight(1f)) { bench.wiping = false } }
        } else if (picked == null) {
            Note("Tap a thing to pick it. Then drag it, or pull it by its edges.")
            Row(horizontalArrangement = Arrangement.spacedBy(2.un)) {
                PushButton("All things", Modifier.weight(1f)) { nav.popup = { AllThings(bench, editor, nav) } }
                PushButton("Wipe a spot", Modifier.weight(1f)) { bench.wiping = true }
            }
        } else Picked(bench, editor, picked, live ?: layout.elements.getValue(picked), layout, nav)
    }
}

/** Edges of other things attract the edges of the one that is moved. */
private fun snap(at: Area, pull: Pair<Int, Int>?, dx: Int, dy: Int, layout: Layout, id: String): Pair<Area, List<Pair<Boolean, Int>>> {
    val others = layout.elements.filter { !it.value.hidden && it.key != id && it.value.type != Kind.ROLL && it.value.type != Kind.ROWS }.values.map { layout.onPanel(it) }
    val xs = others.flatMap { listOf(it.x, it.right) }
    val ys = others.flatMap { listOf(it.y, it.bottom) }
    fun nearest(v: List<Int>, to: List<Int>): Pair<Int, Int>? = v.flatMap { a -> to.map { b -> b - a to b } }.filter { abs(it.first) <= 2 }.minByOrNull { abs(it.first) }
    val lines = ArrayList<Pair<Boolean, Int>>()
    if (pull == null) {
        val a = at.moved(dx, dy)
        val sx = nearest(listOf(a.x, a.right), xs)?.also { lines += true to it.second }
        val sy = nearest(listOf(a.y, a.bottom), ys)?.also { lines += false to it.second }
        return a.moved(sx?.first ?: 0, sy?.first ?: 0) to lines
    }
    var left = at.x; var top = at.y; var right = at.right; var bottom = at.bottom
    fun edge(v: Int, to: List<Int>, upright: Boolean) = nearest(listOf(v), to)?.also { lines += upright to it.second }?.second ?: v
    if (pull.first < 0) left = minOf(edge(left + dx, xs, true), right - 1)
    if (pull.first > 0) right = maxOf(edge(right + dx, xs, true), left + 1)
    if (pull.second < 0) top = minOf(edge(top + dy, ys, false), bottom - 1)
    if (pull.second > 0) bottom = maxOf(edge(bottom + dy, ys, false), top + 1)
    return Area(left, top, right - left, bottom - top) to lines
}

private fun under(p: Offset, layout: Layout, editor: SkinEditor, reach: Float): String? {
    val here = layout.elements.filter { !it.value.hidden && editor.canMove(it.key) }.mapValues { layout.onPanel(it.value) }
    return here.filter { it.value.contains(p.x, p.y) }.minByOrNull { it.value.w * it.value.h }?.key
        ?: here.minByOrNull { it.value.distance(p.x, p.y) }?.takeIf { it.value.distance(p.x, p.y) < reach / 2 }?.key
}

private fun DrawScope.dot(x: Int, y: Int, c: Color, u: Float) = drawRect(c, Offset(x * u, y * u), Size(u, u))

/** The dashed frame and the eight handles of every form designer of the time. */
private fun DrawScope.frame(a: Area, u: Float, handles: List<Pair<Int, Int>>) {
    for (x in a.x until a.right) for (y in listOf(a.y, a.bottom - 1)) dot(x, y, if ((x + y) / 2 % 2 == 0) Color.White else Color.Black, u)
    for (y in a.y until a.bottom) for (x in listOf(a.x, a.right - 1)) dot(x, y, if ((x + y) / 2 % 2 == 0) Color.White else Color.Black, u)
    for (h in handles) {
        val at = handle(a, h)
        val x = at.x.roundToInt() - 3 + if (h.first < 0) -1 else if (h.first > 0) 1 else 0
        val y = at.y.roundToInt() - 3 + if (h.second < 0) -1 else if (h.second > 0) 1 else 0
        drawRect(Color.White, Offset(x * u, y * u), Size(6 * u, 6 * u))
        drawRect(Color(0xFF000080), Offset((x + 1) * u, (y + 1) * u), Size(4 * u, 4 * u))
    }
}

@Composable
private fun Picked(bench: Bench, editor: SkinEditor, id: String, e: Element, layout: Layout, nav: Nav) {
    val app = LocalContext.current.app
    val ui = LocalUi.current
    val a = layout.onPanel(e)
    fun to(area: Area) = bench.put(id, editor.settle(id, area, e), "nudge $id")
    val picture = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) app.scope.launch {
            val r = runCatching { app.contentResolver.openInputStream(uri)?.use { it.readBytes() }?.let(SkinStore::decode) }.getOrNull()
            withContext(Dispatchers.Main) { if (r == null) nav.note = "This is not a picture that can be read" else bench.change { it.copy(art = it.art + (id to r)) } }
        }
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = 4.un, vertical = 2.un)) {
        Label(e.name, Modifier.weight(1f), color = ui.onCase)
        Label("${e.x}, ${e.y}   ${e.w} x ${e.h}", color = ui.onCaseDim)
    }
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(2.un)) {
        IconButton(Icons.BACK, "Move left", Modifier.weight(1f)) { to(a.moved(-1, 0)) }
        IconButton(Icons.RIGHT, "Move right", Modifier.weight(1f)) { to(a.moved(1, 0)) }
        IconButton(Icons.UP, "Move up", Modifier.weight(1f)) { to(a.moved(0, -1)) }
        IconButton(Icons.DOWN, "Move down", Modifier.weight(1f)) { to(a.moved(0, 1)) }
        if (editor.canResize(id)) {
            PushButton("W-", Modifier.weight(1f)) { to(a.copy(w = a.w - 1)) }
            PushButton("W+", Modifier.weight(1f)) { to(a.copy(w = a.w + 1)) }
            PushButton("H-", Modifier.weight(1f)) { to(a.copy(h = a.h - 1)) }
            PushButton("H+", Modifier.weight(1f)) { to(a.copy(h = a.h + 1)) }
        }
    }
    Row(Modifier.fillMaxWidth().padding(top = 2.un), Arrangement.spacedBy(2.un)) {
        PushButton("Hide", Modifier.weight(1f)) {
            if (id == "menu") nav.note = "The menu button stays: everything you hide can still be found there" else { bench.put(id, e.copy(hidden = true)); bench.picked = null }
        }
        if (e.type in PAINTED) PushButton("Own picture", Modifier.weight(1.6f)) { picture.launch(arrayOf("image/*")) }
        PushButton("As it was", Modifier.weight(1.4f), enabled = id in bench.edits.elements || id in bench.edits.art) { bench.change { it.copy(elements = it.elements - id, art = it.art - id) } }
        PushButton("OK", Modifier.weight(1f)) { bench.picked = null }
    }
}

private val PAINTED = setOf(Kind.BUTTON, Kind.TOGGLE, Kind.LAMP, Kind.SLIDER, Kind.COVER)

@Composable
private fun AllThings(bench: Bench, editor: SkinEditor, nav: Nav) {
    val layout = bench.layout() ?: return
    Popup(nav::close, "All things") {
        Note("A mark means that it is on the panel. Tap one to pick it; a hidden one comes back.")
        for ((id, e) in layout.elements) if (editor.canMove(id)) MenuItem(e.name, if (e.hidden) "hidden" else "", checked = !e.hidden) {
            nav.close()
            if (e.hidden) bench.put(id, e.copy(hidden = false))
            bench.picked = id
        }
    }
}

// ------------------------------------------------------------ colours

private val COLOURS = listOf(
    "display" to "Text on the display", "text" to "Text in lists", "dim" to "Faint text", "playing" to "The track that plays", "selection" to "Behind a chosen line",
    "accent" to "Lamps and lights", "low" to "Meters, low", "mid" to "Meters, middle", "high" to "Meters, high",
)

@Composable
private fun ColumnScope.Colours(bench: Bench, skin: Skin, deck: Deck, nav: Nav) {
    val e = bench.edits
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
        Box(Modifier.fillMaxWidth().padding(top = 6.un), Alignment.Center) { SkinPreview(skin, deck, 200, parts = listOf(Part.PLAYER, Part.EQ)) }
        Heading("The whole faceplate")
        Slide("Hue", e.hue + 180, 360, "${e.hue} degrees") { v -> bench.change("hue") { it.copy(hue = v - 180) } }
        Slide("Colour", e.saturation, 200, "${e.saturation} %") { v -> bench.change("saturation") { it.copy(saturation = v) } }
        Slide("Light", e.light + 60, 120, "${e.light} %") { v -> bench.change("light") { it.copy(light = v - 60) } }
        Heading("One by one")
        val named = skin.colors.named()
        for ((id, name) in COLOURS) {
            val c = named.getValue(id)
            Row(Modifier.fillMaxWidth().padding(horizontal = 10.un, vertical = 2.un), Arrangement.spacedBy(6.un), Alignment.CenterVertically) {
                Swatch(c)
                Label(name, Modifier.weight(1f), color = LocalUi.current.onCase)
                PushButton("Change") { nav.popup = { Palette(name, c, nav) { v -> bench.change { it.copy(colors = it.colors + (id to v)) } } } }
            }
        }
        Note("Text that could not be read on its background is made a little lighter or darker by itself.", Modifier.padding(bottom = 8.un))
    }
}

@Composable
private fun Slide(name: String, value: Int, top: Int, say: String, onChange: (Int) -> Unit) = Row(Modifier.fillMaxWidth().padding(horizontal = 10.un), Arrangement.spacedBy(6.un), Alignment.CenterVertically) {
    Label(name, Modifier.width(38.un), color = LocalUi.current.onCase)
    Fader(value / top.toFloat(), name, Modifier.weight(1f), say) { v ->
        val steps = (v * top).roundToInt()
        // the middle is hard to hit with a finger
        onChange(if (abs(steps - top / 2) <= top / 60) top / 2 else steps)
    }
    Label(say.substringBefore(' '), Modifier.width(26.un), color = LocalUi.current.onCaseDim)
}

@Composable
private fun Swatch(c: Int, modifier: Modifier = Modifier) = Box(modifier.size(26.un, 20.un).plate(SkinMaker.WELL).padding(2.un).background(Color(c)))

/** The 216 colours that looked the same on every screen, and three sliders for the rest. */
@Composable
fun Palette(name: String, start: Int, nav: Nav, onPick: (Int) -> Unit) {
    var c by remember { mutableStateOf(start) }
    val ui = LocalUi.current
    Popup(nav::close, name, { PushButton("Cancel", onClick = nav::close); PushButton("OK") { nav.close(); onPick(c) } }) {
        Box(Modifier.fillMaxWidth().padding(top = 8.un), Alignment.Center) {
            Canvas(
                Modifier.size(216.un, 132.un).clearAndSetSemantics { contentDescription = "216 colours to touch. The three sliders below do the same." }.pointerInput(ui) {
                    fun at(p: Offset) = ((p.x / size.width * 18).toInt().coerceIn(0, 17) to (p.y / size.height * 12).toInt().coerceIn(0, 11)).let { (x, y) -> safe(x, y) }
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        down.consume()
                        c = at(down.position)
                        drag(down.id) { it.consume(); c = at(it.position) }
                    }
                },
            ) {
                drawRect(Color.Black)
                for (y in 0 until 12) for (x in 0 until 18) {
                    val v = safe(x, y)
                    if (v == c) drawRect(Color.White, Offset(x * 12 * ui.u, y * 11 * ui.u), Size(12 * ui.u, 11 * ui.u))
                    drawRect(Color(v), Offset((x * 12 + 1) * ui.u, (y * 11 + 1) * ui.u), Size(10 * ui.u, 9 * ui.u))
                }
            }
        }
        for ((title, shift) in listOf("Red" to 16, "Green" to 8, "Blue" to 0)) {
            val v = c shr shift and 255
            Row(Modifier.fillMaxWidth().padding(horizontal = 10.un), Arrangement.spacedBy(6.un), Alignment.CenterVertically) {
                Label(title, Modifier.width(32.un), color = ui.onCase)
                Fader(v / 255f, title, Modifier.weight(1f), "$v") { f -> c = c and (255 shl shift).inv() or ((f * 255).roundToInt() shl shift) }
                Label("$v", Modifier.width(20.un), color = ui.onCaseDim)
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 10.un, vertical = 4.un), Arrangement.spacedBy(6.un), Alignment.CenterVertically) {
            Swatch(start)
            Swatch(c)
            Label("#%06X".format(c and 0xFFFFFF), color = ui.onCase)
        }
    }
}

private fun safe(x: Int, y: Int) = (y / 6 * 3 + x / 6).let { r -> argb(255, r * 51, x % 6 * 51, y % 6 * 51) }

// ------------------------------------------------------------ fonts

/** The fonts that come with the app, with the size they are sharp in. */
val READY_FONTS = listOf(
    Triple("Silkscreen", "silkscreen.ttf", 8f), Triple("Narrow", "ostry-waski-11.ttf", 11f), Triple("Narrow bold", "ostry-waski-11-b.ttf", 11f), Triple("Narrow, large", "ostry-waski-13.ttf", 13f),
    Triple("Sans, small", "ostry-sans-10.ttf", 10f), Triple("Sans", "ostry-sans-11.ttf", 11f), Triple("Grotesque", "ostry-gro-11.ttf", 11f), Triple("Handwriting", "ballpoint.ttf", 12f),
)

@Composable
private fun ColumnScope.Fonts(bench: Bench, skin: Skin, deck: Deck, nav: Nav) {
    val app = LocalContext.current.app
    var key by remember { mutableStateOf("display") }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) app.scope.launch {
            val bytes = runCatching { app.contentResolver.openInputStream(uri)?.use { it.readBytes() } }.getOrNull()
            val name = SkinStore.safeName(displayName(app, uri).lowercase())
            withContext(Dispatchers.Main) {
                if (bytes == null || name == null || bytes.size > 20_000_000 || !isFont(bytes)) nav.note = "This is not a TTF or OTF font"
                else bench.change { it.copy(fonts = it.fonts + (key to FontSpec(file = name, size = if (key == "clock") 24f else 10f)), fontFiles = it.fontFiles + (name to bytes)) }
            }
        }
    }
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
        Box(Modifier.fillMaxWidth().padding(top = 6.un), Alignment.Center) { SkinPreview(skin, deck, 250, parts = listOf(Part.PLAYER)) }
        for ((id, title) in listOf("display" to "Song title", "small" to "Small letters on the display", "clock" to "Clock", "list" to "Playlist and windows")) {
            val spec = bench.edits.fonts[id] ?: skin.file.fonts[id]
            val ready = READY_FONTS.firstOrNull { it.second == spec?.file }
            val step = ready?.third?.takeIf { ready.second != "ballpoint.ttf" } ?: 1f
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.un, vertical = 4.un), Arrangement.spacedBy(2.un), Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Label(title, color = LocalUi.current.onCase)
                    Label(if (spec?.glyphs != null) "painted letters" else ready?.first ?: spec?.file ?: "the usual one", color = LocalUi.current.onCaseDim)
                }
                if (spec?.file != null && spec.glyphs == null) {
                    fun size(by: Float) = bench.change("size $id") { it.copy(fonts = it.fonts + (id to spec.copy(size = (spec.size + by).coerceIn(maxOf(5f, step), 48f)))) }
                    PushButton("-") { size(-step) }
                    PushButton("+") { size(step) }
                }
                PushButton("Choose") {
                    key = id
                    nav.popup = {
                        Popup(nav::close, title) {
                            MenuItem("From a file, TTF or OTF...") { nav.close(); pick.launch(arrayOf("font/*", "application/x-font-ttf", "application/x-font-otf", "application/vnd.ms-opentype", "application/octet-stream")) }
                            if (id in bench.edits.fonts) MenuItem("As it was") { nav.close(); bench.change { it.copy(fonts = it.fonts - id) } }
                            Divider()
                            for ((name, file, own) in READY_FONTS) MenuItem(name, checked = spec?.file == file) { nav.close(); bench.change { it.copy(fonts = it.fonts + (id to FontSpec(file = file, size = if (id == "clock") own * 2 else own))) } }
                        }
                    }
                }
            }
        }
        Note("Letters that a font does not have are taken from the phone's own font.", Modifier.padding(bottom = 8.un))
    }
}
