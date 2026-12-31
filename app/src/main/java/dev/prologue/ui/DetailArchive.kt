package dev.prologue.ui

import androidx.tv.material3.Icon
import androidx.compose.ui.res.painterResource
import dev.prologue.R

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.input.key.onPreviewKeyEvent
import android.view.KeyEvent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.Text
import dev.prologue.DetailCredits
import dev.prologue.DetailMetadata
import dev.prologue.TmdbArtworkSet
import dev.prologue.TmdbImage
import dev.prologue.navigation.pageFocus

private val ArchiveBackground = Color(0xFF111214)
private val ArchiveInk = Color(0xFFF1F0EE)
private val ArchiveQuiet = Color(0xFFA9ABAD)
private val BackdropColor = ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(.58f) })
private val FullScreenDialog = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)

@Composable
internal fun DetailArchive(
    title: String,
    summary: String,
    fallbackFacts: String,
    artwork: TmdbArtworkSet?,
    metadata: DetailMetadata?,
    archiveKey: dev.prologue.TmdbId?,
    loadCredits: suspend () -> DetailCredits?,
    loadGallery: suspend () -> List<TmdbImage>,
    sharedBackdrop: android.graphics.Bitmap? = null,
    sharedLogo: android.graphics.Bitmap? = null,
    close: () -> Unit,
) {
    InterfaceDialog(onDismissRequest = close, properties = FullScreenDialog, panel = false) {
        val credits by produceState<DetailCredits?>(null, archiveKey) { value = loadCredits() }
        val gallery by produceState(emptyList<TmdbImage>(), archiveKey) { value = loadGallery() }
        var photoIndex by remember { mutableStateOf<Int?>(null) }
        var restorePhoto by remember { mutableStateOf<String?>(null) }
        val galleryScroll = rememberLazyListState()
        val restoreIndex = gallery.indexOfFirst { it.path == restorePhoto }.takeIf { it >= 0 }
        dev.prologue.navigation.RestoreListFocus(galleryScroll, restoreIndex, gallery.size)
        val backFocus = remember { FocusRequester() }
        val focusManager = LocalFocusManager.current
        var backFocused by remember { mutableStateOf(false) }
        val scroll = rememberScrollState()
        LaunchedEffect(backFocused) { if (backFocused) scroll.scrollTo(0) }
        val backdrop = artwork?.backdrop
        val backgroundImage by produceState(sharedBackdrop ?: backdrop?.let { ArtworkCache.memory(it, 1280) }, backdrop, sharedBackdrop) {
            value = sharedBackdrop ?: backdrop?.let { ArtworkCache.loadTmdb(it, 1280) }
        }
        Box(Modifier.fillMaxSize().navigationArrival("archive", overlay = true).background(ArchiveBackground)) {
            backgroundImage?.let { bitmap ->
                val image = remember(bitmap) { bitmap.asImageBitmap() }
                Box(Modifier.fillMaxWidth().fillMaxHeight(.66f).graphicsLayer {
                    alpha = (1f - scroll.value / 220.dp.toPx()).coerceIn(0f, 1f)
                }) {
                    Image(image, null, Modifier.matchParentSize(), contentScale = ContentScale.Crop,
                        alignment = Alignment.TopCenter, colorFilter = BackdropColor)
                    Box(Modifier.matchParentSize().background(Brush.horizontalGradient(
                        0f to ArchiveBackground.copy(alpha = .92f),
                        .56f to ArchiveBackground.copy(alpha = .61f),
                        1f to ArchiveBackground.copy(alpha = .39f),
                    )))
                    Box(Modifier.matchParentSize().background(Brush.verticalGradient(
                        0f to ArchiveBackground.copy(alpha = .12f),
                        .34f to ArchiveBackground.copy(alpha = .27f),
                        .74f to ArchiveBackground.copy(alpha = .84f),
                        1f to ArchiveBackground,
                    )))
                }
            }
            Column(Modifier.fillMaxSize().contentArrival("archive").padding(horizontal = 56.dp, vertical = 14.dp)) {
                ArchiveBack(Modifier.pageFocus(true, backFocus).onFocusChanged { backFocused = it.isFocused }, close)
                Column(
                    Modifier.weight(1f).fillMaxWidth().onPreviewKeyEvent { event ->
                        val key = event.nativeKeyEvent
                        if (key.keyCode != KeyEvent.KEYCODE_DPAD_UP || key.action != KeyEvent.ACTION_DOWN) {
                            false
                        } else {
                            if (!focusManager.moveFocus(FocusDirection.Up)) backFocus.requestFocus()
                            true
                        }
                    }.verticalScroll(scroll)
                        .padding(top = 8.dp, bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(13.dp),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (sharedLogo != null) {
                            LogoArtwork(sharedLogo, title, maxHeight = 50.dp)
                            Text(title, color = ArchiveQuiet, fontSize = 14.sp)
                        } else Text(title, color = ArchiveInk, fontSize = PrologueTokens.ContentTitle,
                            lineHeight = 32.sp, fontWeight = FontWeight.SemiBold)
                        val facts = metadata?.facts.orEmpty()
                        if (facts.isNotEmpty()) ArchiveFacts(facts)
                        else if (fallbackFacts.isNotBlank()) Text(fallbackFacts, color = ArchiveQuiet, fontSize = PrologueTokens.Body)
                    }
                    val overview = metadata?.overview.orEmpty().ifBlank { summary }
                    if (overview.isNotBlank()) ArchiveReadingSection("剧情简介", overview)
                    credits?.let { people ->
                        if (people.cast.isNotEmpty() || people.directors.isNotEmpty() || people.writers.isNotEmpty()) {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                ArchiveHeading("主创与演员")
                                val authors = listOf("导演" to people.directors, "编剧" to people.writers)
                                    .filter { it.second.isNotEmpty() }.joinToString("      ") { (role, names) ->
                                        "$role  ${names.joinToString("、")}"
                                    }
                                if (authors.isNotEmpty()) Text(authors, color = ArchiveQuiet,
                                    fontSize = PrologueTokens.Caption, lineHeight = 17.sp)
                                if (people.cast.isNotEmpty()) BoxWithConstraints(Modifier.fillMaxWidth()) {
                                    val slots = ((maxWidth + 14.dp) / 103.dp).toInt().coerceAtLeast(1)
                                    val portraitWidth = (maxWidth + 14.dp) / slots - 14.dp
                                    LazyRow(
                                        Modifier.fillMaxWidth().focusGroup(),
                                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                                    ) {
                                        itemsIndexed(people.cast, key = { _, person -> "${person.id}:${person.name}" }) { _, person ->
                                            var focused by remember { mutableStateOf(false) }
                                            Column(Modifier.width(portraitWidth).onFocusChanged { focused = it.isFocused }.focusable(),
                                                verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                                Box(Modifier.fillMaxWidth().aspectRatio(4f / 5f).clip(PrologueTokens.ControlShape)
                                                    .background(Color.White.copy(alpha = .075f))) {
                                                    Artwork("", 224, Modifier.matchParentSize(), preferred = person.profile)
                                                    if (focused) Box(Modifier.matchParentSize()
                                                        .border(PrologueTokens.FocusBorder, PrologueTokens.FocusOutline, PrologueTokens.ControlShape))
                                                }
                                                Text(person.name, color = ArchiveInk, fontSize = PrologueTokens.Body, lineHeight = 18.sp,
                                                    minLines = 1, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                                if (person.role.isNotBlank()) {
                                                    val role = remember(person.role) {
                                                        val roles = person.role.split(" / ", limit = 3)
                                                        roles.take(2).joinToString(" · ") + if (roles.size > 2) "…" else ""
                                                    }
                                                    Text(role, color = ArchiveQuiet, fontSize = PrologueTokens.Caption, lineHeight = 16.sp,
                                                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    if (gallery.isNotEmpty()) Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        ArchiveHeading("精彩剧照")
                        LazyRow(Modifier.fillMaxWidth().focusGroup(), state = galleryScroll, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                            itemsIndexed(gallery, key = { _, image -> image.path }) { index, image ->
                                val focus = Modifier.pageFocus(restorePhoto == image.path) { restorePhoto = null }
                                Box(focus.width(240.dp).aspectRatio(16f / 9f).archiveTarget("查看剧照 ${index + 1}") {
                                    photoIndex = index
                                }) {
                                    Artwork("", 480, Modifier.matchParentSize(), preferred = image)
                                }
                            }
                        }
                    }
                    val production = metadata?.production.orEmpty()
                    if (production.isNotEmpty()) Column(Modifier.focusable(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        ArchiveHeading("更多资料")
                        ArchiveFacts(production, columns = 2)
                    }
                }
            }
        }
        photoIndex?.let { index ->
            val image = gallery.getOrNull(index)
            val dismiss = { photoIndex = null; restorePhoto = image?.path }
            if (image != null) InterfaceDialog(onDismissRequest = dismiss, properties = FullScreenDialog, panel = false) {
                val bitmap by produceState<android.graphics.Bitmap?>(null, image) {
                    value = ArtworkCache.loadTmdb(image, 1280)
                }
                Box(Modifier.fillMaxSize().navigationArrival("archive photo", overlay = true).background(Color.Black)
                    .semantics { contentDescription = "剧照 ${index + 1}" }
                    .onPreviewKeyEvent { event ->
                        val key = event.nativeKeyEvent
                        val step = when (key.keyCode) {
                            KeyEvent.KEYCODE_DPAD_LEFT -> -1
                            KeyEvent.KEYCODE_DPAD_RIGHT -> 1
                            else -> return@onPreviewKeyEvent false
                        }
                        if (key.action == KeyEvent.ACTION_DOWN) {
                            photoIndex = ((photoIndex ?: index) + step).coerceIn(gallery.indices)
                        }
                        true
                    }) {
                    bitmap?.let {
                        Image(it.asImageBitmap(), null, Modifier.fillMaxSize(),
                            contentScale = ContentScale.Fit)
                    }
                    ArchiveBack(Modifier.align(Alignment.TopStart).padding(24.dp).pageFocus(true), dismiss)
                }
            }
        }
    }
}

@Composable
private fun ArchiveReadingSection(title: String, text: String) {
    Column(Modifier.widthIn(max = 580.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        ArchiveHeading(title)
        text.lines().filter(String::isNotBlank).flatMap { paragraph ->
            // Keep each D-pad reading stop smaller than a TV viewport.
            buildList {
                var offset = 0
                while (offset < paragraph.length) {
                    val limit = minOf(offset + 180, paragraph.length)
                    val stop = if (limit == paragraph.length) limit else {
                        val punctuation = paragraph.lastIndexOfAny(charArrayOf('。', '！', '？', '；', ' '), limit - 1)
                        when {
                            punctuation >= offset + 90 -> punctuation + 1
                            paragraph[limit - 1].isHighSurrogate() -> limit - 1
                            else -> limit
                        }
                    }
                    add(paragraph.substring(offset, stop))
                    offset = stop
                }
            }
        }.forEach { paragraph ->
            var focused by remember { mutableStateOf(false) }
            Text(paragraph, Modifier.onFocusChanged { focused = it.isFocused }.focusable(),
                color = if (focused) ArchiveInk else ArchiveInk.copy(alpha = .88f),
                fontSize = 16.5.sp, lineHeight = 23.sp)
        }
    }
}

@Composable
private fun ArchiveFacts(fields: List<Pair<String, String>>, modifier: Modifier = Modifier, columns: Int = 3) {
    if (fields.isEmpty()) return
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val count = if (maxWidth < 520.dp) minOf(columns, 2) else columns
        val gap = 18.dp
        val available = minOf(maxWidth, if (columns == 2) 680.dp else 550.dp) - gap * (count - 1)
        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            fields.chunked(count).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                    row.forEachIndexed { index, (label, value) ->
                        val share = if (count == 2) {
                            if (index == 0) .44f else .56f
                        } else when (index) { 0 -> .28f; 1 -> .40f; else -> .32f }
                        Column(Modifier.width(available * share)) {
                            Text(label, color = ArchiveQuiet, fontSize = PrologueTokens.Caption, lineHeight = 15.sp)
                            Text(if (label == "TMDB 评分") value.removePrefix("评分 ") else value,
                                color = ArchiveInk, fontSize = PrologueTokens.Body, lineHeight = 19.sp)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ArchiveHeading(title: String) {
    Text(title, color = ArchiveInk, fontSize = 18.5.sp, fontWeight = FontWeight.SemiBold)
}

@Composable
private fun ArchiveBack(modifier: Modifier, close: () -> Unit) {
    MistButton(close, modifier, role = MistRole.Tertiary, height = LocalDensity.current.compactBackHeight(), softFocus = true,
        containerColor = Color.Black.copy(alpha = .42f), focusedScale = 1.035f,
        padding = PaddingValues(horizontal = 12.dp)) {
        Icon(painterResource(R.drawable.ic_action_back), null, Modifier.size(PrologueTokens.AuxiliaryIcon))
        Spacer(Modifier.width(PrologueTokens.Space4))
        Text("返回", fontSize = tvControlText(PrologueTokens.ButtonText))
    }
}

@Composable
private fun Modifier.archiveTarget(label: String, onClick: () -> Unit): Modifier {
    var focused by remember { mutableStateOf(false) }
    return clip(PrologueTokens.ControlShape).background(Color.White.copy(alpha = .075f))
        .onFocusChanged { focused = it.isFocused }
        .then(if (focused) Modifier.border(PrologueTokens.FocusBorder, PrologueTokens.FocusOutline, PrologueTokens.ControlShape) else Modifier)
        .semantics { contentDescription = label }
        .clickable(role = Role.Button, onClick = onClick)
}
