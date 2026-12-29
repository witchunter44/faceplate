// SPDX-License-Identifier: GPL-3.0-or-later
package app.faceplate.player.ui

import android.graphics.Paint
import android.graphics.Rect
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.IntOffset
import app.faceplate.player.Repeat
import app.faceplate.player.Visual
import app.faceplate.player.skin.Area
import app.faceplate.player.skin.Element
import app.faceplate.player.skin.Kind
import app.faceplate.player.skin.PRESSED
import app.faceplate.player.skin.Part
import app.faceplate.player.skin.Skin
import app.faceplate.player.skin.SkinFont
import app.faceplate.player.skin.SkinMaker
import app.faceplate.player.skin.mix
import app.faceplate.player.skin.opaque
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/** Feeds the visualizer and moves the scrolling title. */
class Animation {
    var frame by mutableLongStateOf(0)
    var scroll by mutableIntStateOf(0)
    val levels = FloatArray(128)
    val peaks = FloatArray(128)
    val falls = FloatArray(128)
    var bars = 19
    /** For pictures that do not move: a long title is cut instead of scrolled. */
    var still = false
}

/** A whole part as one picture, for places where nothing of this runs, such as the home screen. */
fun DrawScope.panelPart(part: Part, deck: Deck, anim: Animation, skin: Skin, u: Float) {
    val items = skin.layout.visible(part)
    still(part, items, deck, skin, u)
    moving(items, deck, anim, skin, u)
}

/** One part of the panel at its painted size. */
@Composable
fun PanelPart(part: Part, deck: Deck, anim: Animation, modifier: Modifier = Modifier, interactive: Boolean = true) {
    val ui = LocalUi.current
    val skin = ui.skin
    val u = ui.u
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val layout = skin.layout
    val items = remember(skin, part) { layout.visible(part) }
    val slack = with(density) { SLACK_DP * this.density } / u

    Box(
        modifier.size(layout.width.un, layout.height(part).un).then(
            if (!interactive) Modifier else Modifier.pointerInput(skin, part, u) {
                var lastTap = 0L
                var lastId = ""
                awaitEachGesture {
                    val down = awaitFirstDown()
                    // a finger held on the case is the right button of the mouse of that time: a face without a menu button stays usable
                    fun menu() {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        deck.click("menu")
                    }
                    val id = skin.hit(part, down.position.x / u, down.position.y / u, slack)
                    if (id == null) {
                        if (awaitLongPressOrCancellation(down.id) != null) menu()
                        return@awaitEachGesture
                    }
                    val e = items.getValue(id)
                    if (e.type == Kind.SLIDER) {
                        down.consume()
                        val again = id == lastId && down.uptimeMillis - lastTap < 300
                        lastTap = down.uptimeMillis
                        lastId = id
                        val rest = deck.rest(id)
                        if (again && rest != null) {
                            deck.slide(id, rest)
                            deck.release(id)
                            return@awaitEachGesture
                        }
                        val knob = knobOf(skin, e)
                        val span = max(1, if (e.vertical) e.h - knob.h else e.w - knob.w)
                        var turned = deck.value(id)
                        fun at(p: Offset) = if (e.round) turn(e, p.x / u, p.y / u, turned).also { turned = it } else if (e.vertical) 1 - (p.y / u - e.y - knob.h / 2f) / span else (p.x / u - e.x - knob.w / 2f) / span
                        // taking the knob off its centre must not make it jump
                        val offset = (deck.value(id) - at(down.position)).takeIf { !e.round && abs(it) * span <= (if (e.vertical) knob.h else knob.w) / 2f + 1 } ?: 0f
                        deck.held[id] = true
                        if (offset == 0f) deck.slide(id, at(down.position))
                        while (true) {
                            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                            if (change.changedToUp()) { change.consume(); break }
                            if (change.isConsumed) break
                            change.consume()
                            deck.slide(id, at(change.position) + offset)
                        }
                        deck.held.remove(id)
                        deck.release(id)
                    } else {
                        deck.held[id] = true
                        if (e.type == Kind.BUTTON || e.type == Kind.TOGGLE) haptic.performHapticFeedback(HapticFeedbackType.VirtualKey)
                        val area = e.area
                        var inside = true
                        var left = if (e.type in PRESSED) Long.MAX_VALUE else viewConfiguration.longPressTimeoutMillis
                        while (true) {
                            val event = if (left == Long.MAX_VALUE || !inside) awaitPointerEvent() else withTimeoutOrNull(left) { awaitPointerEvent() }
                            if (event == null) { inside = false; menu(); break }
                            val change = event.changes.firstOrNull { it.id == down.id }
                            if (change != null && left != Long.MAX_VALUE) left = maxOf(1L, viewConfiguration.longPressTimeoutMillis - (change.uptimeMillis - down.uptimeMillis))
                            if (change == null || (change.isConsumed && !change.changedToUp())) { inside = false; break }
                            inside = area.distance(change.position.x / u, change.position.y / u) <= slack * 1.5f
                            deck.held[id] = inside
                            if (!change.pressed) { change.consume(); break }
                        }
                        deck.held.remove(id)
                        if (inside) deck.click(e.job(id))
                    }
                }
            },
        ),
    ) {
        Canvas(Modifier.fillMaxSize()) { still(part, items, deck, skin, u) }
        Canvas(Modifier.fillMaxSize().graphicsLayer()) { moving(items, deck, anim, skin, u) }
        // smaller things lie on top, as they do for a finger
        if (interactive) for ((id, e) in remember(items) { items.entries.sortedByDescending { it.value.w * it.value.h } }) if (e.type !in setOf(Kind.ROWS, Kind.STATE, Kind.CURVE, Kind.LAMP) && e.does.isEmpty()) key(id) { Handle(id, e, deck, ui) }
    }
}

private const val SLACK_DP = 10f

/** A knob may have a second picture for the time it is held: "seek" and "seekDown". */
private fun knobOf(skin: Skin, e: Element, held: Boolean = false): Area = (if (held) skin.layout.knobs[e.knob + "Down"] else null) ?: skin.layout.knobs[e.knob] ?: Area(0, 0, 8, 8)

/**
 * Where a dial is turned to by a finger at a point: 0 at half past seven, 1 at half past four. The gap below
 * belongs to the end that the dial was closer to, so that it never jumps from one end to the other.
 */
internal fun turn(e: Element, x: Float, y: Float, last: Float): Float {
    val dx = x - e.x - e.w / 2f
    val dy = y - e.y - e.h / 2f
    if (dx * dx + dy * dy < 4) return last
    val v = (Math.toDegrees(kotlin.math.atan2(dx.toDouble(), -dy.toDouble())).toFloat() + 135) / 270
    return if (v in 0f..1f) v else if (last >= .5f) 1f else 0f
}

/** A circle made of whole pixels of the skin. */
private fun circle(e: Element, u: Float) = android.graphics.Path().apply {
    for (y in 0 until e.h) {
        val t = (y + .5f - e.h / 2f) / (e.h / 2f)
        val half = (kotlin.math.sqrt(1 - t * t) * e.w / 2f).roundToInt()
        if (half > 0) addRect((e.x + e.w / 2f - half) * u, (e.y + y) * u, (e.x + e.w / 2f + half) * u, (e.y + y + 1) * u, android.graphics.Path.Direction.CW)
    }
}

/** What an element is there for. */
fun Element.job(id: String): String = does.ifEmpty { id }

/** Invisible, but it is what a screen reader reads and a keyboard reaches. */
@Composable
private fun Handle(id: String, e: Element, deck: Deck, ui: Ui) {
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val color = ui.onCase
    Box(
        Modifier.offset { IntOffset((e.x * ui.u).roundToInt(), (e.y * ui.u).roundToInt()) }.size(e.w.un, e.h.un).testTag(id)
            .semantics {
                contentDescription = e.name
                when (e.type) {
                    Kind.SLIDER -> {
                        progressBarRangeInfo = ProgressBarRangeInfo(deck.value(id), 0f..1f)
                        stateDescription = deck.say(id)
                        setProgress { deck.slide(id, it); deck.release(id); true }
                    }
                    Kind.TOGGLE -> {
                        role = Role.Switch
                        toggleableState = ToggleableState(deck.on(id))
                        stateDescription = deck.say(id)
                    }
                    Kind.TEXT -> stateDescription = deck.text(id)
                    else -> role = Role.Button
                }
                if (e.type != Kind.SLIDER) onClick { deck.click(id); true }
                if (e.type == Kind.ROLL) onLongClick("Menu") { deck.click("menu"); true }
            }
            .onKeyEvent {
                if (it.type != KeyEventType.KeyDown) return@onKeyEvent false
                when (it.key) {
                    Key.Enter, Key.Spacebar, Key.DirectionCenter, Key.NumPadEnter -> if (e.type != Kind.SLIDER) { deck.click(id); true } else false
                    Key.Plus, Key.Equals, Key.PageUp -> if (e.type == Kind.SLIDER) { deck.slide(id, deck.value(id) + .05f); deck.release(id); true } else false
                    Key.Minus, Key.PageDown -> if (e.type == Kind.SLIDER) { deck.slide(id, deck.value(id) - .05f); deck.release(id); true } else false
                    else -> false
                }
            }
            .focusable(interactionSource = source).drawBehind { if (focused) dots(color, ui.u, 1f) },
    )
}

// ------------------------------------------------------------ drawing

private fun DrawScope.still(part: Part, items: Map<String, Element>, deck: Deck, skin: Skin, u: Float) = sprite { c ->
    val top = skin.layout.top(part)
    skin.panel.draw(c, Area(0, top, skin.layout.width, skin.layout.height(part)), 0, 0, u)
    for ((id, e) in items) {
        val from = e.area.moved(0, top)
        when (e.type) {
            Kind.LAMP, Kind.BUTTON, Kind.TOGGLE -> button(c, id, e, from, deck, skin, u)
            Kind.ROLL -> if (deck.held[id] == true) skin.pressed.draw(c, from, e.x, e.y, u)
            Kind.SLIDER -> if (id != "seek") slider(c, id, e, from, deck, skin, u)
            Kind.CURVE -> curve(e.inner, deck, skin, u)
            Kind.COVER -> deck.cover?.let { picture(c, it, e.inner, u) }
            else -> Unit
        }
    }
}

private fun button(c: android.graphics.Canvas, id: String, e: Element, from: Area, deck: Deck, skin: Skin, u: Float) {
    val held = deck.held[id] == true
    val down = when (e.type) {
        Kind.LAMP -> deck.on(e.job(id))
        Kind.TOGGLE -> deck.on(e.job(id)) != held
        else -> held
    }
    if (down) skin.pressed.draw(c, from, e.x, e.y, u) else if (id in skin.raised) skin.panel.draw(c, from, e.x, e.y, u)
    if (id == "repeat" && deck.settings.repeat == Repeat.ONE) badge(c, skin, e, u)
}

private fun slider(c: android.graphics.Canvas, id: String, e: Element, from: Area, deck: Deck, skin: Skin, u: Float) {
    val v = deck.value(id).coerceIn(0f, 1f)
    val knob = knobOf(skin, e, deck.held[id] == true)
    val frames = skin.frames[id]
    if (frames != null) {
        val (sprite, count) = frames
        val h = sprite.height / count
        // the picture of the balance shows how far it is from the middle, whichever way
        val part = if (id == "balance") abs(v - .5f) * 2 else v
        sprite.draw(c, Area(0, (part * (count - 1)).roundToInt() * h, minOf(e.w, sprite.width), minOf(e.h, h)), e.x, e.y, u)
    }
    if (e.round) {
        if (frames != null) return
        val angle = (v * 270 - 135).toDouble()
        val r = minOf(e.w, e.h) / 2f
        c.save()
        c.clipPath(android.graphics.Path().apply {
            moveTo((e.x + e.w / 2f) * u, (e.y + e.h / 2f) * u)
            arcTo((e.x + e.w / 2f - 2 * r) * u, (e.y + e.h / 2f - 2 * r) * u, (e.x + e.w / 2f + 2 * r) * u, (e.y + e.h / 2f + 2 * r) * u, 135f, v * 270, false)
            close()
        })
        skin.pressed.draw(c, from, e.x, e.y, u)
        c.restore()
        val far = r - maxOf(knob.w, knob.h) / 2f
        skin.strip.draw(c, knob, (e.x + e.w / 2f + far * kotlin.math.sin(Math.toRadians(angle)) - knob.w / 2f).roundToInt(), (e.y + e.h / 2f - far * kotlin.math.cos(Math.toRadians(angle)) - knob.h / 2f).roundToInt(), u)
        return
    }
    if (e.vertical) {
        val y = e.y + ((e.h - knob.h) * (1 - v)).roundToInt()
        val x = e.x + (e.w - knob.w) / 2
        val middle = y + knob.h / 2
        if (frames == null && middle < e.y + e.h) skin.pressed.draw(c, from.copy(y = from.y + middle - e.y, h = e.y + e.h - middle), e.x, middle, u)
        skin.strip.draw(c, knob, x, y, u)
    } else {
        val x = e.x + ((e.w - knob.w) * v).roundToInt()
        val y = e.y + (e.h - knob.h) / 2
        val middle = x + knob.w / 2
        if (frames == null) {
            if (id == "balance") {
                val center = e.x + e.w / 2
                val a = minOf(center, middle)
                val w = abs(center - middle)
                if (w > 0) skin.pressed.draw(c, from.copy(x = a, w = w), a, e.y, u)
            } else if (middle > e.x) skin.pressed.draw(c, from.copy(w = middle - e.x), e.x, e.y, u)
        }
        skin.strip.draw(c, knob, x, y, u)
    }
}

/** A small "1" for repeating one track. */
private fun badge(c: android.graphics.Canvas, skin: Skin, e: Element, u: Float) {
    val x = e.x + e.w - 9f
    paint.color = skin.colors.accent
    c.drawRect(((x) * u), (e.y + 2) * u, (x + 7) * u, (e.y + 11) * u, paint)
    skin.smallFace.draw(c, "1", x + (7 - skin.smallFace.width("1")) / 2 + .5f, e.y + 2 + (9 - skin.smallFace.cap) / 2, u, if (app.faceplate.player.skin.contrast(skin.colors.accent, opaque(0)) > 4) opaque(0) else -1)
}

private val paint = Paint()
private val source = Rect()
private val target = Rect()
private val photo = Paint(Paint.FILTER_BITMAP_FLAG)

internal fun picture(c: android.graphics.Canvas, b: android.graphics.Bitmap, e: Element, u: Float) {
    val side = minOf(b.width * e.h, b.height * e.w)
    val sw = side / e.h
    val sh = side / e.w
    source.set((b.width - sw) / 2, (b.height - sh) / 2, (b.width + sw) / 2, (b.height + sh) / 2)
    target.set((e.x * u).roundToInt(), (e.y * u).roundToInt(), ((e.x + e.w) * u).roundToInt(), ((e.y + e.h) * u).roundToInt())
    if (e.round) { c.save(); c.clipPath(circle(e, u)) }
    c.drawBitmap(b, source, target, photo)
    if (e.round) c.restore()
}

private fun DrawScope.curve(e: Element, deck: Deck, skin: Skin, u: Float) {
    val gains = deck.settings.eq.gains
    var last = -1
    for (x in 0 until e.w) {
        val t = x / (e.w - 1f) * 9
        val i = t.toInt().coerceAtMost(8)
        // a smooth line through the bands
        val p = List(4) { gains[(i - 1 + it).coerceIn(0, 9)] }
        val f = t - i
        val g = p[1] + .5f * f * (p[2] - p[0] + f * (2 * p[0] - 5 * p[1] + 4 * p[2] - p[3] + f * (3 * (p[1] - p[2]) + p[3] - p[0])))
        val y = ((e.h - 1) * (12 - g.coerceIn(-12f, 12f)) / 24).roundToInt()
        val from = if (last < 0) y else if (last < y) last + 1 else if (last > y) last - 1 else y
        val level = 1 - minOf(from, y).toFloat() / e.h
        val color = skin.curve[(level * (skin.curve.size - 1)).roundToInt().coerceIn(skin.curve.indices)]
        rect(if (deck.settings.eqEnabled) color else mix(color, skin.colors.glass, .55f), e.x + x, e.y + minOf(from, y), 1, abs(from - y) + 1, u)
        last = y
    }
}

fun DrawScope.rect(color: Int, x: Int, y: Int, w: Int, h: Int, u: Float) {
    val l = (x * u).roundToInt().toFloat()
    val t = (y * u).roundToInt().toFloat()
    drawRect(Color(color), Offset(l, t), Size(((x + w) * u).roundToInt() - l, ((y + h) * u).roundToInt() - t))
}

private fun DrawScope.moving(items: Map<String, Element>, deck: Deck, anim: Animation, skin: Skin, u: Float) = sprite { c ->
    // the time may lie on the dial that shows the position
    items["seek"]?.let { if (it.type == Kind.SLIDER && deck.track != null) slider(c, "seek", it, it.area.moved(0, skin.layout.top(it.part)), deck, skin, u) }
    for ((id, e) in items) when (e.type) {
        Kind.TEXT -> words(c, id, e.inner, deck, anim, skin, u)
        Kind.VISUAL -> visual(e.inner, deck, anim, skin, u)
        Kind.STATE -> state(e.inner, deck, anim, skin, u)
        else -> Unit
    }
    for (id in skin.raised) items[id]?.let { button(c, id, it, it.area.moved(0, skin.layout.top(it.part)), deck, skin, u) }
}

private fun words(c: android.graphics.Canvas, id: String, e: Element, deck: Deck, anim: Animation, skin: Skin, u: Float) {
    val text = deck.text(e.job(id))
    if (text.isEmpty()) return
    val color = skin.colors.display
    c.save()
    // letters may reach below their line
    c.clipRect(e.x * u, (e.y - 3) * u, (e.x + e.w) * u, (e.y + e.h + 4) * u)
    when (id) {
        "clock" -> {
            val font = skin.clock
            val squeeze = max(0f, font.width(text) - e.w) / text.length
            var x = e.x + e.w - minOf(font.width(text), e.w.toFloat())
            val top = e.y + (e.h - font.cap) / 2
            if (squeeze == 0f) font.draw(c, text, x, top, u, color) else for (ch in text) {
                font.draw(c, ch.toString(), x, top, u, color)
                x += font.width(ch.toString()) - squeeze
            }
        }
        "song" -> {
            val font = skin.display
            val w = font.width(text)
            val top = e.y + ((e.h - font.cap) / 2).roundToInt()
            if (anim.still) font.draw(c, font.fit(text, e.w.toFloat()), e.x.toFloat(), top.toFloat(), u, color)
            else if (w <= e.w || deck.message != null) font.draw(c, text, e.x.toFloat(), top.toFloat(), u, color) else {
                val loop = "$text  ***  "
                val length = font.width(loop)
                val x = e.x - (anim.scroll % length.roundToInt()).toFloat()
                font.draw(c, loop, x, top.toFloat(), u, color)
                font.draw(c, loop, x + length, top.toFloat(), u, color)
            }
        }
        "total" -> {
            val lines = text.split('\n')
            val font = skin.small
            val gap = ((e.h - lines.size * font.cap) / lines.size).coerceIn(1f, 4f)
            var y = e.y + ((e.h - lines.size * font.cap - (lines.size - 1) * gap) / 2).roundToInt().toFloat()
            for (line in lines) {
                val s = font.fit(line, e.w - 4f)
                font.draw(c, s, e.x + e.w - 3f - font.width(s).roundToInt(), y, u, color)
                y += font.cap + gap
            }
        }
        "subtitle" -> one(c, skin.list, text, e, u, color)
        else -> one(c, skin.small, text, e, u, color)
    }
    c.restore()
}

private fun one(c: android.graphics.Canvas, font: SkinFont, text: String, e: Element, u: Float, color: Int) =
    font.draw(c, font.fit(text, e.w.toFloat()), e.x.toFloat(), e.y + ((e.h - font.cap) / 2).roundToInt().toFloat(), u, color)

private fun DrawScope.state(e: Element, deck: Deck, anim: Animation, skin: Skin, u: Float) {
    val frames = skin.frames["state"]
    if (frames != null) {
        val (sprite, count) = frames
        val h = sprite.height / count
        // a longer film moves while music plays; the last two pictures are for paused and stopped
        val moving = max(1, count - 2)
        val n = if (deck.state.playing) (anim.frame / 80 % moving).toInt() else if (deck.state.stopped || deck.track == null) moving + 1 else moving
        sprite { sprite.draw(it, Area(0, n.coerceAtMost(count - 1) * h, minOf(e.w, sprite.width), minOf(e.h, h)), e.x, e.y, u) }
        return
    }
    val color = skin.colors.display
    val h = minOf(e.h, 9)
    val y = e.y + (e.h - h) / 2
    when {
        deck.track == null -> Unit
        deck.state.stopped -> rect(color, e.x, y + 1, 7, 7, u)
        deck.state.playing -> for (k in 0 until h) rect(color, e.x, y + k, minOf(k, h - 1 - k) * 2 + 1, 1, u)
        else -> { rect(color, e.x, y, 3, h, u); rect(color, e.x + 5, y, 3, h, u) }
    }
}

private fun DrawScope.visual(e: Element, deck: Deck, anim: Animation, skin: Skin, u: Float) {
    anim.frame // redraws with every frame
    val colors = skin.spectrum
    when (deck.settings.visual) {
        Visual.SPECTRUM -> {
            val bars = (e.w + 1) / 4
            anim.bars = bars.coerceAtMost(anim.levels.size)
            for (i in 0 until anim.bars) {
                val h = (anim.levels[i] * e.h).roundToInt()
                for (k in 0 until h) rect(colors[(k * (colors.size - 1) / max(1, e.h - 1))], e.x + i * 4, e.y + e.h - 1 - k, 3, 1, u)
                val p = (anim.peaks[i] * e.h).roundToInt()
                if (p > 0) rect(skin.peak, e.x + i * 4, e.y + e.h - p, 3, 1, u)
            }
        }
        Visual.SCOPE -> {
            anim.bars = e.w.coerceAtMost(anim.levels.size)
            var last = -1
            for (i in 0 until anim.bars) {
                val y = ((1 - anim.levels[i].coerceIn(-1f, 1f)) / 2 * (e.h - 1)).roundToInt()
                val a = if (last < 0) y else minOf(last, y)
                val b = if (last < 0) y else max(last, y)
                val far = abs(y - e.h / 2f) / (e.h / 2f)
                rect(colors[(far * (colors.size - 1)).roundToInt().coerceIn(colors.indices)], e.x + i, e.y + a, 1, b - a + 1, u)
                last = y
            }
        }
        Visual.OFF -> Unit
    }
}

/** Runs while the panel is on the screen. */
@Composable
fun Animate(deck: Deck, anim: Animation, position: () -> Long, read: (FloatArray, Boolean) -> Unit) {
    val playing = deck.state.playing
    LaunchedEffect(deck.state.currentUid, deck.state.stopped) { deck.position = position(); anim.scroll = 0 }
    LaunchedEffect(playing) {
        var last = 0L
        var step = 0L
        var seconds = 0L
        while (true) {
            val now = withFrameMillis { it }
            if (now - last < 30) continue // about 30 pictures a second, like a good monitor of the time could show
            val passed = (now - last).coerceAtMost(100) / 1000f
            last = now
            if (now - seconds >= 100) { deck.position = position(); seconds = now }
            if (now - step >= 60) { if (deck.message == null) anim.scroll++; step = now }
            val scope = deck.settings.visual == Visual.SCOPE
            if (playing && deck.settings.visual != Visual.OFF) {
                val fresh = FloatArray(anim.bars)
                read(fresh, scope)
                for (i in fresh.indices) anim.levels[i] = if (scope) fresh[i] else max(fresh[i], anim.levels[i] - passed * 2.2f)
            } else if (scope) anim.levels.fill(0f) else for (i in anim.levels.indices) anim.levels[i] = max(0f, anim.levels[i] - passed * 2.2f)
            for (i in anim.peaks.indices) {
                if (anim.levels[i] >= anim.peaks[i]) { anim.peaks[i] = anim.levels[i]; anim.falls[i] = 0f } else {
                    anim.falls[i] += passed * 1.4f
                    anim.peaks[i] = max(0f, anim.peaks[i] - anim.falls[i] * passed)
                }
            }
            anim.frame = now
            // nothing moves any more: only look now and then whether someone has moved the position, instead of using up the battery
            while (!playing && (scope || anim.peaks.all { it == 0f })) {
                delay(500)
                deck.position = position()
            }
        }
    }
}

/** Title bar with the time and the title, for a player that is rolled up. */
@Composable
fun RolledPlayer(deck: Deck, anim: Animation) {
    val ui = LocalUi.current
    Box(Modifier.size(ui.skin.layout.width.un, 22.un).pointerInput(ui) {
        awaitEachGesture {
            val down = awaitFirstDown()
            val x = down.position.x / size.width
            while (true) {
                val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: return@awaitEachGesture
                if (!change.pressed) { change.consume(); break }
            }
            deck.click(if (x < .12f) "pause" else if (x > .88f) "next" else "rollPlayer")
        }
    }.semantics(mergeDescendants = true) { contentDescription = "Player, rolled up. ${deck.text("song")}"; onClick { deck.click("rollPlayer"); true } }) {
        Canvas(Modifier.fillMaxSize().graphicsLayer()) {
            nine(ui.skin.window, SkinMaker.TITLE, ui.u, 6)
            val color = ui.onBar
            val w = (size.width / ui.u).roundToInt()
            val art = if (deck.state.playing) listOf("##..##", "##..##", "##..##", "##..##", "##..##", "##..##", "##..##") else Icons.PLAY.split('/')
            art.forEachIndexed { y, row -> row.forEachIndexed { x, ch -> if (ch == '#') rect(colorOf(color), 9 + x, 7 + y, 1, 1, ui.u) } }
            "#...##/##..##/###.##/######/###.##/##..##/#...##".split('/').forEachIndexed { y, row -> row.forEachIndexed { x, ch -> if (ch == '#') rect(colorOf(color), w - 16 + x, 7 + y, 1, 1, ui.u) } }
            sprite { c ->
                val font = ui.skin.listFace
                val clock = deck.text("clock")
                val cw = font.width(clock)
                val top = ((22 - font.cap) / 2).roundToInt().toFloat()
                font.draw(c, clock, w - 24 - cw, top, ui.u, colorOf(color))
                font.draw(c, font.fit(deck.text("song"), w - 24 - cw - 8 - 24), 24f, top, ui.u, colorOf(color))
                anim.frame
            }
        }
    }
}

private fun colorOf(c: Color): Int = c.toArgb()
