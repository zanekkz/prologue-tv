package dev.prologue.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.prologue.SeasonDiscovery
import dev.prologue.SeasonResource
import dev.prologue.navigation.pageFocus

@Composable
internal fun MoreSourcesPicker(
    discovery: SeasonDiscovery,
    siteCount: Int,
    targetSeason: Int?,
    listState: LazyListState,
    selected: Pair<String, String>?,
    close: () -> Unit,
    select: (SeasonResource) -> Unit,
) {
    val items = discovery.resources.filter { it.ready && it.confirmed }
    val searching = discovery.running || !discovery.searched && siteCount > 0
    val message = when {
        searching -> "正在查找片源…"
        discovery.incomplete -> "部分站点未完成搜索，请重试"
        items.isNotEmpty() -> null
        siteCount == 0 && targetSeason != null -> "当前没有可搜索的站点"
        targetSeason != null -> "暂未找到第${targetSeason}季的片源"
        else -> "暂未找到其他片源"
    }
    SourceCandidatesPanel(targetSeason?.let { "第${it}季 · 选择片源" } ?: "更多片源",
        items, message, listState, selected, close,
        retry = if (discovery.incomplete && !searching) discovery::retry else null,
        select = select)
}

@Composable
internal fun SourceCandidatesPanel(
    title: String,
    resources: List<SeasonResource>,
    message: String?,
    listState: LazyListState,
    selected: Pair<String, String>? = null,
    close: () -> Unit,
    retry: (() -> Unit)? = null,
    manual: (() -> Unit)? = null,
    select: (SeasonResource) -> Unit,
) {
    var focused by remember(title) { mutableStateOf(false) }
    LaunchedEffect(title, resources.isNotEmpty()) {
        if (!focused && resources.isNotEmpty()) listState.scrollToItem(0)
    }
    SourceDialog(title, close = close, focusClose = resources.isEmpty(), width = PrologueTokens.Panels.WideWidth) {
        message?.let {
            SettingsNote(it)
            Spacer(Modifier.height(PrologueTokens.Panels.SectionGap))
        }
        val orderedResources = resources.sortedWith(compareByDescending<SeasonResource> { it.priority }.thenBy { it.site.index })
        LazyColumn(Modifier.weight(1f, fill = false), state = listState) {
            itemsIndexed(orderedResources, key = { _, it -> "${it.snapshot.id}:${it.film.id}" }) { index, resource ->
                val detail = listOf(resource.film.year, resource.site.name)
                    .filter(String::isNotBlank).joinToString(" · ")
                SettingsAction(resource.film.title, modifier = Modifier.pageFocus(!focused && index == 0) { focused = true },
                    detail = detail, selected = resource.key == selected,
                    groupShape = groupRowShape(index, orderedResources.size)) {
                    select(resource)
                }
            }
        }
        if (retry != null || manual != null) {
            Spacer(Modifier.height(PrologueTokens.Panels.SectionGap))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (retry != null) SettingsOperation("重试", Modifier.weight(1f), onClick = retry)
                if (manual != null) SettingsOperation("前往搜索", Modifier.weight(1f), onClick = manual)
            }
        }
    }
}
