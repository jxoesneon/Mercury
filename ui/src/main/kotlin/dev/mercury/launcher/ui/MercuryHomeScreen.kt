package dev.mercury.launcher.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.mercury.launcher.core.index.AppSection
import dev.mercury.launcher.core.physics.WaveConfig
import dev.mercury.launcher.core.physics.WavePhysicsEngine
import dev.mercury.launcher.core.search.UtilityResult
import dev.mercury.launcher.domain.model.AppEntry
import dev.mercury.launcher.domain.model.AppKey
import dev.mercury.launcher.domain.model.Handedness
import dev.mercury.launcher.domain.model.NotificationItem
import dev.mercury.launcher.domain.model.PopupFolder
import dev.mercury.launcher.domain.model.WidgetSlot

data class MercuryHomeUiState(
    val clockLabel: String,
    val dateAndWeatherLabel: String,
    val handedness: Handedness = Handedness.RIGHT,
    val widgetSlots: List<WidgetSlot> = emptyList(),
    val favorites: List<AppEntry> = emptyList(),
    val folders: List<PopupFolder> = emptyList(),
    val sections: List<AppSection> = emptyList(),
    val inlineNotifications: Map<String, List<NotificationItem>> = emptyMap(),
    val searchQuery: String = "",
    val searchResults: List<AppEntry> = emptyList(),
    val utilityResult: UtilityResult? = null,
    val activeFolderId: String? = null,
)

@Composable
fun MercuryHomeScreen(
    state: MercuryHomeUiState,
    onLaunchApp: (AppKey) -> Unit,
    onLaunchCanonicalId: (String) -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onSelectBucket: (Char) -> Unit,
    onToggleFolder: (String?) -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxSize(),
        color = Color(0xFF0E1013),
        contentColor = Color(0xFFF3F5F8),
    ) {
        Box(modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 20.dp)) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(
                        end = if (state.handedness == Handedness.RIGHT) 36.dp else 0.dp,
                        start = if (state.handedness == Handedness.LEFT) 36.dp else 0.dp,
                    ),
            ) {
                AtAGlanceHeader(
                    clockLabel = state.clockLabel,
                    subtitle = state.dateAndWeatherLabel,
                    widgetCount = state.widgetSlots.size,
                )

                Spacer(modifier = Modifier.height(16.dp))

                if (state.searchQuery.isNotBlank()) {
                    state.utilityResult?.let { result ->
                        UtilityResultCard(result = result)
                        Spacer(modifier = Modifier.height(8.dp))
                    }
                    LazyColumn(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(state.searchResults, key = { it.key.toCanonicalId() }) { app ->
                            AppListRow(
                                app = app,
                                notifications = state.inlineNotifications[app.key.packageName].orEmpty(),
                                onClick = { onLaunchApp(app.key) },
                            )
                        }
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        items(state.favorites, key = { it.key.toCanonicalId() }) { app ->
                            AppListRow(
                                app = app,
                                notifications = state.inlineNotifications[app.key.packageName].orEmpty(),
                                onClick = { onLaunchApp(app.key) },
                            )
                        }
                        items(state.folders, key = { it.id }) { folder ->
                            PopupFolderRow(
                                folder = folder,
                                expanded = state.activeFolderId == folder.id,
                                onToggle = {
                                    onToggleFolder(if (state.activeFolderId == folder.id) null else folder.id)
                                },
                                onLaunchCanonicalId = onLaunchCanonicalId,
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                OutlinedTextField(
                    value = state.searchQuery,
                    onValueChange = onSearchQueryChange,
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    placeholder = { Text("Search apps, math, units, or !bangs") },
                )
            }

            if (state.sections.isNotEmpty() && state.searchQuery.isBlank()) {
                WaveAlphabetScrollbar(
                    buckets = state.sections.map { it.key },
                    handedness = state.handedness,
                    onSelectBucket = onSelectBucket,
                    modifier = Modifier
                        .align(
                            if (state.handedness == Handedness.RIGHT) {
                                Alignment.CenterEnd
                            } else {
                                Alignment.CenterStart
                            },
                        )
                        .fillMaxHeight(0.75f)
                        .width(32.dp),
                )
            }
        }
    }
}

@Composable
private fun AtAGlanceHeader(
    clockLabel: String,
    subtitle: String,
    widgetCount: Int,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = clockLabel,
            style = MaterialTheme.typography.displaySmall,
            fontWeight = FontWeight.Light,
        )
        Text(
            text = if (widgetCount > 0) "$subtitle • $widgetCount widgets" else subtitle,
            style = MaterialTheme.typography.bodyMedium,
            color = Color(0xFFAAB2BE),
        )
    }
}

@Composable
private fun UtilityResultCard(result: UtilityResult) {
    val label = when (result) {
        is UtilityResult.Calculation -> "${result.expression} = ${result.value}"
        is UtilityResult.Conversion -> result.formatted
        is UtilityResult.BangRedirect -> "${result.bang.name}: ${result.resolvedUrl}"
    }
    Card(
        colors = CardDefaults.cardColors(containerColor = Color(0xFF1D2430)),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            text = label,
            modifier = Modifier.padding(12.dp),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = Color(0xFF9AC5FF),
        )
    }
}

@Composable
private fun AppListRow(
    app: AppEntry,
    notifications: List<NotificationItem>,
    onClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp),
    ) {
        Text(
            text = app.label,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Normal,
        )
        notifications.firstOrNull()?.let { notif ->
            Text(
                text = "${notif.title}: ${notif.text}",
                style = MaterialTheme.typography.bodySmall,
                color = Color(0xFF9EA7B4),
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun PopupFolderRow(
    folder: PopupFolder,
    expanded: Boolean,
    onToggle: () -> Unit,
    onLaunchCanonicalId: (String) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color(0xFF171B21), RoundedCornerShape(12.dp))
            .clickable(onClick = onToggle)
            .padding(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(text = folder.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Text(text = "${folder.appKeys.size}", style = MaterialTheme.typography.labelMedium, color = Color(0xFF9EA7B4))
        }
        if (expanded) {
            Spacer(modifier = Modifier.height(6.dp))
            folder.appKeys.forEach { canonicalId ->
                Text(
                    text = canonicalId.substringBefore('/'),
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFFD0D7E2),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onLaunchCanonicalId(canonicalId) }
                        .padding(vertical = 4.dp),
                )
            }
        }
    }
}

@Composable
fun WaveAlphabetScrollbar(
    buckets: List<Char>,
    handedness: Handedness,
    onSelectBucket: (Char) -> Unit,
    modifier: Modifier = Modifier,
) {
    var pointerY by remember { mutableStateOf<Float?>(null) }
    var trackHeightPx by remember { mutableFloatStateOf(1f) }
    val waveConfig = remember { WaveConfig() }

    Column(
        modifier = modifier
            .onSizeChanged { trackHeightPx = it.height.coerceAtLeast(1).toFloat() }
            .semantics {
                contentDescription = "Alphabetical wave scrollbar"
                customActions = buckets.map { bucket ->
                    CustomAccessibilityAction("Jump to $bucket") {
                        onSelectBucket(bucket)
                        true
                    }
                }
            }
            .pointerInput(buckets) {
                detectVerticalDragGestures(
                    onDragStart = { offset ->
                        pointerY = offset.y
                        val idx = WavePhysicsEngine.indexForY(offset.y, trackHeightPx, buckets.size)
                        buckets.getOrNull(idx)?.let(onSelectBucket)
                    },
                    onVerticalDrag = { change, _ ->
                        pointerY = change.position.y
                        val idx = WavePhysicsEngine.indexForY(change.position.y, trackHeightPx, buckets.size)
                        buckets.getOrNull(idx)?.let(onSelectBucket)
                    },
                    onDragEnd = { pointerY = null },
                    onDragCancel = { pointerY = null },
                )
            },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceEvenly,
    ) {
        val stepPx = trackHeightPx / buckets.size.coerceAtLeast(1)
        buckets.forEachIndexed { idx, bucket ->
            val itemCenterY = (idx + 0.5f) * stepPx
            Text(
                text = bucket.toString(),
                style = MaterialTheme.typography.labelSmall,
                color = if (pointerY != null && WavePhysicsEngine.indexForY(pointerY!!, trackHeightPx, buckets.size) == idx) {
                    Color(0xFF9AC5FF)
                } else {
                    Color(0xFFAAB2BE)
                },
                modifier = Modifier.graphicsLayer {
                    val transform = WavePhysicsEngine.evaluateWave(
                        itemCenterY = itemCenterY,
                        pointerY = pointerY,
                        handedness = handedness,
                        config = waveConfig,
                    )
                    translationX = transform.translationXPx
                    scaleX = transform.scale
                    scaleY = transform.scale
                },
            )
        }
    }
}
