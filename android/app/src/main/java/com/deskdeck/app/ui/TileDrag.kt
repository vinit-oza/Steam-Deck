package com.deskdeck.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.deskdeck.app.model.Tile

/** A spot in the layout: tile page and position on it. */
data class Slot(val page: Int, val index: Int)

/**
 * Drag and drop of tiles in Edit mode. Press and hold a tile, then drag it onto another spot: the two swap (an empty
 * spot simply receives the tile). Holding it at the left or right edge turns to the previous or next tile page.
 * Positions are kept in the coordinates of [host], the screen-filling box the floating tile is drawn in.
 */
@Stable
class TileDragState {
    var source by mutableStateOf<Slot?>(null); private set
    var tile by mutableStateOf<Tile?>(null); private set
    /** The spot the tile would land on if dropped now. */
    var target by mutableStateOf<Slot?>(null); private set
    /** -1 or 1 while the finger rests at the left or right edge of the tile pages, else 0. */
    var edge by mutableIntStateOf(0); private set
    /** Finger position. Read only while laying out or drawing, so moving doesn't recompose. */
    val pointer = mutableStateOf(Offset.Zero)
    var grab = Offset.Zero; private set
    var size = IntSize.Zero; private set

    var host: LayoutCoordinates? = null
    /** The tile pages' area, for the edge zones. */
    var area: Rect = Rect.Zero
    var edgeZone = 40f
    /** The tile page on screen now (0-based). */
    var visiblePage: () -> Int = { -1 }
    /** Called with (from, to) when a tile is dropped on another spot. */
    var onDrop: (Slot, Slot) -> Unit = { _, _ -> }

    /** Where each composed tile sits; the owner lets a tile remove only its own entry when it leaves. */
    internal val slots = HashMap<Slot, Pair<Any, Rect>>()
    private var start = Offset.Zero
    private var armed = false

    val active get() = source != null

    fun start(slot: Slot, tile: Tile, at: Offset, grab: Offset, size: IntSize) {
        this.tile = tile
        this.grab = grab
        this.size = size
        start = at
        armed = false
        pointer.value = at
        source = slot
        target = slot
    }

    fun move(at: Offset) {
        pointer.value = at
        // The edges only count once the tile has been moved a little, so picking up a tile in the outer column
        // doesn't turn the page by itself.
        if (!armed && (at - start).getDistance() > edgeZone) armed = true
        edge = when {
            !armed || area == Rect.Zero -> 0
            at.x < area.left + edgeZone -> -1
            at.x > area.right - edgeZone -> 1
            else -> 0
        }
        target = slotAt(at)
    }

    /** After the page turned, the spots under the finger are different. */
    fun refreshTarget() { if (active) target = slotAt(pointer.value) }

    fun slotAt(at: Offset): Slot? {
        val page = visiblePage()
        return slots.entries.firstOrNull { it.key.page == page && it.value.second.contains(at) }?.key
    }

    fun drop() {
        val from = source
        val to = target ?: slotAt(pointer.value)
        clear()
        if (from != null && to != null && from != to) onDrop(from, to)
    }

    fun cancel() = clear()

    private fun clear() {
        source = null; tile = null; target = null; edge = 0; armed = false
    }
}

/** Makes a tile draggable (press and hold, then drag) and reports where it sits, so drops can find it. */
@Composable
fun Modifier.draggableTile(drag: TileDragState, slot: Slot, tile: Tile, enabled: Boolean): Modifier {
    val coords = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val haptic = LocalHapticFeedback.current
    val current by rememberUpdatedState(tile)
    DisposableEffect(drag, slot) { onDispose { if (drag.slots[slot]?.first === coords) drag.slots.remove(slot) } }
    val placed = onGloballyPositioned { c ->
        coords[0] = c
        val h = drag.host
        if (h != null && h.isAttached && c.isAttached) drag.slots[slot] = coords to h.localBoundingBoxOf(c)
    }
    if (!enabled) return placed
    return placed.pointerInput(drag, slot) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val long = awaitLongPressOrCancellation(down.id) ?: return@awaitEachGesture
            val c = coords[0]
            val h = drag.host
            if (c == null || h == null || !c.isAttached || !h.isAttached || current.isEmpty) return@awaitEachGesture
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            drag.start(slot, current, h.localPositionOf(c, long.position), long.position, c.size)
            long.consume()
            var dropped = false
            try {
                while (true) {
                    // The Initial pass runs before the tile's own click handling, so a drag never also opens the editor.
                    val ev = awaitPointerEvent(PointerEventPass.Initial)
                    val ch = ev.changes.firstOrNull { it.id == long.id } ?: break
                    ch.consume()
                    if (!ch.pressed) { dropped = true; break }
                    val cc = coords[0]
                    if (cc != null && cc.isAttached && h.isAttached) drag.move(h.localPositionOf(cc, ch.position))
                }
            } finally {
                if (dropped) drag.drop() else drag.cancel()
            }
        }
    }
}

private val LIFTED_SHAPE = RoundedCornerShape(22.dp)
private val LIFTED_FILL = Color(0xFF161616)

/** The tile under the finger, drawn above everything while it's dragged. */
@Composable
fun DraggedTile(drag: TileDragState, content: @Composable (Tile) -> Unit) {
    val tile = drag.tile ?: return
    val density = LocalDensity.current
    val w = with(density) { drag.size.width.toDp() }
    val h = with(density) { drag.size.height.toDp() }
    Box(
        Modifier
            .graphicsLayer {
                val p = drag.pointer.value - drag.grab
                translationX = p.x
                translationY = p.y
                scaleX = 1.07f; scaleY = 1.07f
                shadowElevation = 18.dp.toPx()
                shape = LIFTED_SHAPE
                clip = false
            }
            .size(w, h)
            // Solid underneath, so the tile it hovers over doesn't show through the glass.
            .background(LIFTED_FILL, LIFTED_SHAPE)
            .border(1.5.dp, Palette.yellow.copy(alpha = 0.8f), LIFTED_SHAPE),
    ) { content(tile) }
}
