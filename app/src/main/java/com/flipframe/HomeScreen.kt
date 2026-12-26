package com.flipframe

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class WidgetPhoto(val key: String, val crop: PhotoStore.Crop)

/** [aspect] is width divided by height of the frame on the home screen. */
data class WidgetPhotos(val id: Int, val name: String, val aspect: Float, val photos: List<WidgetPhoto>)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    widgets: List<WidgetPhotos>,
    snackbar: SnackbarHostState,
    onAdd: () -> Unit,
    onView: (id: Int, key: String) -> Unit,
    onEdit: (id: Int) -> Unit,
    onRename: (WidgetPhotos) -> Unit,
    onDelete: (WidgetPhotos) -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Logo(32.dp)
                    Spacer(Modifier.width(12.dp))
                    Text(stringResource(R.string.app_name))
                }
            })
        },
        floatingActionButton = {
            if (widgets.isNotEmpty()) {
                ExtendedFloatingActionButton(
                    onClick = onAdd,
                    icon = { Icon(painterResource(R.drawable.ic_add), null) },
                    text = { Text(stringResource(R.string.add)) },
                )
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { bars ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(top = bars.calculateTopPadding()),
            contentPadding = PaddingValues(
                start = 16.dp, end = 16.dp, top = 8.dp,
                bottom = bars.calculateBottomPadding() + if (widgets.isEmpty()) 16.dp else 96.dp, // room for the Add button
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (widgets.isEmpty()) {
                item { Welcome(onAdd) }
            } else {
                items(widgets, key = { it.id }) { widget ->
                    WidgetCard(widget, onView, onEdit, { onRename(widget) }, { onDelete(widget) })
                }
            }
        }
    }
}

/** The artwork only fills the middle of the app icon, so draw it larger than the box and center it. */
@Composable
private fun Logo(size: Dp) {
    Box(Modifier.size(size), contentAlignment = Alignment.Center) {
        Image(painterResource(R.drawable.ic_app_cards), null, Modifier.requiredSize(size * 108 / 46))
    }
}

@Composable
private fun Welcome(onAdd: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 40.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Logo(112.dp)
        Spacer(Modifier.height(28.dp))
        Text(
            stringResource(R.string.welcome_title),
            style = MaterialTheme.typography.headlineSmall,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(24.dp))
        Button(onClick = onAdd, contentPadding = PaddingValues(horizontal = 24.dp, vertical = 14.dp)) {
            Icon(painterResource(R.drawable.ic_add), null, Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.add))
        }
    }
}

@Composable
private fun WidgetCard(
    widget: WidgetPhotos,
    onView: (Int, String) -> Unit,
    onEdit: (Int) -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
) {
    Card(
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Row(
            Modifier.padding(start = 20.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                widget.name,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (widget.photos.isEmpty()) {
                FilledTonalButton(onClick = { onEdit(widget.id) }) { Text(stringResource(R.string.widget_pick)) }
            } else {
                IconButton(onClick = { onEdit(widget.id) }) {
                    Icon(painterResource(R.drawable.ic_edit), stringResource(R.string.photo_edit), Modifier.size(22.dp))
                }
            }
            MoreMenu(onRename, onDelete)
        }
        if (widget.photos.isNotEmpty()) {
            PhotoGrid(widget, onView)
        }
    }
}

/** All photos of a widget, sized to fit the width exactly so none is cut off. */
@Composable
private fun PhotoGrid(widget: WidgetPhotos, onView: (Int, String) -> Unit) {
    val columns = when {
        widget.aspect > 1.4f -> 2
        widget.aspect > 0.75f -> 3
        else -> 4
    }
    BoxWithConstraints(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 20.dp)) {
        val width = (maxWidth - TILE_GAP * (columns - 1)) / columns
        val tile = DpSize(width, width / widget.aspect)
        Column(verticalArrangement = Arrangement.spacedBy(TILE_GAP)) {
            widget.photos.chunked(columns).forEachIndexed { row, photos ->
                Row(horizontalArrangement = Arrangement.spacedBy(TILE_GAP)) {
                    photos.forEachIndexed { column, photo ->
                        key(photo.key) {
                            val description = stringResource(R.string.photo_position, row * columns + column + 1)
                            PhotoTile(photo, tile, description) { onView(widget.id, photo.key) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MoreMenu(onRename: () -> Unit, onDelete: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    val view = LocalView.current
    Box {
        IconButton(onClick = {
            Haptics.click(view)
            open = true
        }) {
            Icon(painterResource(R.drawable.ic_more), stringResource(R.string.widget_more), Modifier.size(22.dp))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.rename)) },
                leadingIcon = { Icon(painterResource(R.drawable.ic_edit), null, Modifier.size(20.dp)) },
                onClick = {
                    open = false
                    onRename()
                },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.delete)) },
                leadingIcon = { Icon(painterResource(R.drawable.ic_delete), null, Modifier.size(20.dp)) },
                onClick = {
                    open = false
                    onDelete()
                },
            )
        }
    }
}

/** A photo cropped and proportioned exactly as it looks on the home screen. */
@Composable
private fun PhotoTile(photo: WidgetPhoto, tile: DpSize, description: String, onClick: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val pixels = with(LocalDensity.current) { IntSize(tile.width.roundToPx(), tile.height.roundToPx()) }
    val image by produceState<ImageBitmap?>(null, photo, pixels) {
        value = withContext(Dispatchers.IO) {
            try {
                PhotoStore.render(PhotoStore.load(context, photo.key), photo.crop, pixels.width, pixels.height, 0f)
                    .asImageBitmap()
            } catch (_: IOException) {
                null
            }
        }
    }
    Box(
        Modifier.size(tile)
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            .clickable(onClickLabel = description, onClick = onClick),
    ) {
        image?.let { Image(it, description, Modifier.fillMaxSize()) }
    }
}

private val TILE_GAP = 8.dp

@Composable
fun RenameDialog(name: String, onClose: () -> Unit, onSave: (String) -> Unit) {
    var text by remember { mutableStateOf(TextFieldValue(name, TextRange(0, name.length))) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.rename)) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { if (it.text.length <= MAX_NAME) text = it },
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
                singleLine = true,
                keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions { onSave(text.text) },
            )
        },
        confirmButton = { TextButton({ onSave(text.text) }) { Text(stringResource(R.string.save)) } },
        dismissButton = { TextButton(onClose) { Text(stringResource(R.string.cancel)) } },
    )
}

private const val MAX_NAME = 30

@Composable
fun DeleteDialog(name: String, onClose: () -> Unit, onDelete: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.delete_title, name)) },
        text = { Text(stringResource(R.string.delete_text)) },
        confirmButton = {
            TextButton(onDelete, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) {
                Text(stringResource(R.string.delete))
            }
        },
        dismissButton = { TextButton(onClose) { Text(stringResource(R.string.cancel)) } },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SizeSheet(onClose: () -> Unit, onPick: (WidgetSize) -> Unit) {
    ModalBottomSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.size_title), style = MaterialTheme.typography.titleLarge)
            for (pair in WidgetSize.entries.chunked(2)) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    for (size in pair) SizeOption(size, Modifier.weight(1f)) { onPick(size) }
                }
            }
        }
    }
}

@Composable
private fun SizeOption(size: WidgetSize, modifier: Modifier, onClick: () -> Unit) {
    Card(
        onClick = onClick,
        modifier = modifier,
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(MaterialTheme.colorScheme.surfaceContainerHighest),
    ) {
        Column(
            Modifier.fillMaxWidth().padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            SizePicture(size)
            Spacer(Modifier.height(12.dp))
            Text(
                stringResource(R.string.size_cells, size.columns, size.rows),
                style = MaterialTheme.typography.titleMedium,
            )
        }
    }
}

/** A 4 × 4 home screen grid with the cells the widget takes up filled in. */
@Composable
private fun SizePicture(size: WidgetSize) {
    val filled = MaterialTheme.colorScheme.primary
    val empty = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.25f)
    Canvas(Modifier.size(72.dp)) {
        val gap = 4.dp.toPx()
        val cell = (this.size.width - 3 * gap) / 4
        fun length(cells: Int) = cells * cell + (cells - 1) * gap
        for (row in 0 until 4) for (column in 0 until 4) {
            if (row < size.rows && column < size.columns) continue
            drawRoundRect(
                empty, Offset(column * (cell + gap), row * (cell + gap)), Size(cell, cell), CornerRadius(4.dp.toPx()),
            )
        }
        drawRoundRect(filled, Offset.Zero, Size(length(size.columns), length(size.rows)), CornerRadius(8.dp.toPx()))
    }
}

@Composable
fun PinHelpDialog(onSettings: () -> Unit, onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.pin_blocked)) },
        text = { Text(stringResource(R.string.pin_blocked_help)) },
        confirmButton = { TextButton(onSettings) { Text(stringResource(R.string.pin_settings)) } },
        dismissButton = { TextButton(onClose) { Text(stringResource(R.string.photo_close)) } },
    )
}
