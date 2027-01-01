package eu.kanade.presentation.reader

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.automirroredrounded.LibraryBooks
import mihon.icons.materialsymbols.rounded.Add
import mihon.icons.materialsymbols.rounded.KeyboardArrowLeft
import mihon.icons.materialsymbols.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.ui.reader.CompanionPeekState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import mihon.domain.companion.model.BilingualPeekMode
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource

@Composable
fun CompanionPeekOverlay(
    state: CompanionPeekState,
    peekMode: BilingualPeekMode,
    getCachedBitmap: (Long, Int) -> ImageBitmap?,
    putCachedBitmap: (Long, Int, ImageBitmap) -> Unit,
    onAdjustOffset: (Int) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val activePage = state.activePage
    val pageStatus = activePage?.statusFlow?.collectAsState()?.value

    val configuration = LocalConfiguration.current
    val density = LocalDensity.current
    val maxWidthPx = with(density) { configuration.screenWidthDp.dp.roundToPx().coerceAtLeast(1080) }
    val maxHeightPx = with(density) { configuration.screenHeightDp.dp.roundToPx().coerceAtLeast(1920) }

    var decodedBitmap by remember(state.companionChapterId, state.targetEnIndex) {
        mutableStateOf(
            state.companionChapterId?.let { getCachedBitmap(it, state.targetEnIndex) },
        )
    }
    var decodeFailed by remember(state.companionChapterId, state.targetEnIndex) {
        mutableStateOf(false)
    }

    LaunchedEffect(activePage, pageStatus, state.companionChapterId, state.targetEnIndex) {
        if (activePage == null || pageStatus != Page.State.Ready) return@LaunchedEffect
        val chapterId = state.companionChapterId ?: return@LaunchedEffect
        val cached = getCachedBitmap(chapterId, state.targetEnIndex)
        if (cached != null) {
            decodedBitmap = cached
            decodeFailed = false
            return@LaunchedEffect
        }
        val streamFn = activePage.stream ?: run {
            decodeFailed = true
            return@LaunchedEffect
        }
        val bitmap = withContext(Dispatchers.IO) {
            decodeDownsampledBitmap(streamFn, maxWidthPx, maxHeightPx)
        }
        if (bitmap != null) {
            putCachedBitmap(chapterId, state.targetEnIndex, bitmap)
            decodedBitmap = bitmap
            decodeFailed = false
        } else {
            decodeFailed = true
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.96f))
            .pointerInput(peekMode) {
                detectTapGestures(
                    onTap = {
                        if (peekMode == BilingualPeekMode.TAP_TO_TOGGLE) {
                            onDismiss()
                        }
                    },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        when {
            state.isOutOfBounds -> {
                Text(
                    text = "${stringResource(
                        MR.strings.companion_no_matching_page,
                    )} (EN ${state.targetEnIndex + 1} / ${state.totalEnPages})",
                    style = MaterialTheme.typography.bodyLarge,
                    color = Color.White,
                )
            }
            pageStatus is Page.State.Error || decodeFailed -> {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = "Failed to load English page",
                        style = MaterialTheme.typography.bodyLarge,
                        color = Color.White,
                    )
                    Text(
                        text = "Release and try again, or check your connection",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.White.copy(alpha = 0.8f),
                    )
                }
            }
            decodedBitmap != null -> {
                Image(
                    bitmap = decodedBitmap!!,
                    contentDescription = stringResource(MR.strings.action_peek_english),
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            else -> {
                CircularProgressIndicator(color = Color.White)
            }
        }

        val overlayContext = LocalContext.current
        CompanionOffsetStepperPill(
            pageOffset = state.pageOffset,
            onAdjustOffset = onAdjustOffset,
            onOpenSettings = {
                val intent = android.content.Intent(
                    overlayContext,
                    eu.kanade.tachiyomi.ui.main.MainActivity::class.java,
                ).apply {
                    action = tachiyomi.core.common.Constants.SHORTCUT_JAPANESE_LEARNING
                    flags = android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP or
                        android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP
                }
                overlayContext.startActivity(intent)
            },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 24.dp),
        )
    }
}

@Composable
fun CompanionOffsetStepperPill(
    pageOffset: Int,
    onAdjustOffset: (Int) -> Unit,
    modifier: Modifier = Modifier,
    onOpenSettings: (() -> Unit)? = null,
) {
    val formattedOffset = if (pageOffset >= 0) "+$pageOffset" else "$pageOffset"
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.92f),
        tonalElevation = 4.dp,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
        ) {
            IconButton(
                onClick = { onAdjustOffset(-1) },
                modifier = Modifier.size(36.dp),
            ) {
                Icon(
                    imageVector = MaterialSymbols.Rounded.KeyboardArrowLeft,
                    contentDescription = "-1",
                )
            }
            Text(
                text = stringResource(MR.strings.companion_en_offset, formattedOffset),
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
            IconButton(
                onClick = { onAdjustOffset(1) },
                modifier = Modifier.size(36.dp),
            ) {
                Icon(
                    imageVector = MaterialSymbols.Rounded.Add,
                    contentDescription = "+1",
                )
            }
            if (onOpenSettings != null) {
                IconButton(
                    onClick = onOpenSettings,
                    modifier = Modifier.size(36.dp),
                ) {
                    Icon(
                        imageVector = MaterialSymbols.Rounded.Settings,
                        contentDescription = stringResource(MR.strings.pref_category_japanese_learning),
                    )
                }
            }
        }
    }
}

@Composable
fun FloatingPeekButton(
    peekMode: BilingualPeekMode,
    isPeeking: Boolean,
    onPressChange: (Boolean) -> Unit,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    Surface(
        modifier = modifier
            .size(48.dp)
            .pointerInput(peekMode) {
                if (peekMode == BilingualPeekMode.HOLD_TO_PEEK) {
                    detectTapGestures(
                        onPress = {
                            val pressStartMs = System.currentTimeMillis()
                            onPressChange(true)
                            val released = tryAwaitRelease()
                            onPressChange(false)
                            if (released && (System.currentTimeMillis() - pressStartMs) < 200L) {
                                android.widget.Toast.makeText(
                                    context,
                                    "Hold to peek English (or switch to Tap to Toggle in Settings)",
                                    android.widget.Toast.LENGTH_SHORT,
                                ).show()
                            }
                        },
                    )
                } else {
                    detectTapGestures(
                        onTap = { onToggle() },
                    )
                }
            },
        shape = CircleShape,
        color = if (isPeeking) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.92f)
        } else {
            MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.65f)
        },
        tonalElevation = 4.dp,
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = MaterialSymbols.AutoMirroredRounded.LibraryBooks,
                contentDescription = stringResource(MR.strings.action_peek_english),
                tint = if (isPeeking) {
                    MaterialTheme.colorScheme.onPrimaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
            )
        }
    }
}

private fun decodeDownsampledBitmap(
    streamFn: () -> java.io.InputStream,
    reqWidth: Int,
    reqHeight: Int,
): ImageBitmap? {
    return runCatching {
        val boundsOptions = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        streamFn().use { BitmapFactory.decodeStream(it, null, boundsOptions) }

        var sampleSize = 1
        val width = boundsOptions.outWidth
        val height = boundsOptions.outHeight
        if (width > reqWidth || height > reqHeight) {
            val halfWidth = width / 2
            val halfHeight = height / 2
            while ((halfWidth / sampleSize) >= reqWidth && (halfHeight / sampleSize) >= reqHeight) {
                sampleSize *= 2
            }
        }

        val decodeOptions = BitmapFactory.Options().apply { inSampleSize = sampleSize }
        streamFn().use { BitmapFactory.decodeStream(it, null, decodeOptions) }?.asImageBitmap()
    }.getOrNull()
}
