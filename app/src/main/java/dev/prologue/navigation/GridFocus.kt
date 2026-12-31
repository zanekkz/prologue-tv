package dev.prologue.navigation

import android.view.KeyEvent
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalFocusManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

@Composable
internal fun rememberGridFocus(
    grid: LazyGridState,
    columns: Int,
    itemCount: Int,
    allowDownExit: Boolean = false,
    contentKey: Any? = null,
    keepFocusOnReflow: Boolean = false,
): GridFocus = key(grid, columns.takeUnless { keepFocusOnReflow }, contentKey) {
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    val count = rememberUpdatedState(itemCount)
    val columnCount = rememberUpdatedState(columns)
    val downExit = rememberUpdatedState(allowDownExit)
    remember(focusManager) { GridFocus(grid, columnCount, count, downExit, focusManager, scope) }
}

internal class GridFocus(
    private val grid: LazyGridState,
    private val columnCount: State<Int>,
    private val itemCount: State<Int>,
    private val allowDownExit: State<Boolean>,
    private val focusManager: FocusManager,
    private val scope: CoroutineScope,
) {
    private val columns get() = columnCount.value
    private val requesters = mutableStateMapOf<Int, FocusRequester>()
    private val pending = ArrayDeque<FocusDirection>()
    internal var focusedIndex by mutableStateOf<Int?>(null)
        private set
    private var moving = false

    // Resolve at entry so moving within the grid never invalidates its content.
    fun visibleRequester(key: String?): FocusRequester? {
        if (key == null) return null
        val item = grid.layoutInfo.visibleItemsInfo.firstOrNull { it.key == key } ?: return null
        return requesters[item.index]
    }

    @Composable
    fun item(modifier: Modifier, index: Int, restore: Boolean, onRestored: () -> Unit): Modifier {
        val requester = remember(this, index) { FocusRequester() }
        DisposableEffect(this, index, requester) {
            requesters[index] = requester
            onDispose {
                if (requesters[index] === requester) requesters.remove(index)
            }
        }
        return modifier.pageFocus(restore, requester, onRestored).onFocusChanged {
            if (it.isFocused) focusedIndex = index
            else if (focusedIndex == index) focusedIndex = null
        }
    }

    fun Modifier.gridKeys(): Modifier = onPreviewKeyEvent { event ->
        val key = event.nativeKeyEvent
        if (key.action != KeyEvent.ACTION_DOWN) return@onPreviewKeyEvent false
        val direction = when (key.keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> FocusDirection.Up
            KeyEvent.KEYCODE_DPAD_DOWN -> FocusDirection.Down
            KeyEvent.KEYCODE_DPAD_LEFT -> FocusDirection.Left
            KeyEvent.KEYCODE_DPAD_RIGHT -> FocusDirection.Right
            else -> return@onPreviewKeyEvent false
        }
        if (!moving && target(direction) == null) {
            return@onPreviewKeyEvent direction == FocusDirection.Down &&
                focusedIndex != null && !allowDownExit.value
        }
        if (key.repeatCount == 0 || pending.lastOrNull() != direction) pending.addLast(direction)
        if (!moving) {
            moving = true
            // A laid-out target receives focus before dispatch returns. Only an
            // off-screen target needs to suspend while its row joins the grid.
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                try {
                    while (pending.isNotEmpty()) move(pending.removeFirst())
                } finally {
                    moving = false
                    pending.clear()
                }
            }
        }
        true
    }

    private fun target(direction: FocusDirection): Int? {
        val index = focusedIndex?.takeIf { it in 0 until itemCount.value } ?: return null
        return when (direction) {
            FocusDirection.Up -> (index - columns).takeIf { it >= 0 }
            FocusDirection.Down -> if (index / columns < (itemCount.value - 1) / columns) {
                (index + columns).coerceAtMost(itemCount.value - 1)
            } else null
            else -> null
        }
    }

    private suspend fun move(direction: FocusDirection) {
        val index = target(direction)
        if (index == null) {
            if (direction != FocusDirection.Down || allowDownExit.value || focusedIndex == null) {
                focusManager.moveFocus(direction)
            }
            return
        }
        val attached = requesters[index]
        if (attached != null && grid.layoutInfo.visibleItemsInfo.any { it.index == index }) {
            attached.requestFocus()
            return
        }
        val layout = grid.layoutInfo
        val focusedItem = layout.visibleItemsInfo.firstOrNull { it.index == focusedIndex }
        // Expose just enough of the adjacent row to attach its focus target.
        // The focused item then uses the same native scrolling as an on-screen target.
        if (focusedItem != null) {
            val stride = focusedItem.size.height + layout.mainAxisItemSpacing
            val reveal = if (direction == FocusDirection.Down) {
                (focusedItem.offset.y + stride - layout.viewportEndOffset + 1).coerceAtLeast(0)
            } else {
                (focusedItem.offset.y - stride + focusedItem.size.height -
                    layout.viewportStartOffset - 1).coerceAtMost(0)
            }
            if (reveal != 0) grid.scrollBy(reveal.toFloat())
        }
        if (grid.layoutInfo.visibleItemsInfo.none { it.index == index }) grid.scrollToItem(index)
        snapshotFlow {
            val visible = grid.layoutInfo.visibleItemsInfo.any { it.index == index }
            requesters[index]?.takeIf { visible } to (index < itemCount.value)
        }
            .first { (requester, valid) -> requester != null || !valid }
            .first?.requestFocus()
    }
}
