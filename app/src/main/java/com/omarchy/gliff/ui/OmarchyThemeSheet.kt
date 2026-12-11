package com.omarchy.gliff.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private enum class ThemeFilter(val label: String) {
    ALL("ALL"),
    DARK("DARK"),
    LIGHT("LIGHT"),
}

/**
 * Sleek Omarchy theme selector & live-sync control sheet.
 * Allows toggling "Follow Remote Theme" (enabled by default) and previewing/selecting
 * any of the built-in authentic Omarchy OS themes in real time.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OmarchyThemeSheet(
    activePalette: OmarchyPalette,
    selectedPresetId: String,
    followRemoteTheme: Boolean,
    isFollowingLiveRemote: Boolean,
    remoteThemeName: String?,
    onToggleFollowRemote: (Boolean) -> Unit,
    onSelectPreset: (OmarchyThemePreset) -> Unit,
    onDismiss: () -> Unit,
) {
    val palette = LocalOmarchyPalette.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var filter by remember { mutableStateOf(ThemeFilter.ALL) }

    val filteredThemes = remember(filter) {
        when (filter) {
            ThemeFilter.ALL -> OmarchyThemes.all
            ThemeFilter.DARK -> OmarchyThemes.all.filter { it.palette.mode == OmarchyMode.DARK }
            ThemeFilter.LIGHT -> OmarchyThemes.all.filter { it.palette.mode == OmarchyMode.LIGHT }
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = OmarchyRadii.Dialog, topEnd = OmarchyRadii.Dialog),
        containerColor = palette.surface,
        contentColor = palette.textPrimary,
        dragHandle = {
            Box(
                modifier = Modifier
                    .padding(top = 10.dp, bottom = 6.dp)
                    .size(width = 36.dp, height = 3.dp)
                    .background(palette.borderStrong, RoundedCornerShape(2.dp)),
            )
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp),
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .background(palette.surfaceElevated, RoundedCornerShape(OmarchyRadii.Sharp))
                        .border(1.dp, palette.borderStrong, RoundedCornerShape(OmarchyRadii.Sharp)),
                    contentAlignment = Alignment.Center,
                ) {
                    OmarchyLogoMark(
                        modifier = Modifier.size(16.dp),
                        color = palette.accent,
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "OMARCHY THEMES",
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                        color = palette.textPrimary,
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .background(
                                    if (isFollowingLiveRemote) palette.green else palette.accent,
                                    RoundedCornerShape(1.dp),
                                ),
                        )
                        Text(
                            text = if (isFollowingLiveRemote) {
                                "REMOTE · ${remoteThemeName?.ifBlank { activePalette.name } ?: activePalette.name}"
                            } else {
                                "ACTIVE · ${activePalette.name.ifBlank { selectedPresetId }}"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = if (isFollowingLiveRemote) palette.green else palette.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                IconButton(onClick = onDismiss, modifier = Modifier.size(32.dp)) {
                    Icon(
                        Icons.Default.Close,
                        contentDescription = "Close",
                        tint = palette.textSecondary,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }

            Spacer(Modifier.height(12.dp))

            // Follow Remote Theme toggle card
            Surface(
                shape = RoundedCornerShape(OmarchyRadii.Card),
                color = palette.surfaceElevated,
                border = BorderStroke(
                    width = 1.dp,
                    color = if (isFollowingLiveRemote) palette.green.copy(alpha = 0.7f) else palette.border,
                ),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        Icons.Default.Sync,
                        contentDescription = null,
                        tint = if (followRemoteTheme) palette.accent else palette.textSecondary,
                        modifier = Modifier.size(18.dp),
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Follow Remote Theme",
                            style = MaterialTheme.typography.titleMedium.copy(fontSize = 14.sp),
                            color = palette.textPrimary,
                        )
                        Text(
                            text = "Auto-sync with remote Omarchy colors.toml over SSH",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.textSecondary,
                        )
                    }
                    Switch(
                        checked = followRemoteTheme,
                        onCheckedChange = onToggleFollowRemote,
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = palette.onAccent,
                            checkedTrackColor = palette.accent,
                            checkedBorderColor = palette.accent,
                            uncheckedThumbColor = palette.textSecondary,
                            uncheckedTrackColor = palette.surface,
                            uncheckedBorderColor = palette.borderStrong,
                        ),
                    )
                }
            }

            Spacer(Modifier.height(12.dp))

            // Filter row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val darkCount = remember { OmarchyThemes.all.count { it.palette.mode == OmarchyMode.DARK } }
                val lightCount = remember { OmarchyThemes.all.count { it.palette.mode == OmarchyMode.LIGHT } }
                ThemeFilter.entries.forEach { tab ->
                    val selected = filter == tab
                    val count = when (tab) {
                        ThemeFilter.ALL -> OmarchyThemes.all.size
                        ThemeFilter.DARK -> darkCount
                        ThemeFilter.LIGHT -> lightCount
                    }
                    Surface(
                        shape = RoundedCornerShape(OmarchyRadii.Sharp),
                        color = if (selected) palette.accent else palette.surfaceElevated,
                        border = BorderStroke(1.dp, if (selected) palette.accent else palette.border),
                        modifier = Modifier.clickable { filter = tab },
                    ) {
                        Text(
                            text = "${tab.label} ($count)",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            ),
                            color = if (selected) palette.onAccent else palette.textSecondary,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        )
                    }
                }
            }

            Spacer(Modifier.height(10.dp))
            HorizontalDivider(thickness = 1.dp, color = palette.border)
            Spacer(Modifier.height(10.dp))

            // Theme catalog grid
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(bottom = 20.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp),
            ) {
                items(filteredThemes, key = { it.id }) { preset ->
                    val isSelected = !isFollowingLiveRemote && preset.id == selectedPresetId
                    ThemePresetTile(
                        preset = preset,
                        selected = isSelected,
                        selectionBorder = palette.accent,
                        selectionCheckBg = palette.accent,
                        selectionCheckFg = palette.onAccent,
                        onClick = { onSelectPreset(preset) },
                    )
                }
            }
        }
    }
}

@Composable
private fun ThemePresetTile(
    preset: OmarchyThemePreset,
    selected: Boolean,
    selectionBorder: Color,
    selectionCheckBg: Color,
    selectionCheckFg: Color,
    onClick: () -> Unit,
) {
    val p = preset.palette
    val previewColors = remember(preset.id) { p.toImmediateColors() }
    val shape = RoundedCornerShape(OmarchyRadii.Card)

    Surface(
        shape = shape,
        color = previewColors.surface,
        border = BorderStroke(
            width = if (selected) 2.dp else 1.dp,
            color = if (selected) selectionBorder else previewColors.borderStrong,
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .clickable(onClick = onClick),
    ) {
        Column {
            // Mini Omarchy window header bar rendered in the preset's own palette
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(previewColors.bg)
                    .padding(horizontal = 8.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                OmarchySwatchStrip(
                    palette = p,
                    swatchSize = 7.dp,
                    borderColor = previewColors.borderStrong,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = if (p.isLight) "LIGHT" else "DARK",
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp),
                        color = previewColors.textSecondary,
                    )
                    if (selected) {
                        Box(
                            modifier = Modifier
                                .size(14.dp)
                                .background(selectionCheckBg, RoundedCornerShape(2.dp)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                Icons.Default.Check,
                                contentDescription = "Selected",
                                tint = selectionCheckFg,
                                modifier = Modifier.size(10.dp),
                            )
                        }
                    }
                }
            }

            // Bottom accent rule & title
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp)
                    .background(previewColors.accent),
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = preset.displayName,
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                    ),
                    color = previewColors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.width(4.dp))
            }
        }
    }
}
