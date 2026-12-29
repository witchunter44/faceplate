// SPDX-License-Identifier: GPL-3.0-or-later
package app.faceplate.player.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import app.faceplate.player.app
import app.faceplate.player.playback.QueueItem
import app.faceplate.player.skin.Area
import app.faceplate.player.skin.Part
import app.faceplate.player.skin.Skin
import app.faceplate.player.skin.readable
import kotlinx.coroutines.launch
import kotlin.math.floor
import kotlin.math.roundToInt

/** Whole screen pixels per unit when that nearly fills the width, otherwise exactly the width. */
fun scale(widthPx: Float, units: Int): Float {
    val exact = widthPx / units
    val whole = floor(exact)
    return if (whole >= 1 && exact / whole <= 1.10f) whole else exact
}

@Composable
fun PlayerScreen(deck: Deck, skin: Skin, zoom: Float) {
    val app = LocalContext.current.app
    val anim = remember { Animation() }
    Animate(deck, anim, { app.playback.positionMs }, app.playback::spectrum)
    BoxWithConstraints(Modifier.fillMaxSize().background(LocalUi.current.desk).windowInsetsPadding(WindowInsets.safeDrawing), Alignment.TopCenter) {
        val density = LocalDensity.current
        val w = with(density) { maxWidth.toPx() }
        val h = with(density) { maxHeight.toPx() }
        val layout = skin.layout
        val wide = w > h * .85f
        val s = deck.settings
        // on a tablet held upright the list has to keep a fair part of the height
        val u = if (!wide) scale(w, layout.width).let { if (maxWidth < 600.dp) it else minOf(it, h * .62f / (layout.player.height + layout.eq.height)) } else minOf(scale(w / 2, layout.width), maxOf(h / (layout.player.height + 30f), 320f * density.density / layout.width))
        CompositionLocalProvider(LocalUi provides remember(skin, u, zoom) { Ui(skin, u, zoom) }) {
            val player = @Composable {
                if (s.playerRolled) RolledPlayer(deck, anim) else PanelPart(Part.PLAYER, deck, anim)
                if (s.eqShown) if (s.eqRolled) TitleOnly(Part.EQ, deck, anim) else PanelPart(Part.EQ, deck, anim)
            }
            if (wide) Row(Modifier.fillMaxHeight(), Arrangement.Center) {
                Column(Modifier.width(layout.width.un).fillMaxHeight().verticalScroll(rememberScrollState())) { player() }
                Column(Modifier.width(layout.width.un).fillMaxHeight()) {
                    PanelPart(Part.LIST_TITLE, deck, anim)
                    QueueList(deck, Modifier.weight(1f))
                    PanelPart(Part.LIST_FOOTER, deck, anim)
                }
            } else Column(Modifier.width(layout.width.un).fillMaxHeight()) {
                player()
                if (s.listShown) {
                    PanelPart(Part.LIST_TITLE, deck, anim)
                    if (!s.listRolled) {
                        QueueList(deck, Modifier.weight(1f))
                        PanelPart(Part.LIST_FOOTER, deck, anim)
                    }
                }
            }
        }
    }
}

/** A part that is rolled up shows its title bar only. */
@Composable
private fun TitleOnly(part: Part, deck: Deck, anim: Animation) {
    val e = LocalUi.current.skin.layout.elements["rollEq"] ?: return
    Box(Modifier.width(LocalUi.current.skin.layout.width.un).height((e.y + e.h).un).clipToBounds()) { PanelPart(part, deck, anim) }
}

@Composable
private fun QueueList(deck: Deck, modifier: Modifier) {
    val ui = LocalUi.current
    val skin = ui.skin
    val app = LocalContext.current.app
    val rows = skin.layout.elements["rows"] ?: return
    val state = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val queue = deck.state.queue
    var dragged by remember { mutableStateOf<Long?>(null) }
    var shift by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(deck.state.currentUid) {
        val index = deck.state.index
        val seen = state.layoutInfo.visibleItemsInfo
        if (index >= 0 && dragged == null && (seen.isEmpty() || index <= seen.first().index || index >= seen.last().index)) state.scrollToItem((index - 2).coerceAtLeast(0))
    }
    Box(modifier.width(skin.layout.width.un).clipToBounds()) {
        Canvas(Modifier.fillMaxSize()) { listGround(skin, ui.u) }
        if (queue.isEmpty()) Label("The playlist is empty. Press LIBRARY to choose some music.", Modifier.padding(start = (rows.x + 6).un, end = 12.un, top = 8.un).width((rows.w - 12).un), color = ui.dim, lines = 4)
        Row(Modifier.padding(start = rows.x.un).width(rows.w.un).fillMaxHeight()) {
            LazyColumn(
                Modifier.weight(1f).fillMaxHeight().pointerInput(ui) {
                    detectDragGesturesAfterLongPress(
                        onDragStart = { at ->
                            state.layoutInfo.visibleItemsInfo.firstOrNull { at.y.toInt() in it.offset..it.offset + it.size }?.let { dragged = it.key as Long; shift = 0f }
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        },
                        onDragEnd = { dragged?.let { uid -> if (shift == 0f) { if (deck.selected.remove(uid) == null) deck.selected[uid] = true } }; dragged = null },
                        onDragCancel = { dragged = null },
                    ) { change, amount ->
                        change.consume()
                        val info = state.layoutInfo.visibleItemsInfo
                        val item = info.firstOrNull { it.key == dragged } ?: return@detectDragGesturesAfterLongPress
                        shift += amount.y
                        if (shift == 0f) shift = .01f
                        val center = item.offset + shift + item.size / 2
                        val target = info.firstOrNull { it.key != dragged && center.toInt() in it.offset..it.offset + it.size }
                        if (target != null) {
                            val moved = target.offset - item.offset
                            app.playback.move(item.index, target.index)
                            shift -= moved
                            // keeps the list from following the first row away
                            if (item.index == state.firstVisibleItemIndex || target.index == state.firstVisibleItemIndex) scope.launch { state.scrollToItem(state.firstVisibleItemIndex, state.firstVisibleItemScrollOffset) }
                        }
                        val edge = item.size
                        val push = if (center < edge) -edge / 3f else if (center > state.layoutInfo.viewportSize.height - edge) edge / 3f else 0f
                        if (push != 0f) scope.launch { shift += state.scrollBy(push) }
                    }
                },
                state,
            ) {
                itemsIndexed(queue, key = { _, item -> item.uid }) { index, item ->
                    val lifted = item.uid == dragged
                    QueueRow(deck, item, index, Modifier.zIndex(if (lifted) 1f else 0f).graphicsLayer { translationY = if (lifted) shift else 0f })
                }
            }
            if (queue.size > 8) ScrollBar(state, Modifier.fillMaxHeight())
        }
    }
}

@Composable
private fun QueueRow(deck: Deck, item: QueueItem, index: Int, modifier: Modifier) {
    val ui = LocalUi.current
    val skin = ui.skin
    val app = LocalContext.current.app
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val current = item.uid == deck.state.currentUid
    val chosen = deck.selected[item.uid] == true || pressed
    val title = "${index + 1}. ${item.track.displayTitle}"
    val rowHeight = if (ui.zoom > 1.2f) 28 else 21
    Box(
        modifier.fillMaxWidth().height(rowHeight.un)
            .tap(source, onClick = {
                if (deck.selected.isEmpty()) app.playback.jump(item.uid, true)
                else if (deck.selected.remove(item.uid) == null) deck.selected[item.uid] = true
            })
            .semantics { contentDescription = "$title, ${length(item.track.durationMs)}" + if (current) ", playing now" else ""; if (chosen) selected = true }
            .drawBehind {
                queueRow(skin, title, length(item.track.durationMs), current, chosen, ui.u * ui.zoom)
            },
    )
}

/** What lies under the rows, as high as there is room. */
fun DrawScope.listGround(skin: Skin, u: Float) {
    val (first, last) = skin.edges
    val top = skin.layout.top(Part.LIST_BODY)
    val body = skin.layout.height(Part.LIST_BODY) - first - last
    fun piece(from: Int, rows: Int, y: Float, flip: Boolean = false) = sprite { c ->
        // from one whole pixel to another, or a hairline would show where two pieces meet
        val high = (y + rows * u).roundToInt() - y.roundToInt()
        c.save()
        c.translate(0f, y.roundToInt().toFloat())
        if (flip) c.scale(1f, -1f, 0f, high / 2f)
        skin.panel.draw(c, Area(0, top + from, skin.layout.width, rows), 0f, 0f, skin.layout.width.toFloat(), high / u, u)
        c.restore()
    }
    // the painted middle is repeated upside down and back again, so that its ends always meet
    var y = first * u
    var flip = false
    while (y < size.height) {
        piece(first, body, y, flip && !skin.file.tile)
        y += body * u
        flip = !flip
    }
    if (first > 0) piece(0, first, 0f)
    if (last > 0) piece(first + body, last, size.height - last * u)
}

/** One line of the playlist, over the whole area. */
fun DrawScope.queueRow(skin: Skin, title: String, length: String, current: Boolean, chosen: Boolean, u: Float) {
    if (chosen) drawRect(Color(skin.colors.selection))
    val color = if (current) skin.colors.playing else skin.colors.text
    val ink = if (chosen) readable(color, skin.colors.selection) else color
    val font = skin.list
    val wide = size.width / u
    val top = (size.height / u - font.cap) / 2
    sprite { c ->
        val tw = font.width(length)
        font.draw(c, length, wide - 4 - tw, top, u, ink)
        font.draw(c, font.fit(title, wide - 4 - tw - 8 - 4), 4f, top, u, ink)
    }
}
