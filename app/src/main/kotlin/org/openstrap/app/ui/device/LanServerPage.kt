package org.openstrap.app.ui.device

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.PersistableBundle
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import org.openstrap.app.R
import org.openstrap.app.data.settings.LanServerConfig
import org.openstrap.app.lan.LanPauseReason
import org.openstrap.app.lan.LanQr
import org.openstrap.app.lan.LanServerController
import org.openstrap.app.lan.LanServerState
import org.openstrap.app.ui.glow.ActionRow
import org.openstrap.app.ui.glow.BannerKind
import org.openstrap.app.ui.glow.ButtonPair
import org.openstrap.app.ui.glow.GlowType
import org.openstrap.app.ui.glow.HaloBanner
import org.openstrap.app.ui.glow.HaloPageHeader
import org.openstrap.app.ui.glow.HaloPageList
import org.openstrap.app.ui.glow.HaloSheet
import org.openstrap.app.ui.glow.NavRow
import org.openstrap.app.ui.glow.PageGroup
import org.openstrap.app.ui.glow.PageVariant
import org.openstrap.app.ui.glow.SwitchRow
import org.openstrap.app.ui.theme.AppIcons
import org.openstrap.app.ui.theme.Space

private const val FINGERPRINT_PREVIEW_CHARS = 23
private const val MASK_MIN_LEN = 8
private const val MASK_EDGE_CHARS = 4
private const val PORT_MAX_DIGITS = 5
private const val QR_CELL_OVERLAP_PX = 0.5f
private val QR_CORNER_DP = 16.dp
private val QR_PAD_DP = 14.dp
private val QR_SIZE_DP = 196.dp

/** Short summary shown under the "Local server" row on the You page. */
@Composable
@ReadOnlyComposable
fun lanServerSummary(state: LanServerState): String = when (state) {
    LanServerState.Off -> stringResource(R.string.you_lan_summary_off)
    is LanServerState.Running -> stringResource(R.string.you_lan_summary_running, state.port)
    is LanServerState.Paused -> when (state.reason) {
        LanPauseReason.NOT_ON_WIFI -> stringResource(R.string.you_lan_summary_paused_wifi)
        LanPauseReason.NOT_CHARGING -> stringResource(R.string.you_lan_summary_paused_charging)
    }
    is LanServerState.Error -> stringResource(R.string.you_lan_summary_error)
}

/**
 * You -> Your data -> Local server settings page (Halo Settings rules).
 */
@Composable
fun LanServerPage(
    config: LanServerConfig,
    state: LanServerState,
    contentPadding: PaddingValues,
    onEnableChange: (Boolean) -> Unit,
    onPortChange: (Int) -> Unit,
    onAllowLiveHrChange: (Boolean) -> Unit,
    onMdnsChange: (Boolean) -> Unit,
    onWifiOnlyChange: (Boolean) -> Unit,
    onChargingOnlyChange: (Boolean) -> Unit,
    onRotateToken: () -> Unit,
    onBack: () -> Unit,
) {
    BackHandler(onBack = onBack)
    val context = LocalContext.current
    var portDialogOpen by remember { mutableStateOf(false) }
    val clipLabel = stringResource(R.string.you_lan_clip_label)
    val copiedMsg = stringResource(R.string.you_lan_copied)
    val rotatedMsg = stringResource(R.string.you_lan_token_rotated)

    fun copyToClipboard(text: String, sensitive: Boolean = false) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        val clip = ClipData.newPlainText(clipLabel, text)
        if (sensitive && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            clip.description.extras = PersistableBundle().apply {
                putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
            }
        }
        cm.setPrimaryClip(clip)
        Toast.makeText(context, copiedMsg, Toast.LENGTH_SHORT).show()
    }

    HaloPageList(contentPadding, variant = PageVariant.Settings) {
        item { HaloPageHeader(stringResource(R.string.you_lan_title), onBack) }
        if (state !is LanServerState.Off) {
            item { LanStatusBanner(state) }
        }
        item {
            PageGroup(footnote = stringResource(R.string.you_lan_main_footnote)) {
                SwitchRow(
                    title = stringResource(R.string.you_lan_enable),
                    subtitle = stringResource(R.string.you_lan_enable_note),
                    checked = config.enabled,
                    onChange = onEnableChange,
                    divider = false,
                )
                NavRow(
                    title = stringResource(R.string.you_lan_port),
                    value = config.port.toString(),
                    onClick = { portDialogOpen = true },
                )
            }
        }
        if (config.enabled) {
            item { LanPairingGroup(config, state, onCopy = ::copyToClipboard) }
        }
        item {
            LanOptionsGroup(
                config = config,
                onAllowLiveHrChange = onAllowLiveHrChange,
                onMdnsChange = onMdnsChange,
                onWifiOnlyChange = onWifiOnlyChange,
                onChargingOnlyChange = onChargingOnlyChange,
            )
        }
        if (config.enabled) {
            item {
                PageGroup(footnote = stringResource(R.string.you_lan_rotate_note)) {
                    ActionRow(
                        label = stringResource(R.string.you_lan_rotate_token),
                        onClick = {
                            onRotateToken()
                            Toast.makeText(context, rotatedMsg, Toast.LENGTH_SHORT).show()
                        },
                        destructive = true,
                        divider = false,
                    )
                }
            }
        }
    }

    if (portDialogOpen) {
        PortDialog(
            currentPort = config.port,
            onDismiss = { portDialogOpen = false },
            onSave = { port ->
                onPortChange(port)
                portDialogOpen = false
            },
        )
    }
}

@Composable
private fun LanStatusBanner(state: LanServerState) {
    when (state) {
        is LanServerState.Running -> {
            val addr = "${state.hostAddress ?: "0.0.0.0"}:${state.port}"
            val clients = pluralStringResource(R.plurals.you_lan_clients, state.activeClients, state.activeClients)
            HaloBanner(
                BannerKind.Good,
                stringResource(R.string.you_lan_banner_running),
                note = stringResource(R.string.you_lan_banner_running_note, addr, clients),
            )
        }
        is LanServerState.Paused -> {
            val note = when (state.reason) {
                LanPauseReason.NOT_ON_WIFI -> stringResource(R.string.you_lan_banner_paused_wifi)
                LanPauseReason.NOT_CHARGING -> stringResource(R.string.you_lan_banner_paused_charging)
            }
            HaloBanner(BannerKind.Warn, stringResource(R.string.you_lan_banner_paused), note = note)
        }
        is LanServerState.Error -> {
            HaloBanner(BannerKind.Problem, stringResource(R.string.you_lan_banner_error), note = state.message)
        }
        LanServerState.Off -> Unit
    }
}

@Composable
private fun LanPairingGroup(
    config: LanServerConfig,
    state: LanServerState,
    onCopy: (String, Boolean) -> Unit,
) {
    val running = state as? LanServerState.Running
    val host = running?.hostAddress
    val port = running?.port ?: config.port
    val addressText = if (host != null) "https://$host:$port" else stringResource(R.string.you_lan_address_unknown)
    val fingerprint = running?.formattedFingerprint
    val pairingUri = if (host != null && config.token.isNotEmpty()) {
        LanServerController.pairingUri(host, port, config.token, running.fingerprintSha256)
    } else {
        null
    }

    PageGroup(
        heading = stringResource(R.string.you_lan_group_pairing),
        footnote = stringResource(R.string.you_lan_qr_note),
    ) {
        if (pairingUri != null) {
            LanQrCard(pairingUri, onCopy = { onCopy(it, true) })
        }
        NavRow(
            title = stringResource(R.string.you_lan_address),
            value = addressText,
            onClick = if (host != null) ({ onCopy(addressText, false) }) else null,
            below = true,
            divider = pairingUri != null,
            icon = AppIcons.Copy,
        )
        if (config.token.isNotEmpty()) {
            NavRow(
                title = stringResource(R.string.you_lan_token),
                value = maskToken(config.token),
                onClick = { onCopy(config.token, true) },
                below = true,
                icon = AppIcons.Copy,
            )
        }
        if (fingerprint != null) {
            NavRow(
                title = stringResource(R.string.you_lan_fingerprint),
                value = fingerprint.take(FINGERPRINT_PREVIEW_CHARS),
                onClick = { onCopy(running.fingerprintSha256, false) },
                below = true,
                icon = AppIcons.Copy,
            )
        }
    }
}

@Composable
private fun LanOptionsGroup(
    config: LanServerConfig,
    onAllowLiveHrChange: (Boolean) -> Unit,
    onMdnsChange: (Boolean) -> Unit,
    onWifiOnlyChange: (Boolean) -> Unit,
    onChargingOnlyChange: (Boolean) -> Unit,
) {
    PageGroup(heading = stringResource(R.string.you_lan_group_options)) {
        SwitchRow(
            title = stringResource(R.string.you_lan_live_hr),
            subtitle = stringResource(R.string.you_lan_live_hr_note),
            checked = config.allowLiveHeartRate,
            onChange = onAllowLiveHrChange,
            divider = false,
        )
        SwitchRow(
            title = stringResource(R.string.you_lan_mdns),
            subtitle = stringResource(R.string.you_lan_mdns_note),
            checked = config.mdnsEnabled,
            onChange = onMdnsChange,
        )
        SwitchRow(
            title = stringResource(R.string.you_lan_wifi_only),
            subtitle = stringResource(R.string.you_lan_wifi_only_note),
            checked = config.wifiOnly,
            onChange = onWifiOnlyChange,
        )
        SwitchRow(
            title = stringResource(R.string.you_lan_charging_only),
            subtitle = stringResource(R.string.you_lan_charging_only_note),
            checked = config.chargingOnly,
            onChange = onChargingOnlyChange,
        )
    }
}

@Composable
private fun LanQrCard(
    payload: String,
    onCopy: (String) -> Unit,
) {
    val matrix = remember(payload) { LanQr.encode(payload) } ?: return
    val copyLabel = stringResource(R.string.you_lan_copy)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClickLabel = copyLabel, role = Role.Button) { onCopy(payload) }
            .padding(vertical = Space.S20),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(QR_CORNER_DP))
                .background(Color.White)
                .padding(QR_PAD_DP),
        ) {
            Canvas(modifier = Modifier.size(QR_SIZE_DP)) {
                val cell = size.width / matrix.size
                for (y in 0 until matrix.size) {
                    for (x in 0 until matrix.size) {
                        if (matrix[x, y]) {
                            drawRect(
                                color = Color.Black,
                                topLeft = Offset(x * cell, y * cell),
                                size = Size(cell + QR_CELL_OVERLAP_PX, cell + QR_CELL_OVERLAP_PX),
                            )
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(Space.S8))
        Text(
            text = copyLabel,
            style = GlowType.secondary,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun PortDialog(
    currentPort: Int,
    onDismiss: () -> Unit,
    onSave: (Int) -> Unit,
) {
    var text by remember(currentPort) { mutableStateOf(currentPort.toString()) }
    val parsed = text.toIntOrNull()
    val valid = parsed != null && parsed in LanServerConfig.MIN_PORT..LanServerConfig.MAX_PORT

    HaloSheet(
        onDismiss = onDismiss,
        title = stringResource(R.string.you_lan_port_dialog_title),
        footer = {
            ButtonPair(
                left = stringResource(R.string.you_lan_port_cancel),
                onLeft = onDismiss,
                right = stringResource(R.string.you_lan_port_save),
                onRight = { parsed?.let(onSave) },
                rightEnabled = valid,
            )
        },
    ) {
        OutlinedTextField(
            value = text,
            onValueChange = { next -> text = next.filter(Char::isDigit).take(PORT_MAX_DIGITS) },
            singleLine = true,
            label = { Text(stringResource(R.string.you_lan_port_dialog_hint)) },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            isError = !valid,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

private fun maskToken(token: String): String =
    if (token.length <= MASK_MIN_LEN) token else "${token.take(MASK_EDGE_CHARS)}...${token.takeLast(MASK_EDGE_CHARS)}"
