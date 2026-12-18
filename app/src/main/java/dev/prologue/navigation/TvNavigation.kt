package dev.prologue.navigation

import androidx.compose.runtime.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged

/** Each destination owns its list and its return focus target. */
enum class Page(val label: String) {
    Home("首页"), Catalog("影视"), Search("搜索"), Settings("设置"), Detail("详情"), Player("播放");

    companion object {
        val tabs = listOf(Home, Catalog, Search, Settings)
    }
}

class TvNavigation {
    var page by mutableStateOf(Page.Home)
        private set
    var returnIndex by mutableStateOf<Int?>(null)
        private set
    var returnKey by mutableStateOf<String?>(null)
        private set
    var openedKey: String? = null
    var tabFocusRequested by mutableStateOf(true)
        private set
    private var openedIndex = 0
    private var origin = Page.Home
    private var playbackOrigin = Page.Detail
    val playerReturnsToDetail: Boolean get() = playbackOrigin == Page.Detail
    val inPlaybackSession: Boolean get() = page == Page.Detail || page == Page.Player
    val selectedTab: Page get() = if (page == Page.Detail) origin else page

    fun select(tab: Page, focusTab: Boolean = true) {
        if (tab == page || tab == Page.Detail) return
        returnIndex = null
        returnKey = null
        tabFocusRequested = focusTab
        page = tab
    }

    fun openDetail(index: Int) {
        origin = page
        openedIndex = index
        tabFocusRequested = false
        page = Page.Detail
    }

    fun openPlayer(direct: Boolean) {
        playbackOrigin = if (direct) origin else Page.Detail
        page = Page.Player
    }

    fun closePlayer() {
        if (page != Page.Player) return
        page = playbackOrigin
        if (page != Page.Detail) {
            returnIndex = openedIndex
            returnKey = openedKey
        }
    }

    fun back() {
        if (page != Page.Detail) return
        returnIndex = openedIndex
        returnKey = openedKey
        page = origin
    }

    fun reset() {
        returnKey = null
        returnIndex = -1
        tabFocusRequested = false
        page = Page.Home
    }

    fun tabFocusRestored() { tabFocusRequested = false }

    fun focusRestored() {
        returnIndex = null
        returnKey = null
    }
}

/** Restore an off-screen item by composing it before its requester is used. */
@Composable
fun RestoreListFocus(state: LazyListState, index: Int?, itemCount: Int) {
    LaunchedEffect(index, itemCount) {
        // Let LazyRow restore its saved offset before deciding a seek is needed.
        if (index != null && state.layoutInfo.visibleItemsInfo.isEmpty()) withFrameNanos { }
        if (index != null && index in 0 until itemCount &&
            state.layoutInfo.visibleItemsInfo.none { it.index == index }) {
            state.scrollToItem(index)
        }
    }
}

@Composable
fun Modifier.pageFocus(
    request: Boolean,
    onRestored: () -> Unit = {},
): Modifier = pageFocus(request, remember { FocusRequester() }, onRestored)

@Composable
fun Modifier.pageFocus(
    request: Boolean,
    requester: FocusRequester,
    onRestored: () -> Unit = {},
): Modifier {
    var focused by remember(requester) { mutableStateOf(false) }
    LaunchedEffect(request, requester) {
        if (request && !focused) {
            withFrameNanos { }
            requester.requestFocus()
        }
    }
    LaunchedEffect(request, focused) {
        if (request && focused) onRestored()
    }
    return focusRequester(requester).onFocusChanged { focused = it.isFocused }
}
