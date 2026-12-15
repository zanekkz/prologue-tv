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
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.Text
import dev.prologue.DetailCredits
import dev.prologue.DetailMetadata
import dev.prologue.TmdbArtworkSet
import dev.prologue.TmdbImage
import dev.prologue.navigation.pageFocus

private val ArchiveBackground = Color(0xFF111419)
private val ArchiveInk = Color(0xFFF1F0EE)
private val ArchiveQuiet = Color(0xFFB7B8BF)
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
    close: () -> Unit,
) {
    Dialog(onDismissRequest = close, properties = FullScreenDialog) {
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
                        .56f to ArchiveBackground.copy(alpha = .64f),
                        1f to ArchiveBackground.copy(alpha = .25f),
                    )))
                    Box(Modifier.matchParentSize().background(Brush.verticalGradient(
                        0f to ArchiveBackground.copy(alpha = .12f),
                        .34f to ArchiveBackground.copy(alpha = .27f),
                        .74f to ArchiveBackground.copy(alpha = .84f),
                        1f to ArchiveBackground,
                    )))
                }
            }
            Column(Modifier.fillMaxSize().contentArrival("archive").padding(horizontal = 56.dp, vertical = 22.dp)) {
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
                        .padding(top = 18.dp, bottom = 28.dp),
                    verticalArrangement = Arrangement.spacedBy(28.dp),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(title, color = ArchiveInk, fontSize = PrologueTokens.ContentTitle, lineHeight = 40.sp, fontWeight = FontWeight.SemiBold)
                        metadata?.originalTitle?.takeIf { it.isNotBlank() && !it.equals(title, true) }?.let {
                            Text(it, color = ArchiveQuiet, fontSize = 15.sp)
                        }
                        val facts = metadata?.facts.orEmpty()
                        if (facts.isNotEmpty()) ArchiveFacts(facts, Modifier.padding(top = 9.dp))
                        else if (fallbackFacts.isNotBlank()) Text(fallbackFacts, color = ArchiveQuiet, fontSize = PrologueTokens.Body)
                    }
                    val overview = metadata?.overview.orEmpty().ifBlank { summary }
                    if (overview.isNotBlank()) ArchiveReadingSection("剧情简介", overview)
                    credits?.let { people ->
                        if (people.cast.isNotEmpty() || people.directors.isNotEmpty() || people.writers.isNotEmpty()) {
                            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                ArchiveHeading("主创与演员")
                                ArchiveFacts(listOf("导演" to people.directors.joinToString("、"),
                                    "编剧" to people.writers.joinToString("、")).filter { it.second.isNotEmpty() })
                                if (people.cast.isNotEmpty()) LazyRow(
                                    Modifier.fillMaxWidth().focusGroup(),
                                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                                ) {
                                    itemsIndexed(people.cast, key = { _, person -> "${person.id}:${person.name}" }) { _, person ->
                                        var focused by remember { mutableStateOf(false) }
                                        Column(Modifier.width(104.dp).onFocusChanged { focused = it.isFocused }.focusable(),
                                            verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            Box(Modifier.fillMaxWidth().aspectRatio(4f / 5f).clip(PrologueTokens.ControlShape)
                                                .background(Color.White.copy(alpha = .075f))) {
                                                Artwork("", 224, Modifier.matchParentSize(), preferred = person.profile)
                                                if (focused) Box(Modifier.matchParentSize()
                                                    .border(PrologueTokens.FocusBorder, PrologueTokens.FocusOutline, PrologueTokens.ControlShape))
                                            }
                                            Text(person.name, color = ArchiveInk, fontSize = PrologueTokens.Body, lineHeight = 18.sp,
                                                minLines = 2, maxLines = 2, overflow = TextOverflow.Ellipsis)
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
            if (image != null) Dialog(onDismissRequest = dismiss, properties = FullScreenDialog) {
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
    Column(Modifier.widthIn(max = 590.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
        ArchiveHeading(title)
        text.lines().filter(String::isNotBlank).forEach { paragraph ->
            var focused by remember { mutableStateOf(false) }
            Text(paragraph, Modifier.onFocusChanged { focused = it.isFocused }.focusable(),
                color = if (focused) ArchiveInk else ArchiveInk.copy(alpha = .88f),
                fontSize = PrologueTokens.Control, lineHeight = 26.sp)
        }
    }
}

@Composable
private fun ArchiveFacts(fields: List<Pair<String, String>>, modifier: Modifier = Modifier, columns: Int = 3) {
    if (fields.isEmpty()) return
    Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        fields.chunked(columns).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(22.dp)) {
                row.forEach { (label, value) ->
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(label, color = ArchiveQuiet, fontSize = PrologueTokens.Caption)
                        Text(value, color = ArchiveInk, fontSize = PrologueTokens.Body, lineHeight = 20.sp)
                    }
                }
                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun ArchiveHeading(title: String) {
    Text(title, color = ArchiveInk, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
}

@Composable
private fun ArchiveBack(modifier: Modifier, close: () -> Unit) {
    MistButton(close, modifier, role = MistRole.Tertiary) {
        Icon(painterResource(R.drawable.ic_action_back), null, Modifier.size(PrologueTokens.AuxiliaryIcon))
        Spacer(Modifier.width(PrologueTokens.Space4))
        Text("返回", fontSize = PrologueTokens.ButtonText)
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
