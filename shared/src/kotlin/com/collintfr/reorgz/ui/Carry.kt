package com.collintfr.reorgz.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitTouchSlopOrCancellation
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.dp
import com.collintfr.reorgz.core.AgendaItem
import com.collintfr.reorgz.core.EntryRef

/** What the user drags with the mouse: a note, also as it stands on one day of the agenda, or a tab. */
class Carried(val words: String, val ref: EntryRef? = null, val item: AgendaItem? = null, val tab: UInt? = null)

/** What the user drags now, and every place that could take it. A phone has none, because there a finger scrolls. */
class Carry {
    private class Spot(val place: Rect, val takes: (Carried) -> Boolean, val drop: (Carried) -> Unit)

    private val spots = mutableStateMapOf<Any, Spot>()
    private var start = Offset.Zero
    var at by mutableStateOf(Offset.Zero)
        private set
    var what by mutableStateOf<Carried?>(null)
        private set
    /** The place under the mouse that takes it. The smallest one wins, because it lies inside the others. A small shake isn't a move. */
    val over: Any? by derivedStateOf { find { w, s -> s.takes(w) } }
    /** The same, but also a place that can't take it. */
    val under: Any? by derivedStateOf { find { _, _ -> true } }

    private fun find(isGood: (Carried, Spot) -> Boolean): Any? {
        val w = what
        return if (w == null || (at - start).getDistance() < SHAKE) null
        else spots.entries.filter { (_, s) -> s.place.contains(at) && isGood(w, s) }.minByOrNull { (_, s) -> s.place.width * s.place.height }?.key
    }

    fun take(carried: Carried, from: Offset) { start = from; at = from; what = carried }
    fun moveTo(place: Offset) { at = place }
    fun letGo() { what = null }
    fun drop() {
        val (w, spot) = what to over?.let(spots::get)
        what = null
        if (w != null) spot?.drop?.invoke(w)
    }

    internal fun put(key: Any, place: Rect, takes: (Carried) -> Boolean, drop: (Carried) -> Unit) { spots[key] = Spot(place, takes, drop) }
    internal fun remove(key: Any) { spots.remove(key) }

    private companion object { const val SHAKE = 12f }
}

val LocalCarry = staticCompositionLocalOf<Carry?> { null }

/** Lets the user drag this with the mouse. Put it after `clickable`, which takes each press that gets to it first. */
@Composable
fun Modifier.carries(make: () -> Carried): Modifier {
    val carry = LocalCarry.current ?: return this
    val now by rememberUpdatedState(make)
    val corner = remember { object { var at = Offset.Zero } }
    return onGloballyPositioned { corner.at = it.positionInRoot() }.pointerInput(carry) {
        awaitEachGesture {
            val down = awaitFirstDown()
            if (down.type != PointerType.Mouse || !currentEvent.buttons.isPrimaryPressed) return@awaitEachGesture
            val first = awaitTouchSlopOrCancellation(down.id) { change, _ -> change.consume() } ?: return@awaitEachGesture
            carry.take(now(), corner.at + down.position)
            try {
                carry.moveTo(corner.at + first.position)
                if (drag(first.id) { carry.moveTo(corner.at + it.position); it.consume() }) carry.drop()
            } finally { carry.letGo() }
        }
    }
}

/** Takes what the user drops here. It lights up while the mouse is over it. */
@Composable
fun Modifier.catches(takes: (Carried) -> Boolean, corner: Int = 10, key: Any = remember { Any() }, drop: (Carried) -> Unit): Modifier {
    val carry = LocalCarry.current ?: return this
    val canTake by rememberUpdatedState(takes)
    val act by rememberUpdatedState(drop)
    DisposableEffect(carry, key) { onDispose { carry.remove(key) } }
    val shape = RoundedCornerShape(corner.dp)
    val color = MaterialTheme.colorScheme.primary
    return onGloballyPositioned { carry.put(key, it.boundsInRoot(), { c -> canTake(c) }, { c -> act(c) }) }
        .then(if (carry.over == key) Modifier.background(color.copy(alpha = 0.12f), shape).border(1.5.dp, color, shape) else Modifier)
}
