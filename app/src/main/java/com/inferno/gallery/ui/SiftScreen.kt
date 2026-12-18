@file:OptIn(ExperimentalMaterial3Api::class)

package com.inferno.gallery.ui

import android.content.Context
import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import coil3.compose.AsyncImage
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import com.inferno.gallery.R
import com.inferno.gallery.data.ai.SmartSearchEngine
import com.inferno.gallery.sift.SiftFolder
import com.inferno.gallery.sift.SiftItem
import com.inferno.gallery.sift.SiftLabel
import com.inferno.gallery.sift.SiftResults
import com.inferno.gallery.sift.SiftScanner
import com.inferno.gallery.sift.SiftSensitivity
import com.inferno.gallery.ui.components.ExpressiveFilledIconButton
import com.inferno.gallery.ui.theme.IconSizeTokens
import com.inferno.gallery.ui.theme.ShapeFull
import com.inferno.gallery.ui.theme.ShapeMedium
import com.inferno.gallery.workers.ModelDownloadWorker
import com.inferno.gallery.workers.utils.AiWorkerCoordinator
import kotlinx.coroutines.launch

private const val PREFS = "sift"
private const val KEY_SENSITIVITY = "sensitivity"

private fun loadSensitivity(context: Context): SiftSensitivity {
    val saved = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_SENSITIVITY, null)
    return SiftSensitivity.entries.firstOrNull { it.name == saved } ?: SiftSensitivity.BALANCED
}

/**
 * Sift: finds adult and suggestive photos and videos on the phone, sorts them into two albums
 * and lets the person delete a whole album in one go. Nothing here deletes without a tap and
 * a confirmation.
 */
@Composable
fun SiftScreen(
    viewModel: GalleryViewModel,
    onNavigateBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val scan by SiftScanner.state.collectAsState()
    val searchStatus by viewModel.smartSearchStatus.collectAsState()
    val excluded by viewModel.excludedFolders.collectAsState()

    var sensitivity by remember { mutableStateOf(loadSensitivity(context)) }
    var results by remember { mutableStateOf(SiftResults()) }
    var explicitFolder by remember { mutableStateOf(SiftFolder()) }
    var suggestiveFolder by remember { mutableStateOf(SiftFolder()) }
    var open by remember { mutableStateOf<SiftLabel?>(null) }
    var blurred by remember { mutableStateOf(true) }
    val selected = remember { mutableStateListOf<Long>() }
    var confirmMove by remember { mutableStateOf<SiftLabel?>(null) }
    var confirmDelete by remember { mutableStateOf<String?>(null) }

    val supported = remember { SmartSearchEngine.isSupported() }
    val modelReady = remember(searchStatus.modelDownloaded, scan.revision) {
        searchStatus.modelDownloaded || SmartSearchEngine.getInstance(context).isModelDownloaded()
    }

    LaunchedEffect(scan.revision, sensitivity) {
        results = SiftScanner.results(context, sensitivity)
        explicitFolder = SiftScanner.folder(context, SiftScanner.FOLDER_EXPLICIT)
        suggestiveFolder = SiftScanner.folder(context, SiftScanner.FOLDER_SUGGESTIVE)
        val alive = (results.explicit + results.suggestive).mapTo(HashSet()) { it.id }
        selected.removeAll { it !in alive }
    }

    BackHandler(enabled = open != null) {
        open = null
        selected.clear()
    }

    val openItems = when (open) {
        SiftLabel.EXPLICIT -> results.explicit
        SiftLabel.SUGGESTIVE -> results.suggestive
        else -> emptyList()
    }

    fun itemsOf(label: SiftLabel) = if (label == SiftLabel.EXPLICIT) results.explicit else results.suggestive
    fun titleOf(label: SiftLabel) = if (label == SiftLabel.EXPLICIT) R.string.sift_explicit else R.string.sift_suggestive

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.surface,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface),
                title = {
                    Column {
                        Text(
                            text = open?.let { stringResource(titleOf(it)) } ?: stringResource(R.string.sift_title),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = if (open != null) stringResource(R.string.sift_items, openItems.size)
                            else stringResource(R.string.sift_subtitle),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                navigationIcon = {
                    ExpressiveFilledIconButton(
                        onClick = {
                            if (open != null) {
                                open = null
                                selected.clear()
                            } else onNavigateBack()
                        },
                        colors = IconButtonDefaults.filledIconButtonColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainer,
                            contentColor = MaterialTheme.colorScheme.onSurface
                        )
                    ) {
                        Icon(
                            imageVector = ImageVector.vectorResource(R.drawable.ic_ms_arrow_back),
                            contentDescription = stringResource(R.string.cd_back),
                            modifier = Modifier.size(IconSizeTokens.L)
                        )
                    }
                },
                actions = {
                    if (open != null) {
                        ExpressiveFilledIconButton(
                            onClick = { blurred = !blurred },
                            colors = IconButtonDefaults.filledIconButtonColors(
                                containerColor = MaterialTheme.colorScheme.surfaceContainer,
                                contentColor = MaterialTheme.colorScheme.onSurface
                            )
                        ) {
                            Icon(
                                imageVector = ImageVector.vectorResource(
                                    if (blurred) R.drawable.ic_ms_visibility else R.drawable.ic_ms_visibility_off
                                ),
                                contentDescription = stringResource(
                                    if (blurred) R.string.sift_show_pictures else R.string.sift_blur_pictures
                                ),
                                modifier = Modifier.size(IconSizeTokens.L)
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                    }
                }
            )
        },
        bottomBar = {
            val label = open
            if (label != null && openItems.isNotEmpty()) {
                Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .navigationBarsPadding()
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedButton(
                            enabled = selected.isNotEmpty(),
                            onClick = {
                                val ids = selected.toList()
                                selected.clear()
                                scope.launch { SiftScanner.markFine(context, ids) }
                            },
                            shape = ShapeFull,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(
                                if (selected.isEmpty()) stringResource(R.string.sift_not_this)
                                else stringResource(R.string.sift_not_this_count, selected.size),
                                maxLines = 1
                            )
                        }
                        Button(
                            onClick = { confirmMove = label },
                            shape = ShapeFull,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(stringResource(R.string.sift_move_all), maxLines = 1)
                        }
                    }
                }
            }
        }
    ) { padding ->
        val label = open
        if (label != null) {
            if (openItems.isEmpty()) {
                Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                    Text(
                        stringResource(R.string.sift_nothing_here),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(108.dp),
                    modifier = Modifier.fillMaxSize().padding(padding),
                    contentPadding = PaddingValues(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    item(span = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }) {
                        Text(
                            stringResource(R.string.sift_review_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp)
                        )
                    }
                    items(openItems, key = { it.id }) { item ->
                        SiftTile(
                            item = item,
                            blurred = blurred,
                            isSelected = item.id in selected,
                            onClick = {
                                if (item.id in selected) selected.remove(item.id) else selected.add(item.id)
                            }
                        )
                    }
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item(key = "intro") {
                    SiftCard {
                        Text(
                            stringResource(R.string.sift_intro),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                item(key = "scan") {
                    SiftCard {
                        when {
                            !supported -> Text(
                                stringResource(R.string.sift_not_supported),
                                style = MaterialTheme.typography.bodyMedium
                            )
                            !modelReady -> {
                                Text(
                                    stringResource(R.string.sift_model_needed),
                                    style = MaterialTheme.typography.bodyMedium
                                )
                                Spacer(Modifier.height(12.dp))
                                if (searchStatus.isModelDownloading) {
                                    LinearProgressIndicator(
                                        progress = { searchStatus.modelDownloadProgress.coerceIn(0, 100) / 100f },
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                    Spacer(Modifier.height(6.dp))
                                    Text(
                                        stringResource(R.string.sift_model_downloading, searchStatus.modelDownloadProgress),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                } else {
                                    Button(
                                        onClick = {
                                            val request = OneTimeWorkRequestBuilder<ModelDownloadWorker>()
                                                .setConstraints(AiWorkerCoordinator.buildModelDownloadConstraints())
                                                .build()
                                            WorkManager.getInstance(context).enqueueUniqueWork(
                                                "ModelDownloadWorker",
                                                ExistingWorkPolicy.KEEP,
                                                request
                                            )
                                        },
                                        shape = ShapeFull
                                    ) { Text(stringResource(R.string.sift_model_download)) }
                                }
                            }
                            scan.running -> {
                                Text(
                                    if (scan.total > 0) stringResource(R.string.sift_scanning, scan.done, scan.total)
                                    else stringResource(R.string.sift_scan_starting),
                                    style = MaterialTheme.typography.titleMedium
                                )
                                Spacer(Modifier.height(10.dp))
                                if (scan.total > 0) {
                                    LinearProgressIndicator(
                                        progress = { scan.done.toFloat() / scan.total.coerceAtLeast(1) },
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                } else {
                                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                                }
                                Spacer(Modifier.height(12.dp))
                                OutlinedButton(onClick = { SiftScanner.cancel() }, shape = ShapeFull) {
                                    Text(stringResource(R.string.sift_stop))
                                }
                            }
                            else -> {
                                Text(
                                    if (results.scannedCount > 0) stringResource(R.string.sift_checked, results.scannedCount)
                                    else stringResource(R.string.sift_never_scanned),
                                    style = MaterialTheme.typography.titleMedium
                                )
                                if (scan.problem == SiftScanner.Problem.FAILED) {
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        stringResource(R.string.sift_scan_failed),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.error
                                    )
                                }
                                Spacer(Modifier.height(12.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(onClick = { SiftScanner.start(context) }, shape = ShapeFull) {
                                        Text(
                                            stringResource(
                                                if (results.scannedCount > 0) R.string.sift_scan_new else R.string.sift_scan
                                            )
                                        )
                                    }
                                    if (results.scannedCount > 0) {
                                        TextButton(
                                            onClick = { SiftScanner.start(context, rescanEverything = true) },
                                            shape = ShapeFull
                                        ) { Text(stringResource(R.string.sift_scan_again)) }
                                    }
                                }
                            }
                        }
                    }
                }

                item(key = "sensitivity") {
                    SiftCard {
                        Text(stringResource(R.string.sift_sensitivity), style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            stringResource(R.string.sift_sensitivity_sub),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(10.dp))
                        val options = SiftSensitivity.entries
                        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                            options.forEachIndexed { index, option ->
                                SegmentedButton(
                                    selected = sensitivity == option,
                                    onClick = {
                                        sensitivity = option
                                        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                                            .edit().putString(KEY_SENSITIVITY, option.name).apply()
                                    },
                                    shape = SegmentedButtonDefaults.itemShape(index = index, count = options.size)
                                ) {
                                    Text(
                                        stringResource(
                                            when (option) {
                                                SiftSensitivity.RELAXED -> R.string.sift_relaxed
                                                SiftSensitivity.BALANCED -> R.string.sift_balanced
                                                SiftSensitivity.STRICT -> R.string.sift_strict
                                            }
                                        ),
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }
                }

                item(key = "found") {
                    Text(
                        stringResource(R.string.sift_found),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 4.dp, top = 6.dp)
                    )
                }
                items(listOf(SiftLabel.EXPLICIT, SiftLabel.SUGGESTIVE), key = { "found_$it" }) { l ->
                    val found = itemsOf(l)
                    SiftCard {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(stringResource(titleOf(l)), style = MaterialTheme.typography.titleMedium)
                                Text(
                                    stringResource(
                                        if (l == SiftLabel.EXPLICIT) R.string.sift_explicit_sub else R.string.sift_suggestive_sub
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Text(
                                found.size.toString(),
                                style = MaterialTheme.typography.headlineSmall,
                                fontWeight = FontWeight.Medium,
                                color = if (found.isEmpty()) MaterialTheme.colorScheme.onSurfaceVariant
                                else MaterialTheme.colorScheme.primary
                            )
                        }
                        if (found.isNotEmpty()) {
                            Spacer(Modifier.height(12.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                FilledTonalButton(onClick = { open = l; blurred = true }, shape = ShapeFull) {
                                    Text(stringResource(R.string.sift_review))
                                }
                                Button(onClick = { confirmMove = l }, shape = ShapeFull) {
                                    Text(stringResource(R.string.sift_move_to_folder))
                                }
                            }
                        }
                    }
                }

                item(key = "folders") {
                    Text(
                        stringResource(R.string.sift_folders),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 4.dp, top = 6.dp)
                    )
                }
                items(
                    listOf(SiftScanner.FOLDER_EXPLICIT, SiftScanner.FOLDER_SUGGESTIVE),
                    key = { "folder_$it" }
                ) { name ->
                    val folder = if (name == SiftScanner.FOLDER_EXPLICIT) explicitFolder else suggestiveFolder
                    SiftCard {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = ImageVector.vectorResource(R.drawable.ic_ms_folder),
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(IconSizeTokens.L)
                            )
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(name, style = MaterialTheme.typography.titleMedium)
                                Text(
                                    if (folder.count == 0) stringResource(R.string.sift_folder_empty)
                                    else stringResource(
                                        R.string.sift_folder_info,
                                        folder.count,
                                        Formatter.formatShortFileSize(context, folder.bytes)
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            if (folder.count > 0) {
                                Button(
                                    onClick = { confirmDelete = name },
                                    shape = ShapeFull,
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = MaterialTheme.colorScheme.error,
                                        contentColor = MaterialTheme.colorScheme.onError
                                    )
                                ) { Text(stringResource(R.string.sift_delete_folder)) }
                            }
                        }
                    }
                }

                item(key = "hide") {
                    val hidden = SiftScanner.FOLDER_EXPLICIT in excluded && SiftScanner.FOLDER_SUGGESTIVE in excluded
                    SiftCard {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(stringResource(R.string.sift_hide), style = MaterialTheme.typography.titleMedium)
                                Text(
                                    stringResource(R.string.sift_hide_sub),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Spacer(Modifier.width(12.dp))
                            Switch(
                                checked = hidden,
                                onCheckedChange = { want ->
                                    viewModel.setFoldersExcluded(
                                        listOf(SiftScanner.FOLDER_EXPLICIT, SiftScanner.FOLDER_SUGGESTIVE),
                                        want
                                    )
                                }
                            )
                        }
                    }
                }

                item(key = "foot") {
                    Text(
                        stringResource(R.string.sift_footnote),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp)
                    )
                }
            }
        }
    }

    confirmMove?.let { l ->
        val found = itemsOf(l)
        val folderName = SiftScanner.folderFor(l).orEmpty()
        AlertDialog(
            onDismissRequest = { confirmMove = null },
            shape = RoundedCornerShape(24.dp),
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            title = { Text(stringResource(R.string.sift_move_confirm_title, found.size)) },
            text = { Text(stringResource(R.string.sift_move_confirm_text, folderName)) },
            confirmButton = {
                Button(
                    onClick = {
                        confirmMove = null
                        open = null
                        selected.clear()
                        if (found.isNotEmpty()) {
                            viewModel.moveMedia(found.map { it.uri }, folderName) { SiftScanner.bumpRevision() }
                        }
                    },
                    shape = ShapeFull
                ) { Text(stringResource(R.string.sift_move_confirm_yes)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmMove = null }, shape = ShapeFull) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }

    confirmDelete?.let { name ->
        val folder = if (name == SiftScanner.FOLDER_EXPLICIT) explicitFolder else suggestiveFolder
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            shape = RoundedCornerShape(24.dp),
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            title = { Text(stringResource(R.string.sift_delete_confirm_title, name)) },
            text = { Text(stringResource(R.string.sift_delete_confirm_text, folder.count)) },
            confirmButton = {
                Button(
                    onClick = {
                        confirmDelete = null
                        viewModel.deleteAlbum(name) { SiftScanner.bumpRevision() }
                    },
                    shape = ShapeFull,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    )
                ) { Text(stringResource(R.string.sift_delete_confirm_yes)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = null }, shape = ShapeFull) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }
}

@Composable
private fun SiftCard(content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(16.dp), content = content)
    }
}

@Composable
private fun SiftTile(
    item: SiftItem,
    blurred: Boolean,
    isSelected: Boolean,
    onClick: () -> Unit
) {
    val context = LocalContext.current
    Box(
        modifier = Modifier
            .aspectRatio(1f)
            .clip(ShapeMedium)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .clickable(onClick = onClick)
    ) {
        AsyncImage(
            model = ImageRequest.Builder(context)
                .data(item.uri)
                .size(240)
                .memoryCachePolicy(CachePolicy.ENABLED)
                .build(),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .fillMaxSize()
                .then(if (blurred) Modifier.blur(22.dp) else Modifier)
        )
        if (item.isVideo) {
            Icon(
                imageVector = ImageVector.vectorResource(R.drawable.ic_ms_videocam),
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.align(Alignment.BottomStart).padding(6.dp).size(18.dp)
            )
        }
        if (isSelected) {
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.45f)))
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp)
                    .size(24.dp)
                    .background(MaterialTheme.colorScheme.primary, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = ImageVector.vectorResource(R.drawable.ic_ms_check),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}
