package dev.prologue.navigation

import androidx.compose.runtime.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged

/** Each destination owns its list and its return focus target. */
enum class Page(val label: String) {
    Home("精选"), Catalog("片库"), Search("搜索"), Settings("设置"), Detail("详情"), Player("播放");

    companion object {
        val tabs = listOf(Home, Catalog)
        val controls = tabs + listOf(Search, Settings)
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

    private var previousTab = Page.Home
    var restoreControl by mutableStateOf<Page?>(null)
        private set

    private var parentTool: Page? = null

    fun focusNavigation() {
        if (page in Page.tabs) {
            // Explicitly moving to the header supersedes pending item focus restoration.
            returnIndex = null
            returnKey = null
            restoreControl = page
            tabFocusRequested = true
        }
    }

    fun closeTool() {
        if (page != Page.Search && page != Page.Settings) return
        val tool = page
        page = parentTool ?: previousTab
        parentTool = null
        restoreControl = tool
        tabFocusRequested = true
        returnIndex = null
        returnKey = null
    }

    fun select(tab: Page, focusTab: Boolean = true) {
        if (tab == page || tab == Page.Detail) return
        returnIndex = null
        returnKey = null
        restoreControl = null
        if (tab in Page.tabs) {
            previousTab = tab
            parentTool = null
        } else if (tab == Page.Search || tab == Page.Settings) {
            when {
                page in Page.tabs -> { previousTab = page; parentTool = null }
                page == Page.Search || page == Page.Settings -> parentTool = if (tab == parentTool) null else page
                origin in Page.tabs -> { previousTab = origin; parentTool = null }
            }
        }
        tabFocusRequested = focusTab && tab in Page.tabs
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

    fun tabFocusRestored() { tabFocusRequested = false; restoreControl = null }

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
    // Ordinary D-pad moves only update the listener. Observe focus during restoration.
    if (request) {
        LaunchedEffect(requester) {
            if (!focused) {
                withFrameNanos { }
                if (!focused) requester.requestFocus()
            }
        }
        LaunchedEffect(focused) {
            if (focused) onRestored()
        }
    }
    return focusRequester(requester).onFocusChanged { focused = it.isFocused }
}
