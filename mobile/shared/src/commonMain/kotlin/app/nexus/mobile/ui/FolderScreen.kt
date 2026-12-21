package app.nexus.mobile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.nexus.mobile.api.FileEntry
import app.nexus.mobile.api.FolderEntry
import app.nexus.mobile.api.FolderListing
import app.nexus.mobile.api.MoveRequest
import app.nexus.mobile.api.describe
import app.nexus.mobile.api.NexusApi
import coil3.compose.AsyncImage
import kotlinx.coroutines.launch

private val SECTIONS = listOf("MOVIES" to "Movies", "SHOWS" to "TV Shows", "ANIME" to "Anime")

private fun sectionName(kind: String) = SECTIONS.firstOrNull { it.first == kind }?.second ?: kind

/**
 * Movies / TV Shows / Anime as they sit on disk: a folder's sub-folders as tiles and its video files as a numbered list in
 * file-manager order. Each folder is its own screen, so Back walks up the way it came.
 */
@Composable
fun FolderScreen(api: NexusApi, state: AppState, screen: Screen.Folder, refreshKey: Int) {
    val (load, retry) = rememberLoad(api, screen, refreshKey) { api.folder(screen.kind, screen.rootId, screen.path) }
    var notice by remember(screen) { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    fun move(request: MoveRequest, name: String) {
        scope.launch {
            notice = try {
                api.moveToSection(request)
                retry()
                if (request.kind == null) "“$name” is back in its library's section."
                else "Moved “$name” to ${sectionName(request.kind)}."
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                "Could not move it: ${e.describe()}"
            }
        }
    }
    LoadContent(load, retry) { listing ->
        FolderContent(listing, api, state, screen, notice, onDismissNotice = { notice = null }, onMove = ::move)
    }
}

@Composable
private fun FolderContent(
    listing: FolderListing,
    api: NexusApi,
    state: AppState,
    screen: Screen.Folder,
    notice: String?,
    onDismissNotice: () -> Unit,
    onMove: (MoveRequest, String) -> Unit,
) {
    fun openFolder(rootId: Long?, path: String?) {
        if (rootId == null) state.selectTab(Screen.Folder(screen.key, screen.title, screen.kind, null, null))
        else state.open(Screen.Folder(screen.key, screen.title, screen.kind, rootId, path))
    }

    LazyVerticalGrid(
        columns = GridCells.Adaptive(150.dp),
        contentPadding = PaddingValues(16.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        modifier = Modifier.fillMaxSize().statusBarsPadding(),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Breadcrumbs(screen.title, listing, ::openFolder)
        }
        notice?.let { text ->
            item(span = { GridItemSpan(maxLineSpan) }) {
                Row(
                    Modifier.fillMaxWidth().background(NexusColors.Surface, RoundedCornerShape(6.dp)).padding(start = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(text, fontSize = 13.sp, modifier = Modifier.weight(1f))
                    TextButton(onClick = onDismissNotice) { Text("✕", color = NexusColors.Muted) }
                }
            }
        }
        items(listing.folders, key = { "folder:${it.rootId}:${it.path}" }) { folder ->
            FolderTile(folder, api, screen.kind, onMove) { openFolder(folder.rootId, folder.path) }
        }
        if (listing.folders.isNotEmpty() && listing.files.isNotEmpty()) {
            item(span = { GridItemSpan(maxLineSpan) }) { Spacer(Modifier.size(4.dp)) }
        }
        listing.files.forEachIndexed { index, file ->
            item(key = "file:${file.fileId}") {
                FileTile(file, index + 1, api, screen.kind, onMove) { state.play(file.itemId, null, file.fileId) }
            }
        }
        if (listing.folders.isEmpty() && listing.files.isEmpty()) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Text(
                    if (screen.rootId == null) {
                        "No ${screen.title.lowercase()} yet. Add your ${screen.title.lowercase()} folder as a library " +
                            "on the server and it shows here folder by folder."
                    } else {
                        "This folder is empty."
                    },
                    color = NexusColors.Muted, modifier = Modifier.padding(top = 24.dp),
                )
            }
        }
    }
}

@Composable
private fun Breadcrumbs(title: String, listing: FolderListing, open: (Long?, String?) -> Unit) {
    if (listing.breadcrumbs.isEmpty()) {
        Text(title, fontSize = 28.sp, fontWeight = FontWeight.Bold)
        return
    }
    FlowRow(verticalArrangement = Arrangement.Center) {
        Text(title, fontSize = 22.sp, fontWeight = FontWeight.Bold, color = NexusColors.Muted,
            modifier = Modifier.clickable { open(null, null) })
        listing.breadcrumbs.forEachIndexed { i, crumb ->
            val last = i == listing.breadcrumbs.lastIndex
            Text("  ›  ", fontSize = 22.sp, color = NexusColors.Muted)
            Text(
                crumb.name, fontSize = 22.sp, fontWeight = FontWeight.Bold,
                color = if (last) NexusColors.Ink else NexusColors.Muted,
                modifier = if (last) Modifier else Modifier.clickable { open(crumb.rootId, crumb.path) },
            )
        }
    }
}

@Composable
private fun FolderTile(
    folder: FolderEntry,
    api: NexusApi,
    kind: String,
    onMove: (MoveRequest, String) -> Unit,
    onClick: () -> Unit,
) {
    Column(Modifier.clickable(onClick = onClick)) {
        Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(6.dp)).background(NexusColors.Surface2)) {
            Text(
                folder.name, color = NexusColors.Muted, fontSize = 12.sp, textAlign = TextAlign.Center,
                modifier = Modifier.align(Alignment.Center).padding(8.dp), maxLines = 3,
            )
            folder.thumbnailUrl?.let {
                AsyncImage(api.absolute(it), null, contentScale = ContentScale.Crop, alpha = 0.7f,
                    modifier = Modifier.fillMaxSize())
            }
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xB3000000)))))
            Row(
                Modifier.align(Alignment.TopStart).padding(6.dp)
                    .background(Color(0xB3000000), RoundedCornerShape(3.dp)).padding(horizontal = 5.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(NexusIcons.Folder, null, tint = Color.White, modifier = Modifier.size(13.dp))
                Spacer(Modifier.width(4.dp))
                Text("${folder.fileCount}", fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
            }
            if (folder.watchedCount > 0 && folder.fileCount > 0) {
                ProgressLine(folder.watchedCount.toFloat() / folder.fileCount, Modifier.align(Alignment.BottomCenter).padding(6.dp))
            }
            MoveMenu(
                kind, folder.moved, Modifier.align(Alignment.TopEnd),
            ) { target -> onMove(MoveRequest(root = folder.rootId, path = folder.path, kind = target), folder.name) }
        }
        Text(folder.name, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
        Text(
            join(
                if (folder.fileCount == 1) "1 file" else "${folder.fileCount} files",
                when (folder.watchedCount) {
                    0 -> null
                    folder.fileCount -> "watched"
                    else -> "${folder.watchedCount} watched"
                },
            ),
            fontSize = 11.sp, color = NexusColors.Muted, maxLines = 1,
        )
    }
}

@Composable
private fun FileTile(
    file: FileEntry,
    number: Int,
    api: NexusApi,
    kind: String,
    onMove: (MoveRequest, String) -> Unit,
    onClick: () -> Unit,
) {
    Column(Modifier.clickable(onClick = onClick)) {
        Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(6.dp)).background(NexusColors.Surface2)) {
            file.thumbnailUrl?.let {
                AsyncImage(api.absolute(it), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            }
            Icon(NexusIcons.Play, null, tint = Color.White, modifier = Modifier.align(Alignment.Center).size(28.dp))
            Text(
                "$number", fontSize = 11.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.align(Alignment.TopStart).padding(6.dp)
                    .background(Color(0xB3000000), RoundedCornerShape(3.dp)).padding(horizontal = 5.dp, vertical = 2.dp),
            )
            val duration = file.durationMs
            if (!file.played && file.positionMs > 0 && duration != null && duration > 0) {
                ProgressLine(file.positionMs.toFloat() / duration, Modifier.align(Alignment.BottomCenter).padding(6.dp))
            }
            MoveMenu(kind, file.moved, Modifier.align(Alignment.TopEnd)) { target ->
                onMove(MoveRequest(fileId = file.fileId, kind = target), file.name)
            }
        }
        Text(file.name, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
        Text(
            join(file.subtitle, file.durationMs?.let(::formatTime), if (file.played) "Watched" else null),
            fontSize = 11.sp, color = NexusColors.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * "⋯" button with the "Move to" menu: another section (Movies, TV Shows, Anime), or back where the library puts it
 * ([onMove] gets null). A folder moves with everything inside it.
 */
@Composable
private fun MoveMenu(current: String, moved: Boolean, modifier: Modifier = Modifier, onMove: (String?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        TextButton(onClick = { open = true }) {
            Text("⋯", fontSize = 20.sp, color = Color.White, fontWeight = FontWeight.Bold)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            Text("Move to", fontSize = 12.sp, color = NexusColors.Muted, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
            SECTIONS.filter { it.first != current }.forEach { (kind, label) ->
                DropdownMenuItem(text = { Text(label) }, onClick = {
                    open = false
                    onMove(kind)
                })
            }
            if (moved) {
                HorizontalDivider()
                DropdownMenuItem(text = { Text("Undo move (back to its library's section)") }, onClick = {
                    open = false
                    onMove(null)
                })
            }
        }
    }
}
