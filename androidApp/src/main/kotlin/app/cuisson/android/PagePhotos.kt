package app.cuisson.android

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The photos about to be read, in the order they will be. */
@Composable
internal fun PagesToRead(
    pages: List<String>,
    adding: Boolean,
    problem: String?,
    onChanged: (List<String>) -> Unit,
    onPhotograph: () -> Unit,
    onChoose: () -> Unit,
    onRead: () -> Unit,
    onCancel: () -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.weight(1f).padding(horizontal = 20.dp)) {
            item {
                Spacer(Modifier.height(16.dp))
                Text(words.pagesToRead, style = MaterialTheme.typography.headlineSmall)
                Spacer(Modifier.height(8.dp))
                Text(
                    text = words.pagesHelp,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(12.dp))
            }
            itemsIndexed(pages, key = { _, path -> path }) { index, path ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                ) {
                    LocalImage(path, Modifier.size(width = 84.dp, height = 112.dp))
                    Column {
                        Text(words.pageNumber(index + 1), style = MaterialTheme.typography.titleMedium)
                        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            if (index > 0) {
                                TextButton(
                                    enabled = !adding,
                                    onClick = {
                                        onChanged(pages.toMutableList().apply { add(index - 1, removeAt(index)) })
                                    },
                                    contentPadding = PaddingValues(0.dp),
                                ) { Text(words.movePageUp) }
                            }
                            TextButton(onClick = { onChanged(pages - path) }, enabled = !adding, contentPadding = PaddingValues(0.dp)) {
                                Text(words.removePage)
                            }
                        }
                    }
                }
            }
            item {
                if (problem != null) {
                    Text(problem, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                }
                if (adding) {
                    Text(words.addingPages, style = MaterialTheme.typography.bodyMedium)
                } else if (pages.size < PageImport.MOST_PAGES) {
                    TextButton(onClick = onPhotograph, contentPadding = PaddingValues(0.dp)) {
                        Text(if (pages.isEmpty()) words.photographPage else words.photographNext)
                    }
                    TextButton(onClick = onChoose, contentPadding = PaddingValues(0.dp)) { Text(words.addPhotos) }
                }
            }
        }
        HorizontalDivider()
        Row(
            modifier = Modifier.fillMaxWidth().padding(20.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Button(onClick = onRead, enabled = pages.isNotEmpty() && !adding) { Text(words.readPages) }
            TextButton(onClick = onCancel) { Text(words.cancel) }
        }
    }
}

/**
 * The pages a recipe was read from, large enough to check a quantity on.
 *
 * [onDelete] is left out during the Review, where discarding the recipe does it.
 */
@Composable
internal fun PagePhotosDialog(pages: List<String>, onDelete: (() -> Unit)? = null, onDismiss: () -> Unit) {
    var deleting by remember { mutableStateOf(false) }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.safeDrawingPadding()) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    TextButton(onClick = onDismiss) { Text(words.close) }
                    if (onDelete != null) TextButton(onClick = { deleting = true }) { Text(words.deletePages) }
                }
                val pager = rememberPagerState { pages.size }
                var zoomed by remember { mutableStateOf(false) }
                // Dragging moves the page while it is enlarged, and turns to the next one otherwise.
                HorizontalPager(pager, Modifier.weight(1f), userScrollEnabled = !zoomed) { index ->
                    PagePhoto(pages[index], onZoomed = { zoomed = it })
                }
                if (pages.size > 1) {
                    Text(
                        text = "${pager.currentPage + 1} / ${pages.size}",
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.align(Alignment.CenterHorizontally).padding(12.dp),
                    )
                }
            }
        }
    }
    if (deleting) {
        AlertDialog(
            onDismissRequest = { deleting = false },
            title = { Text(words.deletePages, style = MaterialTheme.typography.headlineSmall) },
            text = { Text(words.deletePagesHelp) },
            confirmButton = {
                TextButton(onClick = { deleting = false; onDelete?.invoke(); onDismiss() }) { Text(words.delete) }
            },
            dismissButton = { TextButton(onClick = { deleting = false }) { Text(words.cancel) } },
        )
    }
}

@Composable
private fun PagePhoto(path: String, onZoomed: (Boolean) -> Unit) {
    val picture by produceState<ImageBitmap?>(null, path) {
        value = withContext(Dispatchers.IO) { BitmapFactory.decodeFile(path)?.asImageBitmap() }
    }
    var zoom by remember { mutableFloatStateOf(1f) }
    var moved by remember { mutableStateOf(Offset.Zero) }
    val state = rememberTransformableState { change, pan, _ ->
        zoom = (zoom * change).coerceIn(1f, 6f)
        moved = if (zoom == 1f) Offset.Zero else moved + pan * zoom
        onZoomed(zoom > 1f)
    }
    Box(
        Modifier.fillMaxSize().clipToBounds().background(MaterialTheme.colorScheme.surfaceVariant)
            .transformable(state, canPan = { zoom > 1f }),
        contentAlignment = Alignment.Center,
    ) {
        picture?.let {
            Image(
                bitmap = it,
                contentDescription = words.seePages(1),
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize().graphicsLayer {
                    // Never so far that the page leaves the screen.
                    val x = size.width * (zoom - 1) / 2
                    val y = size.height * (zoom - 1) / 2
                    scaleX = zoom
                    scaleY = zoom
                    translationX = moved.x.coerceIn(-x, x)
                    translationY = moved.y.coerceIn(-y, y)
                },
            )
        }
    }
}
