// SPDX-License-Identifier: GPL-3.0-or-later
package app.faceplate.player.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.faceplate.player.skin.Area
import app.faceplate.player.skin.OutlineFont
import app.faceplate.player.skin.Skin
import app.faceplate.player.skin.SkinMaker
import app.faceplate.player.skin.Sprite
import app.faceplate.player.skin.contrast
import app.faceplate.player.skin.mix
import app.faceplate.player.skin.opaque
import app.faceplate.player.skin.readable
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

/** The skin together with the size of its pixels on this screen. */
@Immutable
class Ui(val skin: Skin, val u: Float, val zoom: Float) {
    val case = Color(skin.colors.case)
    val list = Color(skin.colors.list)
    val text = Color(skin.colors.text)
    val dim = Color(skin.colors.dim)
    val playing = Color(skin.colors.playing)
    val selection = Color(skin.colors.selection)
    val onSelection = Color(readable(skin.colors.text, skin.colors.selection))
    /** For text that stands on the case itself. */
    private val caseInk = readable(if (contrast(-1, skin.colors.case) > contrast(opaque(0), skin.colors.case)) mix(-1, skin.colors.case, .1f) else opaque(0), skin.colors.case)
    val onCase = Color(caseInk)
    val onBar = Color(if (contrast(caseInk, skin.bar) >= 3) caseInk else if (contrast(-1, skin.bar) > contrast(opaque(0), skin.bar)) -1 else opaque(0))
    val onCaseDim = Color(readable(mix(caseInk, skin.colors.case, .3f), skin.colors.case))
    val buttonText = Color(readable(skin.colors.buttonText, skin.colors.button))
    val desk = Color(mix(skin.colors.case, opaque(0), .72f))
}

val LocalUi = staticCompositionLocalOf<Ui> { error("No skin") }

/** A length in units of the skin. */
val Number.un: Dp @Composable get() = with(LocalDensity.current) { (this@un.toFloat() * LocalUi.current.u).toDp() }

fun DrawScope.sprite(block: (android.graphics.Canvas) -> Unit) = drawIntoCanvas { block(it.nativeCanvas) }

/** Stretches the middle of a plate and keeps its edges, all in whole pixels of the skin. */
fun DrawScope.nine(s: Sprite, src: Area, u: Float, border: Int = 4) = sprite { c ->
    val w = size.width / u
    val h = size.height / u
    val b = border.toFloat()
    val xs = listOf(Triple(src.x, border, 0f to b), Triple(src.x + border, src.w - 2 * border, b to w - 2 * b), Triple(src.right - border, border, w - b to b))
    val ys = listOf(Triple(src.y, border, 0f to b), Triple(src.y + border, src.h - 2 * border, b to h - 2 * b), Triple(src.bottom - border, border, h - b to b))
    for ((sy, sh, dy) in ys) for ((sx, sw, dx) in xs) if (dx.second > 0 && dy.second > 0) s.draw(c, Area(sx, sy, sw, sh), dx.first, dy.first, dx.second, dy.second, u)
}

fun Modifier.plate(src: Area, border: Int = 4): Modifier = composed {
    val ui = LocalUi.current
    drawBehind { nine(ui.skin.window, src, ui.u, border) }
}

fun Modifier.plateWell(): Modifier = plate(SkinMaker.WELL)

/** The case of the player as a background: one strip, repeated downwards and stretched sideways. */
fun Modifier.case(): Modifier = composed {
    val ui = LocalUi.current
    clipToBounds().drawBehind { caseGround(ui) }
}

fun DrawScope.caseGround(ui: Ui) {
    drawRect(ui.case)
    sprite { c ->
        val s = SkinMaker.BODY
        var y = 0f
        while (y * ui.u < size.height) {
            val w = size.width / ui.u
            ui.skin.window.draw(c, s.copy(w = 2), 0f, y, 2f, s.h.toFloat(), ui.u)
            ui.skin.window.draw(c, Area(s.x + 2, s.y, s.w - 4, s.h), 2f, y, w - 4, s.h.toFloat(), ui.u)
            ui.skin.window.draw(c, Area(s.right - 2, s.y, 2, s.h), w - 2, y, 2f, s.h.toFloat(), ui.u)
            y += s.h
        }
    }
}

enum class Face { LIST, SMALL }

@Composable
fun style(face: Face = Face.LIST, color: Color = LocalUi.current.text, size: Float = 1f, align: TextAlign = TextAlign.Start): TextStyle {
    val ui = LocalUi.current
    val font: OutlineFont = if (face == Face.LIST) ui.skin.listFace else ui.skin.smallFace
    val px = (font.size * size * ui.u * ui.zoom)
    return with(LocalDensity.current) {
        TextStyle(
            color = color, fontFamily = remember(font) { FontFamily(font.typeface) }, fontSize = px.toSp(), lineHeight = (px * 1.3f).roundToInt().toFloat().toSp(),
            textAlign = align, platformStyle = PlatformTextStyle(includeFontPadding = false),
        )
    }
}

@Composable
fun Label(text: String, modifier: Modifier = Modifier, face: Face = Face.LIST, color: Color = LocalUi.current.text, lines: Int = 1, size: Float = 1f, align: TextAlign = TextAlign.Start) {
    BasicText(text, modifier, style(face, color, size, align), overflow = TextOverflow.Ellipsis, maxLines = lines, softWrap = lines > 1)
}

/** Reacts at once, without ripples: pressed is pressed. Keyboard focus is a dotted line, as it was then. */
@Composable
fun Modifier.tap(source: MutableInteractionSource, role: Role? = Role.Button, enabled: Boolean = true, label: String? = null, onClick: () -> Unit): Modifier {
    val ui = LocalUi.current
    val focused by source.collectIsFocusedAsState()
    return this.clickable(source, null, enabled, label, role, onClick).drawWithContent {
        drawContent()
        if (focused) dots(ui.onCase, ui.u)
    }
}

fun DrawScope.dots(color: Color, u: Float, inset: Float = 2f) {
    val a = inset * u
    var x = a
    while (x < size.width - a) {
        drawRect(color, Offset(x, a), Size(u, u))
        drawRect(color, Offset(x, size.height - a - u), Size(u, u))
        x += 2 * u
    }
    var y = a
    while (y < size.height - a) {
        drawRect(color, Offset(a, y), Size(u, u))
        drawRect(color, Offset(size.width - a - u, y), Size(u, u))
        y += 2 * u
    }
}

@Composable
fun PushButton(text: String, modifier: Modifier = Modifier, down: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    val ui = LocalUi.current
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val sunk = pressed || down
    Box(
        modifier.heightIn(min = 24.un).tap(source, enabled = enabled, onClick = onClick).semantics { if (down) selected = true }.plate(if (sunk) SkinMaker.BUTTON_DOWN else SkinMaker.BUTTON),
        contentAlignment = Alignment.Center,
    ) {
        val shift = if (sunk) 1 else 0
        Label(text.uppercase(), Modifier.padding(start = (7 + shift).un, top = (4 + 2 * shift).un, end = (7 - shift).un, bottom = 4.un), Face.SMALL, if (enabled) ui.buttonText else ui.buttonText.copy(alpha = .45f), align = TextAlign.Center)
    }
}

/** A small pixel drawing on a button. */
@Composable
fun IconButton(art: String, name: String, modifier: Modifier = Modifier, down: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    val ui = LocalUi.current
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val sunk = pressed || down
    Box(
        modifier.size(28.un, 24.un).tap(source, enabled = enabled, onClick = onClick).semantics { contentDescription = name; if (down) selected = true }
            .plate(if (sunk) SkinMaker.BUTTON_DOWN else SkinMaker.BUTTON)
            .drawBehind { icon(art, if (enabled) ui.buttonText else ui.buttonText.copy(alpha = .45f), ui.u, if (sunk) 1 else 0) },
    )
}

fun DrawScope.icon(art: String, color: Color, u: Float, shift: Int = 0) {
    val rows = art.split('/')
    val w = rows.maxOf { it.length }
    val left = ((size.width / u - w) / 2).roundToInt() + shift
    val top = ((size.height / u - rows.size) / 2).roundToInt() + shift
    rows.forEachIndexed { y, row -> row.forEachIndexed { x, c -> if (c == '#') pixel(color, left + x, top + y, u) } }
}

/** Neighbouring pixels meet exactly, at every scale. */
private fun DrawScope.pixel(color: Color, x: Int, y: Int, u: Float) {
    val l = (x * u).roundToInt().toFloat()
    val t = (y * u).roundToInt().toFloat()
    drawRect(color, Offset(l, t), Size(((x + 1) * u).roundToInt() - l, ((y + 1) * u).roundToInt() - t))
}

object Icons {
    const val BACK = "...#..../..##..../.#######/########/.#######/..##..../...#...."
    const val MORE = "##/##/../##/##/../##/##"
    const val UP = "...#.../..###../.#####./#######/..###../..###../..###.."
    const val PLUS = "..##../..##../######/######/..##../..##.."
    const val CROSS = "##...##/###.###/.#####./..###../.#####./###.###/##...##"
    const val SEARCH = ".####.../#....#../#....#../#....#../.####.../....###./.....###/......##"
    const val PLAY = "#....../###..../#####../#######/#####../###..../#......"
    const val PAUSE = "##..##/##..##/##..##/##..##/##..##/##..##/##..##"
    const val PREVIOUS = "##...#/##..##/##.###/######/##.###/##..##/##...#"
    const val CHECK = "......#/.....##/#...##./##.##../.###.../..#...."
    const val UNDO = "..#...../.##...../######../.##...#./..#....#/.......#/......#./..####.."
    val RIGHT = mirrored(BACK)
    val REDO = mirrored(UNDO)
    val NEXT = mirrored(PREVIOUS)
    val DOWN = UP.split('/').reversed().joinToString("/")
    private fun mirrored(art: String) = art.split('/').joinToString("/") { it.reversed() }
}

// ------------------------------------------------------------ windows

@Composable
fun Desk(content: @Composable BoxScope.() -> Unit) = Box(Modifier.fillMaxSize().background(LocalUi.current.desk).windowInsetsPadding(WindowInsets.safeDrawing.union(WindowInsets.ime)), content = content)

@Composable
fun TitleBar(title: String, onBack: (() -> Unit)?, actions: @Composable RowScope.() -> Unit = {}) {
    val ui = LocalUi.current
    Row(
        Modifier.fillMaxWidth().height(30.un).drawBehind {
            val s = SkinMaker.TITLE
            nine(ui.skin.window, s, ui.u, 6)
        }.padding(horizontal = 3.un),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) IconButton(Icons.BACK, "Back", onClick = onBack)
        Label(title.uppercase(), Modifier.weight(1f).padding(horizontal = 6.un).semantics { heading() }, Face.SMALL, ui.onBar)
        actions()
    }
}

/** A whole-screen window. */
@Composable
fun Window(title: String, onBack: () -> Unit, actions: @Composable RowScope.() -> Unit = {}, content: @Composable ColumnScope.() -> Unit) = Desk {
    Column(Modifier.fillMaxSize().widthIn(max = 720.dp).align(Alignment.TopCenter).case()) {
        TitleBar(title, onBack, actions)
        content()
    }
}

/** A smaller window over the current one. */
@Composable
fun Popup(onClose: () -> Unit, title: String? = null, buttons: (@Composable RowScope.() -> Unit)? = null, scroll: Boolean = true, content: @Composable ColumnScope.() -> Unit) {
    Box(
        Modifier.fillMaxSize().background(Color(0x99000000)).pointerInput(onClose) { awaitEachGesture { awaitFirstDown().consume(); onClose() } }
            .windowInsetsPadding(WindowInsets.safeDrawing.union(WindowInsets.ime)).padding(10.un),
        contentAlignment = Alignment.Center,
    ) {
        Column(Modifier.widthIn(max = 440.dp).fillMaxWidth().pointerInput(Unit) { awaitEachGesture { awaitFirstDown(requireUnconsumed = false).consume() } }.case().frame()) {
            if (title != null) TitleBar(title, null) { IconButton(Icons.CROSS, "Close", onClick = onClose) }
            Column(Modifier.weight(1f, fill = false).then(if (scroll) Modifier.verticalScroll(rememberScrollState()) else Modifier).padding(horizontal = 2.un), content = content)
            if (buttons != null) Row(Modifier.fillMaxWidth().padding(8.un), Arrangement.spacedBy(6.un, Alignment.End), content = buttons)
        }
    }
}

/** One dark line around, a light one inside at the top and left. */
fun Modifier.frame(): Modifier = composed {
    val ui = LocalUi.current
    drawWithContent {
        drawContent()
        outline(ui)
    }
}

fun DrawScope.outline(ui: Ui) {
    val u = ui.u.roundToInt().coerceAtLeast(1).toFloat()
    val dark = Color(mix(ui.skin.colors.case, opaque(0), .8f))
    drawRect(dark, Offset.Zero, Size(size.width, u))
    drawRect(dark, Offset(0f, size.height - u), Size(size.width, u))
    drawRect(dark, Offset.Zero, Size(u, size.height))
    drawRect(dark, Offset(size.width - u, 0f), Size(u, size.height))
}

@Composable
fun MenuItem(text: String, detail: String = "", checked: Boolean? = null, enabled: Boolean = true, onClick: () -> Unit) {
    val ui = LocalUi.current
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val color = if (pressed) ui.onSelection else ui.onCase
    Row(
        Modifier.fillMaxWidth().heightIn(min = 26.un).tap(source, enabled = enabled, onClick = onClick).background(if (pressed) ui.selection else Color.Transparent)
            .semantics { if (checked != null) toggleableState = ToggleableState(checked) }.padding(horizontal = 6.un),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(14.un)) { if (checked == true) Box(Modifier.fillMaxSize().drawBehind { icon(Icons.CHECK, color, ui.u) }) }
        Label(text, Modifier.weight(1f).padding(start = 4.un), color = if (enabled) color else color.copy(alpha = .45f), lines = 2)
        if (detail.isNotEmpty()) Label(detail, Modifier.padding(start = 6.un), color = if (pressed) color else ui.onCaseDim)
    }
}

/** An engraved line between groups. */
@Composable
fun Divider() {
    val ui = LocalUi.current
    Box(Modifier.fillMaxWidth().padding(horizontal = 6.un, vertical = 3.un).height(2.un).drawBehind {
        drawRect(Color(mix(ui.skin.colors.case, opaque(0), .55f)), size = Size(size.width, ui.u))
        drawRect(Color(mix(ui.skin.colors.case, -1, .25f)), Offset(0f, ui.u), Size(size.width, ui.u))
    })
}

@Composable
fun Heading(text: String) {
    Label(text.uppercase(), Modifier.fillMaxWidth().padding(start = 10.un, top = 12.un, end = 10.un, bottom = 3.un).semantics { heading() }, Face.SMALL, LocalUi.current.onCaseDim)
}

/** Running text on the case. */
@Composable
fun Note(text: String, modifier: Modifier = Modifier) = Label(text, modifier.fillMaxWidth().padding(horizontal = 10.un, vertical = 4.un), color = LocalUi.current.onCase, lines = 40)

/** A line with a lamp that can be switched on and off. */
@Composable
fun Switch(text: String, on: Boolean, detail: String = "", onChange: (Boolean) -> Unit) {
    val ui = LocalUi.current
    val source = remember { MutableInteractionSource() }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 30.un).tap(source, Role.Switch) { onChange(!on) }.semantics { toggleableState = ToggleableState(on) }.padding(horizontal = 10.un, vertical = 4.un),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(12.un).drawBehind { sprite { ui.skin.window.draw(it, if (on) SkinMaker.LAMP_ON else SkinMaker.LAMP, 0, 0, ui.u) } })
        Column(Modifier.weight(1f).padding(start = 8.un)) {
            Label(text, color = ui.onCase, lines = 3)
            if (detail.isNotEmpty()) Label(detail, color = ui.onCaseDim, lines = 6)
        }
    }
}

/** A line that opens something. */
@Composable
fun Entry(text: String, detail: String = "", onClick: () -> Unit) {
    val ui = LocalUi.current
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    Column(Modifier.fillMaxWidth().heightIn(min = 30.un).tap(source, onClick = onClick).background(if (pressed) ui.selection else Color.Transparent).padding(horizontal = 10.un, vertical = 5.un), Arrangement.Center) {
        Label(text, color = if (pressed) ui.onSelection else ui.onCase, lines = 3)
        if (detail.isNotEmpty()) Label(detail, color = if (pressed) ui.onSelection else ui.onCaseDim, lines = 8)
    }
}

@Composable
fun <T> Choice(options: List<Pair<T, String>>, value: T, modifier: Modifier = Modifier, onChange: (T) -> Unit) {
    Row(modifier.fillMaxWidth().padding(horizontal = 10.un, vertical = 3.un), Arrangement.spacedBy(2.un)) {
        for ((key, name) in options) PushButton(name, Modifier.weight(1f), down = key == value) { onChange(key) }
    }
}

@Composable
fun Fader(value: Float, name: String, modifier: Modifier = Modifier, say: String = "${(value * 100).roundToInt()} %", onDone: () -> Unit = {}, onChange: (Float) -> Unit) {
    val ui = LocalUi.current
    val change by rememberUpdatedState(onChange)
    val done by rememberUpdatedState(onDone)
    val knob = ui.skin.layout.knobs.getValue("volume")
    Box(
        modifier.height(28.un).semantics {
            contentDescription = name
            stateDescription = say
            progressBarRangeInfo = ProgressBarRangeInfo(value, 0f..1f)
            setProgress { change(it.coerceIn(0f, 1f)); done(); true }
        }.pointerInput(ui) {
            awaitEachGesture {
                val down = awaitFirstDown()
                fun at(x: Float) = ((x / ui.u - knob.w / 2f) / (size.width / ui.u - knob.w)).coerceIn(0f, 1f)
                down.consume()
                change(at(down.position.x))
                drag(down.id) { it.consume(); change(at(it.position.x)) }
                done()
            }
        }.drawBehind {
            val w = size.width / ui.u
            val mid = ((size.height / ui.u) / 2).roundToInt()
            val x = ((w - knob.w) * value).roundToInt()
            sprite { c ->
                for ((src, from, to) in listOf(Triple(SkinMaker.GROOVE_FULL, 0f, x + knob.w / 2f), Triple(SkinMaker.GROOVE, x + knob.w / 2f, w))) {
                    c.save()
                    c.clipRect(from * ui.u, 0f, to * ui.u, size.height)
                    ui.skin.window.draw(c, src.copy(w = 3), 0f, mid - 4f, 3f, 9f, ui.u)
                    ui.skin.window.draw(c, Area(src.x + 3, src.y, src.w - 6, src.h), 3f, mid - 4f, w - 6, 9f, ui.u)
                    ui.skin.window.draw(c, Area(src.right - 3, src.y, 3, src.h), w - 3, mid - 4f, 3f, 9f, ui.u)
                    c.restore()
                }
                ui.skin.strip.draw(c, knob, x, mid - knob.h / 2, ui.u)
            }
        },
    )
}

/** Where something can be typed. */
@Composable
fun Field(value: String, name: String, modifier: Modifier = Modifier, lines: Int = 1, number: Boolean = false, hint: String = "", focus: Boolean = false, onDone: (() -> Unit)? = null, onChange: (String) -> Unit) {
    val ui = LocalUi.current
    val requester = remember { FocusRequester() }
    if (focus) LaunchedEffect(Unit) { requester.requestFocus() }
    // a name that is offered is there to be typed over
    var typed by remember { mutableStateOf(TextFieldValue(value, if (focus) TextRange(0, value.length) else TextRange(value.length))) }
    CompositionLocalProvider(LocalTextSelectionColors provides TextSelectionColors(ui.playing, ui.selection)) {
        BasicTextField(
            if (typed.text == value) typed else typed.copy(text = value), { typed = it; if (it.text != value) onChange(it.text) },
            modifier.focusRequester(requester).heightIn(min = 24.un).semantics { contentDescription = name }.plate(SkinMaker.WELL).padding(horizontal = 6.un, vertical = 5.un),
            textStyle = style(), cursorBrush = SolidColor(ui.playing), singleLine = lines == 1, maxLines = lines,
            keyboardOptions = KeyboardOptions(keyboardType = if (number) KeyboardType.Number else KeyboardType.Text, imeAction = if (lines > 1) ImeAction.Default else ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = onDone?.let { { it() } }),
            decorationBox = { inner -> Box { if (value.isEmpty() && hint.isNotEmpty()) Label(hint, color = ui.dim); inner() } },
        )
    }
}

// ------------------------------------------------------------ lists

/** A sunken list with a scroll bar that can be dragged. */
@Composable
fun Listing(modifier: Modifier = Modifier, state: LazyListState = rememberLazyListState(), empty: String? = null, content: LazyListScope.() -> Unit) {
    Row(modifier.padding(horizontal = 6.un).plate(SkinMaker.WELL).padding(1.un)) {
        if (empty != null) Box(Modifier.weight(1f)) { Empty(empty) } else LazyColumn(Modifier.weight(1f).fillMaxHeight(), state, content = content)
        ScrollBar(state, Modifier.fillMaxHeight())
    }
}

@Composable
fun ScrollBar(state: LazyListState, modifier: Modifier = Modifier) {
    val ui = LocalUi.current
    val scope = rememberCoroutineScope()
    fun shown() = state.layoutInfo.visibleItemsInfo.size.coerceAtLeast(1)
    fun total() = state.layoutInfo.totalItemsCount
    Box(
        modifier.width(12.un).pointerInput(ui) {
            awaitEachGesture {
                val down = awaitFirstDown()
                fun go(y: Float) {
                    val length = maxOf(size.height * shown() / maxOf(1, total()).toFloat(), 24 * ui.u)
                    val t = ((y - length / 2) / (size.height - length)).coerceIn(0f, 1f)
                    scope.launch { state.scrollToItem((t * (total() - shown())).roundToInt().coerceAtLeast(0)) }
                }
                down.consume()
                go(down.position.y)
                drag(down.id) { it.consume(); go(it.position.y) }
            }
        }.drawBehind {
            if (total() <= shown()) return@drawBehind
            drawRect(Color(mix(ui.skin.colors.list, ui.skin.colors.case, .5f)))
            val h = size.height / ui.u
            val length = maxOf(h * shown() / total(), 24f)
            val first = state.layoutInfo.visibleItemsInfo.firstOrNull() ?: return@drawBehind
            val at = first.index + (-first.offset).coerceAtLeast(0) / first.size.coerceAtLeast(1).toFloat()
            val y = ((h - length) * (at / (total() - shown())).coerceIn(0f, 1f)).roundToInt().toFloat()
            sprite { c ->
                val s = SkinMaker.THUMB
                ui.skin.window.draw(c, s.copy(h = 4), 1f, y, 10f, 4f, ui.u)
                ui.skin.window.draw(c, Area(s.x, s.y + 4, s.w, s.h - 8), 1f, y + 4, 10f, length - 8, ui.u)
                ui.skin.window.draw(c, Area(s.x, s.bottom - 4, s.w, 4), 1f, y + length - 4, 10f, 4f, ui.u)
            }
        },
    )
}

/** A line of a list: a title, something on the right, a smaller line below. */
@Composable
fun Line(title: String, detail: String = "", right: String = "", color: Color = LocalUi.current.text, chosen: Boolean = false, onLong: (() -> Unit)? = null, more: (() -> Unit)? = null, onClick: () -> Unit) {
    val ui = LocalUi.current
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val lit = pressed || chosen
    Row(Modifier.fillMaxWidth().background(if (lit) ui.selection else Color.Transparent), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.weight(1f).heightIn(min = 30.un).longTap(source, onLong, onClick).semantics { if (chosen) selected = true }.padding(horizontal = 6.un, vertical = 3.un),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Label(title, color = if (lit) ui.onSelection else color)
                if (detail.isNotEmpty()) Label(detail, color = if (lit) ui.onSelection else ui.dim)
            }
            if (right.isNotEmpty()) Label(right, Modifier.padding(start = 6.un), color = if (lit) ui.onSelection else ui.dim)
        }
        if (more != null) {
            val dots = remember { MutableInteractionSource() }
            Box(Modifier.size(26.un, 30.un).tap(dots, onClick = more).semantics { contentDescription = "More for $title" }.drawBehind { icon(Icons.MORE, if (lit) ui.onSelection else ui.dim, ui.u) })
        }
    }
}

@Composable
fun Modifier.longTap(source: MutableInteractionSource, onLong: (() -> Unit)?, onClick: () -> Unit): Modifier {
    if (onLong == null) return tap(source, onClick = onClick)
    val ui = LocalUi.current
    val focused by source.collectIsFocusedAsState()
    return this.then(Modifier.combined(source, onLong, onClick)).drawWithContent { drawContent(); if (focused) dots(ui.dim, ui.u, 0f) }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
private fun Modifier.combined(source: MutableInteractionSource, onLong: () -> Unit, onClick: () -> Unit) =
    combinedClickable(interactionSource = source, indication = null, role = Role.Button, onLongClick = onLong, onClick = onClick)

@Composable
fun Empty(text: String) = Label(text, Modifier.fillMaxWidth().padding(14.un), color = LocalUi.current.dim, lines = 12)

fun time(ms: Long): String {
    val s = ms.coerceAtLeast(0) / 1000
    return if (s >= 3600) "%d:%02d:%02d".format(java.util.Locale.US, s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(java.util.Locale.US, s / 60, s % 60)
}

/** Whole seconds, rounded, for lengths; a clock that runs is cut off instead. */
fun length(ms: Long): String = time(ms + 500)

fun count(n: Int, one: String, many: String = one + "s") = if (n == 1) "1 $one" else "$n $many"
