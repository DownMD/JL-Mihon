package eu.kanade.presentation.reader

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import eu.kanade.tachiyomi.ui.reader.model.ChapterLookupEntry
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.pluralStringResource
import tachiyomi.presentation.core.i18n.stringResource

@Composable
fun ChapterRecapSheet(
    chapterId: Long,
    entries: List<ChapterLookupEntry>,
    isExporting: Boolean,
    exportError: String? = null,
    isAnkiUnavailable: Boolean = false,
    onExportSelected: (List<ChapterLookupEntry>) -> Unit,
    onOpenAnkiSettings: (() -> Unit)? = null,
    onDismissRequest: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val selectionMap = remember(chapterId) {
        mutableStateMapOf<String, Boolean>().apply {
            entries.forEach { entry ->
                put(entry.key, !entry.alreadyInAnki)
            }
        }
    }

    val selectedEntries = entries.filter { selectionMap[it.key] == true }
    val allSelected = entries.isNotEmpty() && selectedEntries.size == entries.size

    ModalBottomSheet(
        onDismissRequest = {
            if (!isExporting) {
                onDismissRequest()
            }
        },
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = pluralStringResource(
                        MR.plurals.chapter_recap_title,
                        count = entries.size,
                        entries.size,
                    ),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    enabled = !isExporting,
                    onClick = {
                        val target = !allSelected
                        entries.forEach { selectionMap[it.key] = target }
                    },
                ) {
                    Text(
                        text = stringResource(
                            if (allSelected) {
                                MR.strings.chapter_recap_deselect_all
                            } else {
                                MR.strings.chapter_recap_select_all
                            },
                        ),
                    )
                }
            }

            HorizontalDivider()

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 380.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(
                    items = entries,
                    key = { it.key },
                ) { entry ->
                    val checked = selectionMap[entry.key] == true
                    ChapterRecapEntryRow(
                        entry = entry,
                        checked = checked,
                        enabled = !isExporting,
                        onCheckedChange = { isChecked ->
                            selectionMap[entry.key] = isChecked
                        },
                    )
                }
            }

            HorizontalDivider()

            if (!exportError.isNullOrBlank()) {
                androidx.compose.material3.Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = exportError,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                        )
                        if (isAnkiUnavailable && onOpenAnkiSettings != null) {
                            TextButton(onClick = onOpenAnkiSettings) {
                                Text(text = stringResource(MR.strings.pref_jl_known_word_sync_open_settings))
                            }
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedButton(
                    onClick = onDismissRequest,
                    enabled = !isExporting,
                    modifier = Modifier.weight(1f),
                ) {
                    Text(text = stringResource(MR.strings.chapter_recap_dismiss))
                }
                Button(
                    onClick = { onExportSelected(selectedEntries) },
                    enabled = !isExporting && selectedEntries.isNotEmpty(),
                    modifier = Modifier.weight(1.6f),
                ) {
                    if (isExporting) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary,
                        )
                    } else {
                        Text(
                            text = stringResource(
                                MR.strings.chapter_recap_send_selected,
                                selectedEntries.size,
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ChapterRecapEntryRow(
    entry: ChapterLookupEntry,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .clickable(enabled = enabled) { onCheckedChange(!checked) }
            .padding(vertical = 6.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(
            checked = checked,
            enabled = enabled,
            onCheckedChange = onCheckedChange,
        )

        if (entry.croppedPanelUri.isNotBlank()) {
            Spacer(modifier = Modifier.width(6.dp))
            AsyncImage(
                model = entry.croppedPanelUri,
                contentDescription = entry.expression,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(64.dp)
                    .clip(RoundedCornerShape(6.dp)),
            )
        }

        Spacer(modifier = Modifier.width(10.dp))

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                val heading = if (entry.reading.isNotBlank() && entry.reading != entry.expression) {
                    "${entry.expression} (${entry.reading})"
                } else {
                    entry.expression
                }
                Text(
                    text = heading,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (entry.alreadyInAnki) {
                    Surface(
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        shape = RoundedCornerShape(4.dp),
                    ) {
                        Text(
                            text = stringResource(MR.strings.chapter_recap_in_anki_badge),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                }
            }

            if (entry.primaryGloss.isNotBlank()) {
                Text(
                    text = entry.primaryGloss,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            if (entry.sentence.isNotBlank()) {
                Text(
                    text = entry.sentence,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
