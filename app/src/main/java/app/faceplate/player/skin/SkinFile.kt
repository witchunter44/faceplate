// SPDX-License-Identifier: GPL-3.0-or-later
package app.faceplate.player.skin

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

/** An own font: a TTF or OTF file, or letters painted on a sheet. */
@Serializable
data class FontSpec(
    val file: String? = null,
    /** Height of the letters in units. */
    val size: Float = 0f,
    /** Picture with the letters side by side, in the order of [chars]. */
    val glyphs: String? = null,
    val chars: String = "",
    val widths: List<Int> = emptyList(),
    /** Painted letters keep their own colours, unless this is set: then only their shape counts. */
    val tint: Boolean = false,
    val spacing: Int = 0,
    /** Letters exist in capitals only. */
    val upper: Boolean = false,
)

/** A separate picture for every position of a slider, from the lowest one down; for "state": any number while playing, then paused, stopped. */
@Serializable data class Frames(val file: String, val count: Int)

/** skin.json. Only the name is required; whatever is missing comes from the pictures or from the default skin. */
@Serializable
data class SkinFile(
    val format: Int = 1,
    val name: String = "Untitled",
    val author: String = "",
    val license: String = "",
    /** display, small, list, clock */
    val fonts: Map<String, FontSpec> = emptyMap(),
    /** What differs from layout.json. */
    val layout: JsonObject? = null,
    /** Colours by the names of the wells; they win over the painted wells. */
    val colors: Map<String, String> = emptyMap(),
    /** Colours of the visualizer from the lowest to the highest bar. */
    val spectrum: List<String> = emptyList(),
    val frames: Map<String, Frames> = emptyMap(),
    /** Colours of the equalizer curve from the lowest to the highest place; empty: those of the visualizer. */
    val curve: List<String> = emptyList(),
    /** The painted piece of the list is repeated as it is, instead of being mirrored. */
    val tile: Boolean = false,
    /** Touch follows the painted shapes in map.png instead of rectangles. */
    val shapes: Boolean = false,
    /** Which built-in skin this one was made from. */
    val base: String = "",
)
