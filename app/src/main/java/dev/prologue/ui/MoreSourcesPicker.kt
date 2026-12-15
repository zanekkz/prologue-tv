package dev.prologue.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.prologue.SeasonDiscovery
import dev.prologue.SeasonResource
import dev.prologue.navigation.pageFocus

@Composable
internal fun MoreSourcesPicker(
    discovery: SeasonDiscovery,
    siteCount: Int,
    listState: LazyListState,
    selected: Pair<String, String>?,
    close: () -> Unit,
    select: (SeasonResource) -> Unit,
) {
    SettingsPanel("更多片源", close) {
        if (discovery.running) SettingsNote("正在查找片源…")
        if (!discovery.running && discovery.resources.isEmpty()) SettingsNote("暂未找到其他片源")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SettingsAction("返回", Modifier.weight(1f).pageFocus(true), onClick = close)
            if (discovery.limit < siteCount) SettingsAction("继续查找", Modifier.weight(1f),
                enabled = !discovery.running) { discovery.more(siteCount) }
        }
        LazyColumn(Modifier.weight(1f, fill = false), state = listState,
            verticalArrangement = Arrangement.spacedBy(5.dp)) {
            items(discovery.resources, key = { "${it.snapshot.id}:${it.film.id}" }) { resource ->
                SettingsAction(resource.film.title, detail = resource.site.name, selected = resource.key == selected) {
                    select(resource)
                }
            }
        }
    }
}
