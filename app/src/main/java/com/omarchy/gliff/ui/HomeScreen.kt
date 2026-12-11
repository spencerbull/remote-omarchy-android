package com.omarchy.gliff.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextFieldColors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.omarchy.gliff.transport.DisplayMode
import com.omarchy.gliff.transport.HostProfile
import com.omarchy.gliff.transport.SshAuthMode
import com.omarchy.gliff.transport.SshKeyStore
import com.omarchy.gliff.transport.StoredSshKey
import com.omarchy.gliff.transport.TransportMode

@Composable
fun HomeScreen(
    hosts: List<HostProfile>,
    sshKeys: List<StoredSshKey>,
    keyStore: SshKeyStore,
    activePalette: OmarchyPalette,
    onOpenThemes: () -> Unit,
    onConnect: (HostProfile) -> Unit,
    onSaveHost: (HostProfile) -> Unit,
    onDeleteHost: (String) -> Unit,
    onKeysChanged: () -> Unit,
) {
    val palette = LocalOmarchyPalette.current
    var quickAddress by remember { mutableStateOf("") }
    var editingHost by remember { mutableStateOf<HostProfile?>(null) }
    var showKeysDialog by remember { mutableStateOf(false) }

    Scaffold(
        containerColor = palette.bg,
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .padding(innerPadding)
                .padding(horizontal = 16.dp),
        ) {
            Spacer(Modifier.height(12.dp))

            // Omarchy brand header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .background(palette.surface, RoundedCornerShape(OmarchyRadii.Card))
                        .border(1.dp, palette.borderStrong, RoundedCornerShape(OmarchyRadii.Card)),
                    contentAlignment = Alignment.Center,
                ) {
                    RemoteOmarchyLogoMark(
                        modifier = Modifier.size(22.dp),
                        frameColor = palette.textPrimary,
                        cursorColor = palette.accent,
                    )
                }

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Remote Omarchy",
                        style = MaterialTheme.typography.headlineSmall.copy(fontSize = 18.sp),
                        color = palette.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "HYPRLAND · TAILSCALE",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = 10.sp,
                            letterSpacing = 0.8.sp,
                        ),
                        color = palette.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // Theme swatch picker button
                    Surface(
                        shape = RoundedCornerShape(OmarchyRadii.Sharp),
                        color = palette.surface,
                        border = BorderStroke(1.dp, palette.borderStrong),
                        modifier = Modifier
                            .height(36.dp)
                            .clip(RoundedCornerShape(OmarchyRadii.Sharp))
                            .clickable(onClick = onOpenThemes),
                    ) {
                        Box(
                            modifier = Modifier.padding(horizontal = 9.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            OmarchySwatchStrip(
                                palette = activePalette,
                                swatchSize = 7.dp,
                                borderColor = palette.borderStrong,
                            )
                        }
                    }

                    OutlinedButton(
                        onClick = { showKeysDialog = true },
                        shape = RoundedCornerShape(OmarchyRadii.Sharp),
                        border = BorderStroke(1.dp, palette.borderStrong),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = palette.surface,
                            contentColor = palette.textPrimary,
                        ),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                        modifier = Modifier.height(36.dp),
                    ) {
                        Icon(
                            Icons.Default.Key,
                            contentDescription = "SSH Keys",
                            tint = palette.textSecondary,
                            modifier = Modifier.size(15.dp),
                        )
                        Spacer(Modifier.width(5.dp))
                        Text(
                            "Keys",
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }

                    Button(
                        onClick = { editingHost = HostProfile() },
                        shape = RoundedCornerShape(OmarchyRadii.Sharp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = palette.accent,
                            contentColor = palette.onAccent,
                        ),
                        contentPadding = PaddingValues(horizontal = 11.dp, vertical = 0.dp),
                        modifier = Modifier.height(36.dp),
                    ) {
                        Icon(
                            Icons.Default.Add,
                            contentDescription = "Add Host",
                            modifier = Modifier.size(15.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            "Host",
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }

            Spacer(Modifier.height(14.dp))

            // Quick connect architectural bar
            Surface(
                shape = RoundedCornerShape(OmarchyRadii.Card),
                color = palette.surface,
                border = BorderStroke(1.dp, palette.border),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        value = quickAddress,
                        onValueChange = { quickAddress = it },
                        placeholder = {
                            Text(
                                "user@tailscale-host or tcp://host:9000",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 12.5.sp,
                                color = palette.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        textStyle = MaterialTheme.typography.labelLarge.copy(
                            fontWeight = FontWeight.Normal,
                            color = palette.textPrimary,
                        ),
                        singleLine = true,
                        shape = RoundedCornerShape(OmarchyRadii.Sharp),
                        colors = omarchyTextFieldColors(palette),
                        modifier = Modifier.weight(1f),
                        keyboardOptions = KeyboardOptions(
                            imeAction = ImeAction.Go,
                            autoCorrectEnabled = false,
                        ),
                        keyboardActions = KeyboardActions(
                            onGo = {
                                HostProfile.parseQuickAddress(quickAddress)?.let { parsed ->
                                    onSaveHost(parsed)
                                    onConnect(parsed)
                                }
                            }
                        ),
                    )
                    Spacer(Modifier.width(8.dp))
                    val canQuickConnect = HostProfile.parseQuickAddress(quickAddress) != null
                    Button(
                        onClick = {
                            HostProfile.parseQuickAddress(quickAddress)?.let { parsed ->
                                onSaveHost(parsed)
                                onConnect(parsed)
                            }
                        },
                        enabled = canQuickConnect,
                        shape = RoundedCornerShape(OmarchyRadii.Sharp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = palette.accent,
                            contentColor = palette.onAccent,
                            disabledContainerColor = palette.surfaceElevated,
                            disabledContentColor = palette.textSecondary.copy(alpha = 0.55f),
                        ),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 14.dp),
                    ) {
                        Icon(Icons.Default.PlayArrow, contentDescription = "Connect")
                    }
                }
            }

            Spacer(Modifier.height(16.dp))

            // Section bar with active theme readout
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = "MACHINES",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.sp,
                        ),
                        color = palette.textSecondary,
                    )
                    if (hosts.isNotEmpty()) {
                        Box(
                            modifier = Modifier
                                .background(palette.surfaceElevated, RoundedCornerShape(3.dp))
                                .border(1.dp, palette.border, RoundedCornerShape(3.dp))
                                .padding(horizontal = 5.dp, vertical = 1.dp),
                        ) {
                            Text(
                                text = "${hosts.size}",
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                color = palette.textPrimary,
                            )
                        }
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    modifier = Modifier
                        .clip(RoundedCornerShape(OmarchyRadii.Sharp))
                        .clickable(onClick = onOpenThemes)
                        .padding(horizontal = 4.dp, vertical = 2.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .background(palette.accent, RoundedCornerShape(1.dp)),
                    )
                    Text(
                        text = activePalette.name.ifBlank { "Omarchy" }.uppercase(),
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                        color = palette.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            if (hosts.isEmpty()) {
                EmptyHostsCard(
                    onAddHost = { editingHost = HostProfile() },
                    onOpenKeys = { showKeysDialog = true },
                )
            } else {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(bottom = 24.dp),
                ) {
                    items(hosts, key = { it.id }) { host ->
                        HostCard(
                            host = host,
                            onConnect = { onConnect(host) },
                            onEdit = { editingHost = host },
                            onDelete = { onDeleteHost(host.id) },
                        )
                    }
                }
            }
        }
    }

    editingHost?.let { initial ->
        HostEditorDialog(
            initial = initial,
            sshKeys = sshKeys,
            onDismiss = { editingHost = null },
            onSave = { updated ->
                onSaveHost(updated)
                editingHost = null
            },
            onSaveAndConnect = { updated ->
                onSaveHost(updated)
                editingHost = null
                onConnect(updated)
            },
        )
    }

    if (showKeysDialog) {
        SshKeysDialog(
            sshKeys = sshKeys,
            keyStore = keyStore,
            onDismiss = { showKeysDialog = false },
            onKeysChanged = onKeysChanged,
        )
    }
}

@Composable
private fun EmptyHostsCard(
    onAddHost: () -> Unit,
    onOpenKeys: () -> Unit,
) {
    val palette = LocalOmarchyPalette.current
    Surface(
        shape = RoundedCornerShape(OmarchyRadii.Card),
        color = palette.surface,
        border = BorderStroke(1.dp, palette.border),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(18.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .background(palette.surfaceElevated, RoundedCornerShape(OmarchyRadii.Sharp))
                        .border(1.dp, palette.borderStrong, RoundedCornerShape(OmarchyRadii.Sharp)),
                    contentAlignment = Alignment.Center,
                ) {
                    RemoteOmarchyLogoMark(
                        modifier = Modifier.size(28.dp),
                        frameColor = palette.textPrimary,
                        cursorColor = palette.accent,
                    )
                }
                Column {
                    Text(
                        "Connect to an Omarchy desktop",
                        style = MaterialTheme.typography.titleMedium,
                        color = palette.textPrimary,
                    )
                    Text(
                        "AVC444 4:4:4 · LIVE THEME SYNC",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.accent,
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            Text(
                "Remote Omarchy connects over SSH (via Tailscale SSH, Ed25519 key, or password) and spawns gliff-server --stdio with full 4:4:4 colour for razor-sharp text. You can also connect via direct TCP to gliff-server --listen.",
                style = MaterialTheme.typography.bodyMedium,
                color = palette.textSecondary,
            )
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = onAddHost,
                    shape = RoundedCornerShape(OmarchyRadii.Sharp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = palette.accent,
                        contentColor = palette.onAccent,
                    ),
                ) {
                    Text(
                        "Add Machine",
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
                OutlinedButton(
                    onClick = onOpenKeys,
                    shape = RoundedCornerShape(OmarchyRadii.Sharp),
                    border = BorderStroke(1.dp, palette.borderStrong),
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = palette.textPrimary,
                    ),
                ) {
                    Text(
                        "Setup SSH Key",
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            }
        }
    }
}

@Composable
private fun HostCard(
    host: HostProfile,
    onConnect: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val palette = LocalOmarchyPalette.current
    val remotePalette = remember(host.lastColorsToml, host.lastThemeName) {
        if (host.lastColorsToml.isNotBlank()) {
            OmarchyPalette.fromColorsToml(
                text = host.lastColorsToml,
                name = OmarchyThemes.formatThemeDisplayName(host.lastThemeName),
            )
        } else {
            null
        }
    }
    val railColor = remotePalette?.accent?.toComposeColor() ?: palette.accent
    val cardShape = RoundedCornerShape(OmarchyRadii.Card)

    Surface(
        shape = cardShape,
        color = palette.surface,
        border = BorderStroke(1.dp, palette.border),
        modifier = Modifier
            .fillMaxWidth()
            .clip(cardShape)
            .clickable(onClick = onConnect),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Min),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Architectural theme accent rail on left edge
            Box(
                modifier = Modifier
                    .width(4.dp)
                    .fillMaxHeight()
                    .background(railColor),
            )

            Row(
                modifier = Modifier
                    .weight(1f)
                    .padding(start = 12.dp, top = 12.dp, bottom = 12.dp, end = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = host.displayTitle,
                            style = MaterialTheme.typography.titleMedium,
                            color = palette.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (remotePalette != null) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                                modifier = Modifier
                                    .background(palette.surfaceElevated, RoundedCornerShape(OmarchyRadii.Sharp))
                                    .border(1.dp, palette.border, RoundedCornerShape(OmarchyRadii.Sharp))
                                    .padding(horizontal = 6.dp, vertical = 2.dp),
                            ) {
                                OmarchySwatchStrip(
                                    palette = remotePalette,
                                    swatchSize = 6.dp,
                                    borderColor = palette.borderStrong,
                                )
                                Text(
                                    text = remotePalette.name.ifBlank { host.lastThemeName.ifBlank { "omarchy" } },
                                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.5.sp),
                                    color = palette.textSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(3.dp))

                    Text(
                        text = host.endpointSubtitle,
                        style = MaterialTheme.typography.labelMedium,
                        color = palette.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )

                    Spacer(Modifier.height(8.dp))

                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        BadgeChip(
                            text = if (host.transport == TransportMode.SSH) "SSH" else "TCP",
                            color = if (host.transport == TransportMode.SSH) palette.accent else palette.amber,
                        )
                        BadgeChip(
                            text = when (host.displayMode) {
                                DisplayMode.HEADLESS -> "HEADLESS"
                                DisplayMode.MIRROR_FOCUSED -> "MIRROR"
                                DisplayMode.MIRROR_NAMED -> host.outputName.ifBlank { "OUTPUT" }
                            },
                            color = palette.cyan,
                        )
                        BadgeChip(
                            text = if (host.preferFullChroma && !host.lowBandwidth) "4:4:4" else "4:2:0",
                            color = if (host.preferFullChroma && !host.lowBandwidth) palette.green else palette.textSecondary,
                        )
                    }
                }

                IconButton(onClick = onEdit, modifier = Modifier.size(36.dp)) {
                    Icon(
                        Icons.Default.Edit,
                        contentDescription = "Edit",
                        tint = palette.textSecondary,
                        modifier = Modifier.size(18.dp),
                    )
                }
                IconButton(onClick = onDelete, modifier = Modifier.size(36.dp)) {
                    Icon(
                        Icons.Default.Delete,
                        contentDescription = "Delete",
                        tint = palette.red,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun BadgeChip(text: String, color: Color) {
    val palette = LocalOmarchyPalette.current
    val fillAlpha = if (palette.isLight) 0.12f else 0.14f
    val borderAlpha = if (palette.isLight) 0.35f else 0.38f
    Box(
        modifier = Modifier
            .background(color.copy(alpha = fillAlpha), RoundedCornerShape(OmarchyRadii.Sharp))
            .border(1.dp, color.copy(alpha = borderAlpha), RoundedCornerShape(OmarchyRadii.Sharp))
            .padding(horizontal = 6.dp, vertical = 2.dp),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
            color = color,
        )
    }
}

@Composable
private fun omarchyTextFieldColors(palette: OmarchyColors): TextFieldColors =
    OutlinedTextFieldDefaults.colors(
        focusedTextColor = palette.textPrimary,
        unfocusedTextColor = palette.textPrimary,
        cursorColor = palette.accent,
        focusedBorderColor = palette.accent,
        unfocusedBorderColor = palette.borderStrong,
        focusedContainerColor = palette.surfaceElevated.copy(alpha = 0.55f),
        unfocusedContainerColor = palette.surfaceElevated.copy(alpha = 0.35f),
        focusedLabelColor = palette.accent,
        unfocusedLabelColor = palette.textSecondary,
        focusedPlaceholderColor = palette.textSecondary,
        unfocusedPlaceholderColor = palette.textSecondary,
    )

@Composable
private fun omarchyFilterChipColors(palette: OmarchyColors) = FilterChipDefaults.filterChipColors(
    containerColor = palette.surfaceElevated,
    labelColor = palette.textSecondary,
    selectedContainerColor = palette.accent.copy(alpha = if (palette.isLight) 0.16f else 0.22f),
    selectedLabelColor = palette.textPrimary,
    selectedLeadingIconColor = palette.accent,
)

@Composable
private fun omarchyFilterChipBorder(palette: OmarchyColors, selected: Boolean) =
    FilterChipDefaults.filterChipBorder(
        enabled = true,
        selected = selected,
        borderColor = palette.borderStrong,
        selectedBorderColor = palette.accent,
        borderWidth = 1.dp,
        selectedBorderWidth = 1.dp,
    )

@Composable
private fun HostEditorDialog(
    initial: HostProfile,
    sshKeys: List<StoredSshKey>,
    onDismiss: () -> Unit,
    onSave: (HostProfile) -> Unit,
    onSaveAndConnect: (HostProfile) -> Unit,
) {
    val palette = LocalOmarchyPalette.current
    val tfColors = omarchyTextFieldColors(palette)
    val chipColors = omarchyFilterChipColors(palette)

    var name by remember { mutableStateOf(initial.name) }
    var transport by remember { mutableStateOf(initial.transport) }
    var host by remember { mutableStateOf(initial.host) }
    var portText by remember { mutableStateOf(initial.port.toString()) }
    var username by remember { mutableStateOf(initial.username) }
    var authMode by remember { mutableStateOf(initial.authMode) }
    var sshKeyId by remember { mutableStateOf(initial.sshKeyId ?: sshKeys.firstOrNull()?.id) }
    var password by remember { mutableStateOf(initial.password) }
    var displayMode by remember { mutableStateOf(initial.displayMode) }
    var outputName by remember { mutableStateOf(initial.outputName) }
    var preferFullChroma by remember { mutableStateOf(initial.preferFullChroma) }
    var lowBandwidth by remember { mutableStateOf(initial.lowBandwidth) }
    var serverBin by remember { mutableStateOf(initial.serverBin) }

    fun buildProfile(): HostProfile = initial.copy(
        name = name.trim(),
        transport = transport,
        host = host.trim(),
        port = portText.toIntOrNull()?.coerceIn(1, 65535)
            ?: if (transport == TransportMode.SSH) 22 else 9000,
        username = username.trim(),
        authMode = authMode,
        sshKeyId = sshKeyId,
        password = password,
        displayMode = displayMode,
        outputName = outputName.trim(),
        preferFullChroma = preferFullChroma,
        lowBandwidth = lowBandwidth,
        serverBin = serverBin.trim().ifEmpty { "gliff-server" },
    )

    val isValid = host.trim().isNotEmpty() &&
        (transport == TransportMode.TCP || username.trim().isNotEmpty())

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(OmarchyRadii.Dialog),
        containerColor = palette.surface,
        titleContentColor = palette.textPrimary,
        textContentColor = palette.textPrimary,
        title = {
            Text(
                if (initial.host.isEmpty()) "ADD MACHINE" else "EDIT MACHINE",
                style = MaterialTheme.typography.labelLarge.copy(
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.8.sp,
                ),
                color = palette.textPrimary,
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Label (optional)") },
                    placeholder = { Text("omarchy-workstation") },
                    singleLine = true,
                    shape = RoundedCornerShape(OmarchyRadii.Sharp),
                    colors = tfColors,
                    modifier = Modifier.fillMaxWidth(),
                )

                Text("TRANSPORT", style = MaterialTheme.typography.labelSmall, color = palette.textSecondary)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = transport == TransportMode.SSH,
                        onClick = {
                            transport = TransportMode.SSH
                            if (portText == "9000") portText = "22"
                        },
                        shape = RoundedCornerShape(OmarchyRadii.Sharp),
                        colors = chipColors,
                        border = omarchyFilterChipBorder(palette, transport == TransportMode.SSH),
                        label = { Text("SSH (Tailscale)", style = MaterialTheme.typography.labelSmall) },
                    )
                    FilterChip(
                        selected = transport == TransportMode.TCP,
                        onClick = {
                            transport = TransportMode.TCP
                            if (portText == "22") portText = "9000"
                        },
                        shape = RoundedCornerShape(OmarchyRadii.Sharp),
                        colors = chipColors,
                        border = omarchyFilterChipBorder(palette, transport == TransportMode.TCP),
                        label = { Text("Direct TCP", style = MaterialTheme.typography.labelSmall) },
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = host,
                        onValueChange = { host = it },
                        label = { Text("Host / Tailscale IP") },
                        placeholder = { Text("100.x.y.z or magicdns") },
                        singleLine = true,
                        shape = RoundedCornerShape(OmarchyRadii.Sharp),
                        colors = tfColors,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = portText,
                        onValueChange = { portText = it.filter { ch -> ch.isDigit() } },
                        label = { Text("Port") },
                        singleLine = true,
                        shape = RoundedCornerShape(OmarchyRadii.Sharp),
                        colors = tfColors,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.width(86.dp),
                    )
                }

                if (transport == TransportMode.SSH) {
                    OutlinedTextField(
                        value = username,
                        onValueChange = { username = it },
                        label = { Text("SSH Username") },
                        singleLine = true,
                        shape = RoundedCornerShape(OmarchyRadii.Sharp),
                        colors = tfColors,
                        modifier = Modifier.fillMaxWidth(),
                    )

                    Text("SSH AUTH", style = MaterialTheme.typography.labelSmall, color = palette.textSecondary)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(
                            SshAuthMode.AUTO to "Auto",
                            SshAuthMode.TAILSCALE_SSH to "Tailscale",
                            SshAuthMode.PRIVATE_KEY to "Key",
                            SshAuthMode.PASSWORD to "Pass",
                        ).forEach { (mode, label) ->
                            val selected = authMode == mode
                            FilterChip(
                                selected = selected,
                                onClick = { authMode = mode },
                                shape = RoundedCornerShape(OmarchyRadii.Sharp),
                                colors = chipColors,
                                border = omarchyFilterChipBorder(palette, selected),
                                label = { Text(label, fontSize = 11.sp, fontFamily = FontFamily.Monospace) },
                            )
                        }
                    }

                    if (authMode == SshAuthMode.PRIVATE_KEY || authMode == SshAuthMode.AUTO) {
                        if (sshKeys.isEmpty()) {
                            Text(
                                "No SSH keys yet — create one in Keys (or use Tailscale SSH / Password).",
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.amber,
                            )
                        } else {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                sshKeys.forEach { k ->
                                    val selected = sshKeyId == k.id
                                    FilterChip(
                                        selected = selected,
                                        onClick = { sshKeyId = k.id },
                                        shape = RoundedCornerShape(OmarchyRadii.Sharp),
                                        colors = chipColors,
                                        border = omarchyFilterChipBorder(palette, selected),
                                        label = { Text(k.name, fontSize = 11.sp, fontFamily = FontFamily.Monospace) },
                                    )
                                }
                            }
                        }
                    }

                    if (authMode == SshAuthMode.PASSWORD || authMode == SshAuthMode.AUTO) {
                        OutlinedTextField(
                            value = password,
                            onValueChange = { password = it },
                            label = { Text("Password (optional in Auto)") },
                            singleLine = true,
                            shape = RoundedCornerShape(OmarchyRadii.Sharp),
                            colors = tfColors,
                            visualTransformation = PasswordVisualTransformation(),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    Text("DISPLAY MODE", style = MaterialTheme.typography.labelSmall, color = palette.textSecondary)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(
                            DisplayMode.HEADLESS to "Headless",
                            DisplayMode.MIRROR_FOCUSED to "Mirror",
                            DisplayMode.MIRROR_NAMED to "Named",
                        ).forEach { (mode, label) ->
                            val selected = displayMode == mode
                            FilterChip(
                                selected = selected,
                                onClick = { displayMode = mode },
                                shape = RoundedCornerShape(OmarchyRadii.Sharp),
                                colors = chipColors,
                                border = omarchyFilterChipBorder(palette, selected),
                                label = { Text(label, fontSize = 11.sp, fontFamily = FontFamily.Monospace) },
                            )
                        }
                    }

                    if (displayMode == DisplayMode.MIRROR_NAMED) {
                        OutlinedTextField(
                            value = outputName,
                            onValueChange = { outputName = it },
                            label = { Text("Output Name (e.g. DP-1)") },
                            singleLine = true,
                            shape = RoundedCornerShape(OmarchyRadii.Sharp),
                            colors = tfColors,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    OutlinedTextField(
                        value = serverBin,
                        onValueChange = { serverBin = it },
                        label = { Text("Remote gliff-server command") },
                        singleLine = true,
                        shape = RoundedCornerShape(OmarchyRadii.Sharp),
                        colors = tfColors,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                HorizontalDivider(thickness = 1.dp, color = palette.border)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            "4:4:4 Sharp Text (Dual420)",
                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                            color = palette.textPrimary,
                        )
                        Text(
                            "Full chroma resolution via AVC444 GPU recombine",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.textSecondary,
                        )
                    }
                    Switch(
                        checked = preferFullChroma && !lowBandwidth,
                        onCheckedChange = { enabled ->
                            preferFullChroma = enabled
                            lowBandwidth = !enabled
                        },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = palette.onAccent,
                            checkedTrackColor = palette.accent,
                            checkedBorderColor = palette.accent,
                            uncheckedThumbColor = palette.textSecondary,
                            uncheckedTrackColor = palette.surfaceElevated,
                            uncheckedBorderColor = palette.borderStrong,
                        ),
                    )
                }
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TextButton(
                    onClick = { onSave(buildProfile()) },
                    enabled = isValid,
                    shape = RoundedCornerShape(OmarchyRadii.Sharp),
                    colors = ButtonDefaults.textButtonColors(contentColor = palette.textPrimary),
                ) {
                    Text("Save", style = MaterialTheme.typography.labelLarge)
                }
                Button(
                    onClick = { onSaveAndConnect(buildProfile()) },
                    enabled = isValid,
                    shape = RoundedCornerShape(OmarchyRadii.Sharp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = palette.accent,
                        contentColor = palette.onAccent,
                    ),
                ) {
                    Text("Connect", style = MaterialTheme.typography.labelLarge)
                }
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                shape = RoundedCornerShape(OmarchyRadii.Sharp),
                colors = ButtonDefaults.textButtonColors(contentColor = palette.textSecondary),
            ) {
                Text("Cancel", style = MaterialTheme.typography.labelLarge)
            }
        },
    )
}

@Composable
private fun SshKeysDialog(
    sshKeys: List<StoredSshKey>,
    keyStore: SshKeyStore,
    onDismiss: () -> Unit,
    onKeysChanged: () -> Unit,
) {
    val palette = LocalOmarchyPalette.current
    val tfColors = omarchyTextFieldColors(palette)
    val context = LocalContext.current
    var showImport by remember { mutableStateOf(false) }
    var importName by remember { mutableStateOf("Imported Key") }
    var importPem by remember { mutableStateOf("") }
    var importPass by remember { mutableStateOf("") }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(OmarchyRadii.Dialog),
        containerColor = palette.surface,
        titleContentColor = palette.textPrimary,
        textContentColor = palette.textPrimary,
        title = {
            Text(
                "SSH KEYS",
                style = MaterialTheme.typography.labelLarge.copy(
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.8.sp,
                ),
                color = palette.textPrimary,
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    "Generate an Ed25519 key and add its public key to ~/.ssh/authorized_keys on your remote Omarchy machine (or use Tailscale SSH with no keys).",
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.textSecondary,
                )

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            errorMsg = null
                            runCatching {
                                keyStore.generateEd25519Key("Ed25519 #${sshKeys.size + 1}")
                                onKeysChanged()
                            }.onFailure { errorMsg = it.message ?: it.javaClass.simpleName }
                        },
                        shape = RoundedCornerShape(OmarchyRadii.Sharp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = palette.accent,
                            contentColor = palette.onAccent,
                        ),
                    ) {
                        Text("Generate Ed25519", style = MaterialTheme.typography.labelMedium)
                    }
                    OutlinedButton(
                        onClick = { showImport = !showImport },
                        shape = RoundedCornerShape(OmarchyRadii.Sharp),
                        border = BorderStroke(1.dp, palette.borderStrong),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = palette.textPrimary),
                    ) {
                        Text(
                            if (showImport) "Hide Import" else "Import Key",
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                }

                if (showImport) {
                    OutlinedTextField(
                        value = importName,
                        onValueChange = { importName = it },
                        label = { Text("Key Name") },
                        singleLine = true,
                        shape = RoundedCornerShape(OmarchyRadii.Sharp),
                        colors = tfColors,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = importPem,
                        onValueChange = { importPem = it },
                        label = { Text("Private Key (OpenSSH / PEM)") },
                        minLines = 3,
                        maxLines = 5,
                        shape = RoundedCornerShape(OmarchyRadii.Sharp),
                        colors = tfColors,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = importPass,
                        onValueChange = { importPass = it },
                        label = { Text("Passphrase (if encrypted)") },
                        singleLine = true,
                        shape = RoundedCornerShape(OmarchyRadii.Sharp),
                        colors = tfColors,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Button(
                        onClick = {
                            errorMsg = null
                            runCatching {
                                keyStore.importPrivateKey(importName, importPem, importPass.ifEmpty { null })
                                importPem = ""
                                importPass = ""
                                showImport = false
                                onKeysChanged()
                            }.onFailure { errorMsg = it.message }
                        },
                        enabled = importPem.isNotBlank(),
                        shape = RoundedCornerShape(OmarchyRadii.Sharp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = palette.accent,
                            contentColor = palette.onAccent,
                        ),
                    ) {
                        Text("Save Imported Key", style = MaterialTheme.typography.labelMedium)
                    }
                }

                errorMsg?.let {
                    Text(it, color = palette.red, style = MaterialTheme.typography.labelSmall)
                }

                sshKeys.forEach { key ->
                    Surface(
                        shape = RoundedCornerShape(OmarchyRadii.Card),
                        color = palette.surfaceElevated,
                        border = BorderStroke(1.dp, palette.border),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.padding(10.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    key.name,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = palette.textPrimary,
                                )
                                Row {
                                    IconButton(
                                        onClick = {
                                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                            cm.setPrimaryClip(ClipData.newPlainText("SSH Public Key", key.publicKeyOpenSsh))
                                            Toast.makeText(context, "Public key copied", Toast.LENGTH_SHORT).show()
                                        }
                                    ) {
                                        Icon(
                                            Icons.Default.ContentCopy,
                                            contentDescription = "Copy public key",
                                            tint = palette.textSecondary,
                                        )
                                    }
                                    IconButton(
                                        onClick = {
                                            keyStore.deleteKey(key.id)
                                            onKeysChanged()
                                        }
                                    ) {
                                        Icon(
                                            Icons.Default.Delete,
                                            contentDescription = "Delete key",
                                            tint = palette.red,
                                        )
                                    }
                                }
                            }
                            Text(
                                text = key.publicKeyOpenSsh,
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.textSecondary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }

                TextButton(
                    onClick = {
                        keyStore.clearKnownHosts()
                        Toast.makeText(context, "Cleared known_hosts", Toast.LENGTH_SHORT).show()
                    },
                    shape = RoundedCornerShape(OmarchyRadii.Sharp),
                ) {
                    Text(
                        "Reset Trusted Hosts (known_hosts)",
                        color = palette.amber,
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = onDismiss,
                shape = RoundedCornerShape(OmarchyRadii.Sharp),
                colors = ButtonDefaults.textButtonColors(contentColor = palette.accent),
            ) {
                Text("Done", style = MaterialTheme.typography.labelLarge)
            }
        },
    )
}
