package app.nexus.mobile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.nexus.mobile.api.NexusApi
import app.nexus.mobile.api.SubtitleCandidate
import app.nexus.mobile.api.SubtitleOption
import app.nexus.mobile.api.describe
import app.nexus.mobile.platform.rememberSubtitleFilePicker
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val MAX_SUBTITLE_BYTES = 5L * 1024 * 1024

private val Languages = listOf(
    "" to "Auto", "ara" to "العربية", "eng" to "English", "fra" to "Français", "spa" to "Español",
    "deu" to "Deutsch", "tur" to "Türkçe", "jpn" to "日本語",
)

/**
 * Add subtitles to the playing video: a file from this phone, or a subtitle file found in the library folders
 * (nearby ones at once, a search looks through the whole library folder). Added subtitles can be removed here.
 * [onChanged] gets the session's new subtitle list and the subtitles just added (null after a removal).
 */
@Composable
fun SubtitlesSheet(
    api: NexusApi,
    sessionId: String,
    current: List<SubtitleOption>,
    onChanged: (List<SubtitleOption>, SubtitleOption?) -> Unit,
    onClose: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var candidates by remember { mutableStateOf<List<SubtitleCandidate>?>(null) }
    var language by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    fun apply(change: suspend () -> List<SubtitleOption>) {
        busy = true
        error = null
        scope.launch {
            try {
                val before = current.map { it.id }.toSet()
                val after = change()
                onChanged(after, after.filter { it.added && it.id !in before }.minByOrNull { it.id })
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.describe()
            } finally {
                busy = false
            }
        }
    }

    val pickFile = rememberSubtitleFilePicker(
        maxBytes = MAX_SUBTITLE_BYTES,
        onPicked = { name, bytes -> apply { api.uploadSubtitle(sessionId, name, bytes, language) } },
        onError = { error = it },
    )

    LaunchedEffect(query) {
        delay(300)
        candidates = null
        candidates = try {
            api.subtitleCandidates(sessionId, query.trim())
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.describe()
            emptyList()
        }
    }

    Box(Modifier.fillMaxSize().background(Color(0xF20A0A0F)).clickable(enabled = false) {}) {
        Column(Modifier.fillMaxSize().statusBarsPadding().padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onClose) { Icon(NexusIcons.Back, "Close", tint = Color.White) }
                Text("Subtitles", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Color.White)
                if (busy) {
                    Spacer(Modifier.padding(start = 12.dp))
                    CircularProgressIndicator(color = NexusColors.Accent, modifier = Modifier.padding(4.dp).height(20.dp))
                }
            }

            val added = current.filter { it.added }
            if (added.isNotEmpty()) {
                Text("Added to this video", color = NexusColors.Muted, fontSize = 13.sp, modifier = Modifier.padding(top = 12.dp))
                added.forEach { sub ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(sub.title ?: "Subtitles", color = Color.White, modifier = Modifier.weight(1f))
                        TextButton(onClick = { apply { api.removeSubtitle(sessionId, sub.id) } }, enabled = !busy) {
                            Text("Remove", color = NexusColors.Accent)
                        }
                    }
                }
            }

            Text("Language", color = NexusColors.Muted, fontSize = 13.sp, modifier = Modifier.padding(top = 12.dp, bottom = 4.dp))
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Languages.forEach { (code, label) ->
                    FilterChip(
                        selected = language == code,
                        onClick = { language = code },
                        label = { Text(label) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = NexusColors.Ink,
                            selectedLabelColor = Color.Black,
                            labelColor = Color.White,
                        ),
                    )
                }
            }

            PrimaryButton(
                "⬆  From this phone…",
                onClick = { if (!busy) pickFile() },
                modifier = Modifier.padding(top = 12.dp),
                white = true,
            )
            Text(
                ".srt, .ass, .ssa or .vtt, up to 5 MB. Kept on the server; your video files are not changed.",
                color = NexusColors.Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp),
            )

            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("Search your folders, e.g. naruto 12 arabic") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(top = 14.dp),
            )
            Text(
                if (query.isBlank()) "Subtitle files near this video" else "Found in your library",
                fontWeight = FontWeight.SemiBold, color = Color.White, modifier = Modifier.padding(top = 10.dp, bottom = 4.dp),
            )
            error?.let {
                Text(it, color = Color(0xFFFCA5A5), modifier = Modifier.padding(vertical = 6.dp))
            }
            val list = candidates
            when {
                list == null -> Text("Looking…", color = NexusColors.Muted)
                list.isEmpty() -> Text(
                    if (query.isBlank()) "No subtitle files near this video. Search, or choose a file from this phone."
                    else "No subtitle files match that search.",
                    color = NexusColors.Muted,
                )
                else -> LazyColumn(Modifier.fillMaxWidth()) {
                    items(list, key = { it.path }) { c ->
                        Column(
                            Modifier.fillMaxWidth().clickable(enabled = !busy) { apply { api.attachSubtitle(sessionId, c.path, language) } }
                                .background(NexusColors.Surface, RoundedCornerShape(6.dp)).padding(10.dp),
                        ) {
                            Text("+ " + c.name, color = Color.White, fontSize = 14.sp)
                            Text(
                                (if (c.nearby) "Same folder as the video" else c.folder.ifBlank { "Top of the library folder" }.replace("/", " › "))
                                    + (c.language?.let { " · $it" } ?: ""),
                                color = NexusColors.Muted, fontSize = 12.sp,
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                    }
                }
            }
        }
    }
}
