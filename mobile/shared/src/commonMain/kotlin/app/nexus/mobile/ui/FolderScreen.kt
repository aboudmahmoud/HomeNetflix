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
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import app.nexus.mobile.api.NexusApi
import coil3.compose.AsyncImage

/**
 * Movies / TV Shows / Anime as they sit on disk: a folder's sub-folders as tiles and its video files as a numbered list in
 * file-manager order. Each folder is its own screen, so Back walks up the way it came.
 */
@Composable
fun FolderScreen(api: NexusApi, state: AppState, screen: Screen.Folder, refreshKey: Int) {
    val (load, retry) = rememberLoad(api, screen, refreshKey) { api.folder(screen.kind, screen.rootId, screen.path) }
    LoadContent(load, retry) { listing -> FolderContent(listing, api, state, screen) }
}

@Composable
private fun FolderContent(listing: FolderListing, api: NexusApi, state: AppState, screen: Screen.Folder) {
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
        items(listing.folders, key = { "folder:${it.rootId}:${it.path}" }) { folder ->
            FolderTile(folder, api) { openFolder(folder.rootId, folder.path) }
        }
        listing.files.forEachIndexed { index, file ->
            item(key = "file:${file.fileId}", span = { GridItemSpan(maxLineSpan) }) {
                FileRow(file, index + 1, api) { state.play(file.itemId, null, file.fileId) }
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
private fun FolderTile(folder: FolderEntry, api: NexusApi, onClick: () -> Unit) {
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
private fun FileRow(file: FileEntry, number: Int, api: NexusApi, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)).background(NexusColors.Surface).clickable(onClick = onClick)
            .padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("$number", color = NexusColors.Muted, fontSize = 16.sp, textAlign = TextAlign.Center,
            modifier = Modifier.width(32.dp))
        Box(Modifier.width(120.dp).aspectRatio(16f / 9f).clip(RoundedCornerShape(4.dp)).background(NexusColors.Surface2)) {
            file.thumbnailUrl?.let {
                AsyncImage(api.absolute(it), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            }
            Icon(NexusIcons.Play, null, tint = Color.White, modifier = Modifier.align(Alignment.Center).size(24.dp))
            val duration = file.durationMs
            if (!file.played && file.positionMs > 0 && duration != null && duration > 0) {
                ProgressLine(file.positionMs.toFloat() / duration, Modifier.align(Alignment.BottomCenter).padding(4.dp))
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(file.name, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(
                join(file.subtitle, file.durationMs?.let(::formatTime), if (file.played) "Watched" else null),
                color = NexusColors.Muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
