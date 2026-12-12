package com.deskdeck.app.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.ui.draw.alpha
import com.deskdeck.app.data.DisplaySettingsRepository
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material.icons.rounded.StayCurrentLandscape
import androidx.compose.material.icons.rounded.StayCurrentPortrait
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.border
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deskdeck.app.actions.Outcome
import com.deskdeck.app.actions.PhoneActions
import com.deskdeck.app.data.LayoutRepository
import com.deskdeck.app.model.DeckLayout
import com.deskdeck.app.model.GridSize
import com.deskdeck.app.model.Tile
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DriveFileRenameOutline
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.key
import com.deskdeck.app.net.ConnectionManager
import com.deskdeck.app.net.PcStatus
import com.deskdeck.app.net.PcControl
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** A short message after a tap. */
data class Feedback(val id: Long, val outcome: Outcome, val page: Int?, val tileIndex: Int?)

/** Hooks for clipboard sync that need Android's clipboard (provided by the app). */
interface ClipboardHooks {
    val fromPc: kotlinx.coroutines.flow.StateFlow<String?>
    fun setSync(on: Boolean)
    suspend fun sendNow(): String?
}

/** Pager pages: 0 = PC stats (swipe right from Home to see it), 1 = Home, then the tile pages. */
const val STATS_PAGE = 0
const val HOME_PAGE = 1
const val FIRST_TILE_PAGE = 2

@Composable
fun DeskDeckRoot(
    layouts: LayoutRepository, connection: ConnectionManager, display: DisplaySettingsRepository, requestLocalNetwork: () -> Unit,
    clipboard: ClipboardHooks? = null, startPage: Int = HOME_PAGE, startEditing: Boolean = false,
    drag: TileDragState = remember { TileDragState() },
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val layout by layouts.layout.collectAsState()
    val status by connection.status.collectAsState()
    val settings by display.settings.collectAsState()
    var showClockOptions by rememberSaveable { mutableStateOf(false) }
    var editMode by rememberSaveable { mutableStateOf(startEditing) }
    var editingPage by rememberSaveable { mutableStateOf(-1) }
    var editingIndex by rememberSaveable { mutableStateOf(-1) }
    var showPc by rememberSaveable { mutableStateOf(false) }
    var showFiles by rememberSaveable { mutableStateOf(false) }
    var showClipboard by rememberSaveable { mutableStateOf(false) }
    val stats by connection.stats.collectAsState()
    val transfers by connection.transfers.collectAsState()
    var confirmReset by remember { mutableStateOf(false) }
    var pageDialog by remember { mutableStateOf<PageDialog?>(null) }
    var feedback by remember { mutableStateOf<Feedback?>(null) }
    val pcAvailable = status is PcStatus.Connected
    val live by connection.live.collectAsState()
    val artBytes by connection.art.collectAsState()
    val art = rememberArt(artBytes)
    val pager = rememberPagerState(initialPage = startPage) { layout.pageCount + FIRST_TILE_PAGE }
    drag.edgeZone = with(LocalDensity.current) { 44.dp.toPx() }
    drag.visiblePage = { pager.currentPage - FIRST_TILE_PAGE }
    drag.onDrop = { from, to ->
        layouts.update { it.swap(from.page, from.index, to.page, to.index) }
        if (from.page != to.page) {
            val name = layouts.layout.value.pages.getOrNull(to.page)?.name?.ifBlank { null } ?: "page ${to.page + 1}"
            feedback = Feedback(System.nanoTime(), Outcome.Info("Moved to $name"), null, null)
        }
    }
    // Holding a tile at the left or right edge turns to the previous or next tile page (never to Home or PC stats).
    LaunchedEffect(drag.edge, drag.active) {
        if (!drag.active || drag.edge == 0) return@LaunchedEffect
        delay(550)
        while (drag.active) {
            val next = pager.currentPage + drag.edge
            if (next < FIRST_TILE_PAGE || next >= FIRST_TILE_PAGE + layouts.layout.value.pageCount) break
            pager.animateScrollToPage(next)
            drag.refreshTarget()
            delay(950)
        }
    }
    val onHome = pager.currentPage == HOME_PAGE
    val onTiles = pager.currentPage >= FIRST_TILE_PAGE
    val currentPage = (pager.currentPage - FIRST_TILE_PAGE).coerceIn(0, layout.pageCount - 1)
    // The PC only measures its stats while this page is on screen.
    val statsShowing = pager.currentPage == STATS_PAGE
    LaunchedEffect(statsShowing) { connection.setStatsVisible(statsShowing) }

    fun show(outcome: Outcome, page: Int?, tile: Int?) { feedback = Feedback(System.nanoTime(), outcome, page, tile) }

    fun control(c: PcControl, quiet: Boolean = false) {
        scope.launch {
            val r = connection.control(c)
            if (!r.accepted && r.status != "duplicate") show(Outcome.Failed(r.detail.ifBlank { "The PC couldn't do that" }), null, null)
            else if (!quiet && c is PcControl.Media && r.detail.isNotBlank() && r.detail.startsWith("Restarted")) show(Outcome.Info(r.detail), null, null)
        }
    }

    fun onTap(page: Int, index: Int, tile: Tile) {
        // Empty tiles open the editor straight away, so adding a shortcut is one tap.
        if (editMode || tile.action == null) { editingPage = page; editingIndex = index; return }
        val action = tile.action
        when {
            !action.runsOnPc -> show(PhoneActions.run(context, action), page, index)
            !pcAvailable -> show(Outcome.Failed("PC not connected. Nothing was sent."), page, index)
            else -> scope.launch {
                val r = connection.send(action)
                show(
                    when {
                        r.accepted -> Outcome.Done(r.detail.ifBlank { "Sent to PC" })
                        r.status == "duplicate" -> Outcome.Info(r.detail)
                        else -> Outcome.Failed(r.detail.ifBlank { "The PC couldn't run it" })
                    },
                    page, index,
                )
            }
        }
    }

    Box(Modifier.fillMaxSize().onGloballyPositioned { drag.host = it }) {
        GlassBackground(LocalGlassQuality.current, settings.motion)
        BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding().padding(14.dp)) {
            val landscape = maxWidth > maxHeight
            val grid = layout.grid.forOrientation(landscape)
            Column(Modifier.fillMaxSize()) {
                TopBar(
                    status, editMode, showTime = !onHome, onStatus = { showPc = true }, onEdit = { editMode = !editMode },
                    clipboardOn = settings.clipboardSync, onClipboard = { showClipboard = true },
                    transferring = transfers.any { it.active }, onFiles = { showFiles = true },
                    portrait = settings.portrait, onRotate = { display.update { it.copy(portrait = !it.portrait) } },
                    compact = !landscape,
                )
                AnimatedVisibility(editMode && onTiles, enter = fadeIn() + slideInVertically { -it / 2 }, exit = fadeOut()) {
                    EditTools(
                        layout = layout,
                        page = currentPage,
                        onGrid = { pageDialog = PageDialog.Grid },
                        onAddPage = {
                            layouts.update { it.addPage("Page ${it.pageCount + 1}") }
                            scope.launch { delay(80); pager.animateScrollToPage(layouts.layout.value.pageCount + FIRST_TILE_PAGE - 1) }
                        },
                        onRename = { pageDialog = PageDialog.Rename(currentPage) },
                        onDelete = { pageDialog = PageDialog.Delete(currentPage) },
                        onReset = { confirmReset = true },
                    )
                }
                HorizontalPager(
                    pager,
                    Modifier.weight(1f).fillMaxWidth().testTag("pager").onGloballyPositioned { c ->
                        drag.host?.let { h -> if (h.isAttached && c.isAttached) drag.area = h.localBoundingBoxOf(c) }
                    },
                    pageSpacing = 16.dp,
                    key = { when (it) { STATS_PAGE -> "stats"; HOME_PAGE -> "home"; else -> layout.pages.getOrNull(it - FIRST_TILE_PAGE)?.id ?: it } },
                    // While a tile is dragged every page stays ready, so the tile can travel across pages.
                    beyondViewportPageCount = if (drag.active) layout.pageCount + FIRST_TILE_PAGE else 0,
                    userScrollEnabled = !drag.active,
                ) { p ->
                    if (p == STATS_PAGE) {
                        StatsPage(stats, pcAvailable, (status as? PcStatus.Connected)?.pcName, Modifier.fillMaxSize())
                    } else if (p == HOME_PAGE) {
                        val pcName = (status as? PcStatus.Connected)?.pcName
                        val media: @Composable (Modifier) -> Unit = { m ->
                            MediaCard(live, art, pcName, pcAvailable, onMedia = { control(PcControl.Media(it)) }, onSeek = { control(PcControl.Seek(it), quiet = true) }, modifier = m)
                        }
                        val controls: @Composable (Modifier) -> Unit = { m ->
                            PcControlsCard(
                                live, pcAvailable,
                                onVolume = { control(PcControl.Volume(it), quiet = true) },
                                onBrightness = { control(PcControl.Brightness(it), quiet = true) },
                                onMute = { control(PcControl.Media("mute"), quiet = true) },
                                modifier = m,
                            )
                        }
                        if (landscape) {
                            Row(Modifier.fillMaxSize().testTag("home-page")) {
                                ClockArea(settings, editMode, { showClockOptions = true }, Modifier.weight(0.40f).fillMaxHeight())
                                Spacer(Modifier.width(16.dp))
                                Column(Modifier.weight(0.60f).fillMaxHeight()) {
                                    media(Modifier.weight(0.64f).fillMaxWidth())
                                    Spacer(Modifier.height(10.dp))
                                    controls(Modifier.weight(0.36f).fillMaxWidth())
                                }
                            }
                        } else {
                            Column(Modifier.fillMaxSize().testTag("home-page")) {
                                ClockArea(settings, editMode, { showClockOptions = true }, Modifier.weight(0.40f).fillMaxWidth())
                                media(Modifier.weight(0.36f).fillMaxWidth())
                                Spacer(Modifier.height(10.dp))
                                controls(Modifier.weight(0.24f).fillMaxWidth())
                            }
                        }
                    } else {
                        val page = layout.pages.getOrNull(p - FIRST_TILE_PAGE) ?: return@HorizontalPager
                        TileGrid(p - FIRST_TILE_PAGE, page.tiles, grid.columns, pcAvailable, editMode, feedback, settings.motion, ::onTap, Modifier.fillMaxSize(), live = live, drag = drag)
                    }
                }
                PageIndicator(layout, pager.currentPage, onSelect = { scope.launch { pager.animateScrollToPage(it) } })
            }
        }
        FeedbackBar(feedback, onDone = { if (feedback?.id == it) feedback = null }, Modifier.align(Alignment.BottomCenter))
        if (drag.active && drag.edge != 0) {
            val next = pager.currentPage + drag.edge
            if (next >= FIRST_TILE_PAGE && next < FIRST_TILE_PAGE + layout.pageCount) EdgeHint(drag)
        }
        DraggedTile(drag) { t ->
            TileView(t, drag.source?.index ?: 0, pcAvailable, editMode = true, flash = Flash.None, flashId = 0L, motion = false, onClick = {}, modifier = Modifier.fillMaxSize())
        }
    }

    if (editingPage in layout.pages.indices && editingIndex in layout.page(editingPage).tiles.indices) {
        val p = editingPage
        val i = editingIndex
        TileEditor(
            tile = layout.tile(p, i),
            index = i,
            tileCount = layout.page(p).tiles.size,
            status = status,
            onDismiss = { editingPage = -1; editingIndex = -1 },
            onSave = { newIndex, newTile ->
                layouts.update { it.move(p, i, newIndex, newTile) }
                editingPage = -1; editingIndex = -1
            },
        )
    }
    when (val d = pageDialog) {
        PageDialog.Grid -> GridDialog(layout.grid, onPick = { g ->
            var ok = true
            layouts.update { l -> l.withGrid(g) ?: l.also { ok = false } }
            if (!ok) show(Outcome.Failed("Too many shortcuts for that grid. Clear some tiles first."), null, null)
            pageDialog = null
        }, onClose = { pageDialog = null })
        is PageDialog.Rename -> RenameDialog(layout.page(d.page).name, onSave = { n -> layouts.update { it.renamePage(d.page, n) }; pageDialog = null }, onClose = { pageDialog = null })
        is PageDialog.Delete -> {
            val pg = layout.page(d.page)
            val used = pg.tiles.count { !it.isEmpty }
            AlertDialog(
                onDismissRequest = { pageDialog = null },
                title = { Text("Delete \"${pg.name.ifBlank { "Page ${d.page + 1}" }}\"?") },
                text = { Text(if (used == 0) "This page is empty." else "Its $used shortcut${if (used > 1) "s" else ""} will be removed. This can't be undone.") },
                confirmButton = { TextButton(onClick = { layouts.update { it.deletePage(d.page) }; pageDialog = null }, modifier = Modifier.testTag("confirm-delete-page")) { Text("Delete") } },
                dismissButton = { TextButton(onClick = { pageDialog = null }) { Text("Cancel") } },
            )
        }
        null -> Unit
    }
    if (showClockOptions) ClockEditor(settings, onChange = { n -> display.update { n } }, onClose = { showClockOptions = false })
    if (showPc) PcPanel(connection, status, requestLocalNetwork, onClose = { showPc = false })
    if (showClipboard) {
        val fromPc by (clipboard?.fromPc ?: remember { kotlinx.coroutines.flow.MutableStateFlow<String?>(null) }).collectAsState()
        ClipboardSheet(
            on = settings.clipboardSync, connected = pcAvailable, fromPc = fromPc,
            onToggle = { on -> clipboard?.setSync(on) ?: run { display.update { it.copy(clipboardSync = on) }; connection.setClipboardSync(on) } },
            onSendNow = { clipboard?.sendNow() ?: "Not available here." },
            onClose = { showClipboard = false },
        )
    }
    if (showFiles) {
        val ctx = androidx.compose.ui.platform.LocalContext.current
        val wifi = remember(pcAvailable) { runCatching { com.deskdeck.app.files.wifiLinkSummary(ctx) }.getOrNull() }
        val speedTest by connection.speedTest.collectAsState()
        val controls = remember(connection) {
            object : TransferControls {
                override fun pause(id: String) = connection.pauseTransfer(id)
                override fun resume(id: String) = connection.resumeTransfer(id)
                override fun cancel(id: String) = connection.cancelTransfer(id)
            }
        }
        FilesSheet(transfers, if (pcAvailable) connection.fileTransferBlocker() else "Connect to your PC first.",
            onSend = { connection.sendFiles(it) }, onClear = { connection.clearFinishedTransfers() }, onClose = { showFiles = false },
            controls = controls, wifi = wifi, speed = speedTest, onSpeedTest = { connection.runSpeedTest() })
    }
    if (confirmReset) {
        AlertDialog(
            onDismissRequest = { confirmReset = false },
            title = { Text("Restore starter tiles?") },
            text = { Text("This puts the starter shortcuts back on the first page. Other pages and your PC pairing are kept.") },
            confirmButton = { TextButton(onClick = { layouts.resetToDefaults(); confirmReset = false }) { Text("Restore") } },
            dismissButton = { TextButton(onClick = { confirmReset = false }) { Text("Cancel") } },
        )
    }
}

private sealed interface PageDialog {
    data object Grid : PageDialog
    data class Rename(val page: Int) : PageDialog
    data class Delete(val page: Int) : PageDialog
}

@Composable
private fun EditTools(layout: DeckLayout, page: Int, onGrid: () -> Unit, onAddPage: () -> Unit, onRename: () -> Unit, onDelete: () -> Unit, onReset: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        PillButton(Icons.Rounded.GridView, "Grid ${layout.grid.label}", onGrid, Modifier.testTag("edit-grid"))
        if (layout.canAddPage()) PillButton(Icons.Rounded.Add, "Page", onAddPage, Modifier.testTag("add-page"))
        PillButton(Icons.Rounded.DriveFileRenameOutline, "Rename", onRename, Modifier.testTag("rename-page"))
        if (layout.pageCount > 1) PillButton(Icons.Rounded.DeleteOutline, "Delete page", onDelete, Modifier.testTag("delete-page"))
        PillButton(Icons.Rounded.RestartAlt, "Starter tiles", onReset)
        Text(
            "Hold and drag a tile to move it",
            color = Palette.textDim, fontSize = 13.sp, maxLines = 1, modifier = Modifier.align(Alignment.CenterVertically).padding(start = 4.dp),
        )
    }
}

@Composable
private fun PageIndicator(layout: DeckLayout, current: Int, onSelect: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        val name = when (current) { STATS_PAGE -> "PC stats"; HOME_PAGE -> "Home"; else -> layout.page(current - FIRST_TILE_PAGE).name.ifBlank { "Page ${current - 1}" } }
        AnimatedContent(name, transitionSpec = { fadeIn(tween(250)) togetherWith fadeOut(tween(150)) }, label = "page-name") {
            Text(it, color = Palette.textDim, fontSize = 13.sp, modifier = Modifier.padding(end = 10.dp).testTag("page-name"))
        }
        repeat(layout.pageCount + FIRST_TILE_PAGE) { i ->
            val w by animateDpAsState(if (i == current) 18.dp else 7.dp, spring(dampingRatio = 0.6f), label = "dot")
            Box(
                Modifier.padding(horizontal = 3.dp).size(width = w, height = 7.dp).clip(RoundedCornerShape(50))
                    .background(if (i == current) Palette.text else Palette.text.copy(alpha = 0.3f)).clickable { onSelect(i) }.testTag("page-dot-$i"),
            )
        }
    }
}

@Composable
private fun GridDialog(current: GridSize, onPick: (GridSize) -> Unit, onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Grid size") },
        text = {
            Column {
                Text("Columns × rows on each page. In landscape they swap. Shortcuts that no longer fit move to the next free spot.", fontSize = 14.sp)
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GridSize.PRESETS.forEach { g ->
                        FilterChip(selected = g == current, onClick = { onPick(g) }, label = { Text(g.label) }, modifier = Modifier.testTag("grid-${g.columns}x${g.rows}"))
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("Close") } },
    )
}

@Composable
private fun RenameDialog(current: String, onSave: (String) -> Unit, onClose: () -> Unit) {
    var name by remember { mutableStateOf(current) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Page name") },
        text = {
            OutlinedTextField(name, { name = it.take(DeckLayout.MAX_PAGE_NAME) }, singleLine = true, label = { Text("Name") }, modifier = Modifier.testTag("page-name-field"))
        },
        confirmButton = { TextButton(onClick = { onSave(name) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onClose) { Text("Cancel") } },
    )
}

@Composable
private fun TopBar(
    status: PcStatus, editMode: Boolean, showTime: Boolean, onStatus: () -> Unit, onEdit: () -> Unit,
    clipboardOn: Boolean = false, onClipboard: () -> Unit = {}, transferring: Boolean = false, onFiles: () -> Unit = {},
    portrait: Boolean = false, onRotate: () -> Unit = {}, compact: Boolean = false,
) {
    val quality = LocalGlassQuality.current
    Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (showTime) {
            val c = rememberClockState()
            val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales.get(0)
            Text(
                c.now.format(java.time.format.DateTimeFormatter.ofPattern(if (c.is24) "HH:mm" else "h:mm a", locale)),
                color = Palette.text, fontSize = if (compact) 19.sp else 22.sp, fontWeight = FontWeight.Medium,
                modifier = Modifier.padding(start = 4.dp, end = if (compact) 10.dp else 14.dp).testTag("mini-clock"),
            )
        }
        val (dot, text) = statusLine(status)
        // Upright next to the small clock there's no room for the PC's name: show the coloured dot alone
        // (tap it for the PC panel). The name is back on Home, where the big clock replaces the small one.
        val dotOnly = compact && showTime
        Row(
            Modifier.weight(1f, fill = false).glass(dot, RoundedCornerShape(50), quality, 0.5f).clickable(onClickLabel = text, onClick = onStatus)
                .let { if (dotOnly) it.semantics { contentDescription = text } else it }
                .testTag("pc-status").padding(horizontal = if (dotOnly) 9.dp else 14.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            StatusDot(dot, busy = status is PcStatus.Connecting || status is PcStatus.Pairing, live = status is PcStatus.Connected)
            if (!dotOnly) AnimatedContent(text, transitionSpec = { fadeIn(tween(300)) togetherWith fadeOut(tween(200)) }, label = "status") {
                Text(it, color = Palette.text, fontSize = 14.sp, modifier = Modifier.padding(start = 8.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Spacer(Modifier.weight(0.01f).width(8.dp))
        // Upright there's less room, so the buttons show icons only.
        val gap = if (compact) 6.dp else 8.dp
        PillButton(if (editMode) Icons.Rounded.Check else Icons.Rounded.Edit, if (editMode) "Done" else "Edit", onEdit, Modifier.testTag("edit-toggle"), showLabel = !compact)
        Spacer(Modifier.width(gap))
        PillButton(
            Icons.Rounded.ContentPaste, "Clipboard", onClipboard, Modifier.testTag("clipboard-button"),
            iconTint = if (clipboardOn) Palette.yellow else Palette.text, badge = if (clipboardOn) Palette.green else null, showLabel = !compact,
        )
        Spacer(Modifier.width(gap))
        PillButton(Icons.Rounded.SwapVert, "Files", onFiles, Modifier.testTag("files-button"), iconTint = if (transferring) Palette.yellow else Palette.text, badge = if (transferring) Palette.yellow else null, showLabel = !compact)
        Spacer(Modifier.width(gap))
        PillButton(
            if (portrait) Icons.Rounded.StayCurrentLandscape else Icons.Rounded.StayCurrentPortrait,
            if (portrait) "Switch to landscape" else "Switch to portrait", onRotate, Modifier.testTag("rotate-button"), showLabel = false,
        )
    }
}

@Composable
fun PillButton(
    icon: ImageVector, label: String, onClick: () -> Unit, modifier: Modifier = Modifier, iconTint: Color = Palette.text, badge: Color? = null,
    showLabel: Boolean = true,
) {
    Row(
        modifier.glass(Palette.glass, RoundedCornerShape(50), LocalGlassQuality.current, 0.6f).clickable(onClickLabel = label, onClick = onClick)
            .padding(horizontal = if (showLabel) 14.dp else 11.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box {
            Icon(icon, contentDescription = if (showLabel) null else label, tint = iconTint, modifier = Modifier.size(18.dp))
            if (badge != null) Box(Modifier.align(Alignment.TopEnd).offset(x = 3.dp, y = (-2).dp).size(7.dp).clip(CircleShape).background(badge))
        }
        if (showLabel) Text(label, color = Palette.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 6.dp))
    }
}

fun statusLine(s: PcStatus): Pair<Color, String> = when (s) {
    PcStatus.NotPaired -> Palette.neutral to "PC: not paired"
    is PcStatus.Pairing -> Palette.warn to "Pairing with ${s.target}…"
    is PcStatus.Connecting -> Palette.warn to "Connecting to ${s.pcName}…"
    is PcStatus.Connected -> Palette.ok to "${s.pcName} · ${s.transport.label}"
    is PcStatus.Disconnected -> Palette.bad to "${s.pcName} disconnected"
    is PcStatus.Error -> Palette.bad to "${s.pcName}: needs attention"
}

@Composable
private fun TileGrid(page: Int, tiles: List<Tile>, columns: Int, pcAvailable: Boolean, editMode: Boolean, feedback: Feedback?, motion: Boolean, onTap: (Int, Int, Tile) -> Unit, modifier: Modifier, live: com.deskdeck.app.net.PcLive? = null, drag: TileDragState? = null) {
    val rows = tiles.chunked(columns)
    val gap = if (rows.size >= 4 || columns >= 4) 8.dp else 12.dp
    Column(modifier, verticalArrangement = Arrangement.spacedBy(gap)) {
        rows.forEachIndexed { r, row ->
            Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
                row.forEachIndexed { c, tile ->
                    val index = r * columns + c
                    val mine = feedback?.page == page && feedback.tileIndex == index
                    val flash = if (mine) when (feedback!!.outcome) {
                        is Outcome.Done -> Flash.Good
                        is Outcome.Failed -> Flash.Bad
                        is Outcome.Info -> Flash.None
                    } else Flash.None
                    val lastTap = if (mine) when (feedback!!.outcome) { is Outcome.Done -> true; is Outcome.Failed -> false; is Outcome.Info -> null } else null
                    val state = com.deskdeck.app.model.TileStates.of(tile.action, live, pcAvailable, lastTap)
                    key(tile.id) {
                        val slot = Slot(page, index)
                        val lifted = drag?.source == slot
                        val target = drag?.active == true && !lifted && drag.target == slot
                        val m = Modifier.weight(1f).fillMaxHeight()
                            .then(if (drag != null) Modifier.draggableTile(drag, slot, tile, enabled = editMode) else Modifier)
                            // The lifted tile leaves a faint outline; the spot it would land on lights up.
                            .graphicsLayer { alpha = if (lifted) 0.25f else 1f }
                            .then(if (target) Modifier.border(2.dp, Palette.yellow, RoundedCornerShape(22.dp)) else Modifier)
                            .then(if (target) Modifier.testTag("drop-target") else Modifier)
                        TileView(tile, index, pcAvailable, editMode, flash, if (mine) feedback!!.id else 0L, motion,
                            onClick = { onTap(page, index, tile) }, modifier = m, state = state)
                    }
                }
                // Keep cells the same width on a short last row.
                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun FeedbackBar(feedback: Feedback?, onDone: (Long) -> Unit, modifier: Modifier) {
    LaunchedEffect(feedback?.id) {
        val id = feedback?.id ?: return@LaunchedEffect
        delay(if (feedback.outcome is Outcome.Failed) 4_500 else 3_000)
        onDone(id)
    }
    AnimatedVisibility(
        feedback != null, modifier.padding(16.dp),
        enter = slideInVertically(spring(dampingRatio = 0.6f, stiffness = Spring.StiffnessMediumLow)) { it } + fadeIn(),
        exit = slideOutVertically(tween(250)) { it } + fadeOut(),
    ) {
        val o = feedback?.outcome ?: return@AnimatedVisibility
        val (color, icon) = when (o) {
            is Outcome.Done -> Palette.ok to Icons.Rounded.Check
            is Outcome.Failed -> Palette.bad to Icons.Rounded.ErrorOutline
            is Outcome.Info -> Palette.neutral to Icons.Rounded.Info
        }
        Row(
            Modifier.clip(RoundedCornerShape(16.dp)).background(Color(0xF0101010)).glass(color, RoundedCornerShape(16.dp), LocalGlassQuality.current, 0.5f)
                .padding(horizontal = 16.dp, vertical = 12.dp).testTag("feedback"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(20.dp))
            Text(o.message, color = Palette.text, fontSize = 15.sp, modifier = Modifier.padding(start = 10.dp), maxLines = 3, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Pulses while connecting, breathes softly while connected. */
@Composable
private fun StatusDot(color: Color, busy: Boolean, live: Boolean) {
    val t = rememberInfiniteTransition(label = "dot")
    val p by t.animateFloat(0f, 1f, infiniteRepeatable(tween(if (busy) 900 else 2400, easing = LinearEasing), RepeatMode.Restart), label = "p")
    Canvas(Modifier.size(18.dp)) {
        val c = center
        val r = size.minDimension / 2f
        if (busy || live) {
            val ring = r * (0.45f + 0.55f * p)
            drawCircle(color.copy(alpha = (1f - p) * if (busy) 0.6f else 0.35f), ring, c)
        }
        drawCircle(color, r * 0.42f, c)
    }
}

/** Shows which way the page will turn while a dragged tile rests at the edge. */
@Composable
private fun EdgeHint(drag: TileDragState) {
    val density = LocalDensity.current
    val a = drag.area
    val w = 56.dp
    val wPx = with(density) { w.toPx() }
    val left = drag.edge < 0
    Box(
        Modifier
            .graphicsLayer { translationX = if (left) a.left else a.right - wPx; translationY = a.top }
            .size(w, with(density) { a.height.toDp() })
            .background(Brush.horizontalGradient(if (left) listOf(Palette.yellow.copy(alpha = 0.28f), Color.Transparent) else listOf(Color.Transparent, Palette.yellow.copy(alpha = 0.28f)))),
        contentAlignment = Alignment.Center,
    ) {
        Icon(if (left) Icons.Rounded.ChevronLeft else Icons.Rounded.ChevronRight, contentDescription = null, tint = Palette.yellow, modifier = Modifier.size(32.dp))
    }
}
