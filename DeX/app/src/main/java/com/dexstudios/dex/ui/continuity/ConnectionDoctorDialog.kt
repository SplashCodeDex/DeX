package com.dexstudios.dex.ui.continuity

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dexstudios.dex.R
import com.dexstudios.dex.core.designsystem.components.buttons.DeXButton
import com.dexstudios.dex.core.designsystem.components.buttons.DeXButtonDefaults
import com.dexstudios.dex.core.designsystem.components.overlay.DeXDialogActions
import com.dexstudios.dex.core.designsystem.components.overlay.DeXDialogCard
import com.dexstudios.dex.core.designsystem.icons.DeXIcons
import com.dexstudios.dex.core.designsystem.theme.applePalette
import com.dexstudios.dex.core.domain.diagnostics.ConnectionDoctorReport
import com.dexstudios.dex.core.domain.diagnostics.DiagnosticCheckResult
import com.dexstudios.dex.core.domain.diagnostics.DiagnosticSeverity
import com.dexstudios.dex.core.domain.diagnostics.FixActionType
import com.dexstudios.dex.core.network.services.ConnectionDoctorService
import com.dexstudios.dex.network.AndroidConnectionDoctorProbe
import com.dexstudios.dex.network.DiscoveryEngine
import com.dexstudios.dex.network.PermissionManager
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.painterResource

/**
 * Stateful Connection Doctor dialog wired to [ConnectionDoctorService] and
 * [AndroidConnectionDoctorProbe].
 */
@Composable
fun ConnectionDoctorDialog(connectionDoctorService: ConnectionDoctorService, discoveryEngine: DiscoveryEngine, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val report by connectionDoctorService.latestReport.collectAsStateWithLifecycle()
    val isRunning by connectionDoctorService.isRunning.collectAsStateWithLifecycle()

    LaunchedEffect(Unit) {
        connectionDoctorService.runDiagnostics()
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                scope.launch { connectionDoctorService.runDiagnostics() }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    ConnectionDoctorDialogContent(
        report = report,
        isRunning = isRunning,
        onRunChecks = {
            scope.launch { connectionDoctorService.runDiagnostics() }
        },
        onFixAction = { action ->
            handleDoctorFixAction(
                context = context,
                action = action,
                onRetryDiscovery = {
                    discoveryEngine.stopDiscovery()
                    discoveryEngine.startDiscovery()
                    scope.launch { connectionDoctorService.runDiagnostics() }
                },
            )
        },
        onOpenBatterySettings = {
            openStandardBatterySettings(context)
        },
        onDismiss = onDismiss,
        modifier = modifier,
    )
}

@Composable
fun ConnectionDoctorDialogContent(
    report: ConnectionDoctorReport?,
    isRunning: Boolean,
    onRunChecks: () -> Unit,
    onFixAction: (FixActionType) -> Unit,
    onOpenBatterySettings: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val compactBtnStyle = remember { DeXButtonDefaults.compact }
    val pillBtnStyle = remember { DeXButtonDefaults.pill.copy(horizontalPadding = 16.dp) }
    val textBtnStyle = remember { DeXButtonDefaults.text }

    DeXDialogCard(
        title = stringResource(R.string.connection_doctor_title),
        onDismiss = onDismiss,
        maxWidth = 440.dp,
        widthFraction = 0.92f,
        modifier = modifier,
    ) {
        if (isRunning && report == null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 24.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                Spacer(modifier = Modifier.width(12.dp))
                Text(
                    text = stringResource(R.string.connection_doctor_running),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else if (report != null) {
            DoctorOverallSummaryBanner(report = report)
            Spacer(modifier = Modifier.height(12.dp))

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 340.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                report.checks.forEach { check ->
                    DiagnosticCheckCard(
                        check = check,
                        actionButtonStyle = compactBtnStyle,
                        onFixAction = onFixAction,
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            DeXButton(
                onClick = onOpenBatterySettings,
                style = compactBtnStyle,
                containerColor = MaterialTheme.colorScheme.surface,
            ) {
                Icon(
                    painter = painterResource(DeXIcons.BatteryFull),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = "Battery Settings",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }

            Spacer(modifier = Modifier.weight(1f))
        }

        DeXDialogActions {
            DeXButton(
                onClick = onDismiss,
                style = textBtnStyle,
                containerColor = Color.Transparent,
            ) {
                Text(
                    text = stringResource(R.string.dismiss),
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Spacer(modifier = Modifier.width(4.dp))
            DeXButton(
                onClick = onRunChecks,
                enabled = !isRunning,
                style = pillBtnStyle,
                containerColor = MaterialTheme.colorScheme.primary,
            ) {
                Text(
                    text = stringResource(R.string.connection_doctor_rerun),
                    color = MaterialTheme.colorScheme.onPrimary,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }
}

@Composable
private fun DoctorOverallSummaryBanner(report: ConnectionDoctorReport) {
    val palette = applePalette()
    val (tint, label) = when (report.overallSeverity) {
        DiagnosticSeverity.PASS -> palette.green.resolve(true) to "All local checks passed"
        DiagnosticSeverity.WARNING -> palette.orange.resolve(true) to "Some optimizations recommended"
        DiagnosticSeverity.FAIL -> MaterialTheme.colorScheme.error to "Action needed for local discovery"
        DiagnosticSeverity.SKIPPED -> MaterialTheme.colorScheme.onSurfaceVariant to "Checks incomplete"
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(tint.copy(alpha = 0.12f))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(
            painter = painterResource(
                when (report.overallSeverity) {
                    DiagnosticSeverity.PASS -> DeXIcons.CheckCircle
                    DiagnosticSeverity.WARNING, DiagnosticSeverity.FAIL -> DeXIcons.Warning
                    DiagnosticSeverity.SKIPPED -> DeXIcons.Info
                },
            ),
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(20.dp),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Bold,
            color = tint,
        )
    }
}

@Composable
private fun DiagnosticCheckCard(check: DiagnosticCheckResult, actionButtonStyle: com.dexstudios.dex.core.designsystem.components.buttons.DeXButtonStyle, onFixAction: (FixActionType) -> Unit) {
    val palette = applePalette()
    val severityColor = when (check.severity) {
        DiagnosticSeverity.PASS -> palette.green.resolve(true)
        DiagnosticSeverity.WARNING -> palette.orange.resolve(true)
        DiagnosticSeverity.FAIL -> MaterialTheme.colorScheme.error
        DiagnosticSeverity.SKIPPED -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.7f))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(10.dp)
                    .clip(CircleShape)
                    .background(severityColor),
            )
            Text(
                text = check.title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = check.severity.name,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = severityColor,
            )
        }

        Text(
            text = check.summary,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        if (check.fixSteps.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                check.fixSteps.forEachIndexed { idx, step ->
                    Text(
                        text = "${idx + 1}. $step",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.8f),
                    )
                }
            }
        }

        val actionLabel = labelForFixAction(check.fixAction)
        if (actionLabel != null && check.severity != DiagnosticSeverity.PASS) {
            DeXButton(
                onClick = { onFixAction(check.fixAction) },
                style = actionButtonStyle,
                containerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
            ) {
                Text(
                    text = actionLabel,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
}

internal fun labelForFixAction(action: FixActionType): String? = when (action) {
    FixActionType.OPEN_ANDROID_BATTERY_SETTINGS -> "Open Battery Settings"

    FixActionType.OPEN_WIFI_SETTINGS -> "Open Wi-Fi Settings"

    FixActionType.REQUEST_NEARBY_WIFI_PERMISSION -> "Grant Nearby Permission"

    FixActionType.RETRY_DISCOVERY -> "Retry Discovery"

    FixActionType.CHECK_VPN_SPLIT_TUNNEL -> "VPN Tips Above"

    FixActionType.NONE,
    FixActionType.OPEN_WINDOWS_FIREWALL,
    FixActionType.SWITCH_NETWORK_PRIVATE,
    FixActionType.OPEN_MACOS_LOCAL_NETWORK,
    FixActionType.OPEN_MACOS_FIREWALL,
    -> null
}

internal fun openStandardBatterySettings(context: Context) {
    val launched = runCatching {
        context.startActivity(AndroidConnectionDoctorProbe.buildStandardBatterySettingsIntent())
        true
    }.getOrDefault(false)
    if (!launched) {
        runCatching {
            context.startActivity(AndroidConnectionDoctorProbe.buildAppInfoSettingsIntent(context))
        }.onFailure {
            Toast.makeText(context, "Unable to open Android Battery Settings", Toast.LENGTH_SHORT).show()
        }
    }
}

private fun handleDoctorFixAction(context: Context, action: FixActionType, onRetryDiscovery: () -> Unit) {
    when (action) {
        FixActionType.OPEN_ANDROID_BATTERY_SETTINGS -> openStandardBatterySettings(context)

        FixActionType.OPEN_WIFI_SETTINGS -> {
            runCatching { context.startActivity(AndroidConnectionDoctorProbe.buildWifiSettingsIntent()) }
                .onFailure { Toast.makeText(context, "Unable to open Wi-Fi settings", Toast.LENGTH_SHORT).show() }
        }

        FixActionType.REQUEST_NEARBY_WIFI_PERMISSION -> {
            if (PermissionManager.nearbyPermanentlyDenied.value) {
                runCatching { context.startActivity(AndroidConnectionDoctorProbe.buildAppInfoSettingsIntent(context)) }
                    .onFailure { Toast.makeText(context, "Unable to open App Settings", Toast.LENGTH_SHORT).show() }
            } else {
                PermissionManager.triggerEssentials()
            }
        }

        FixActionType.RETRY_DISCOVERY -> onRetryDiscovery()

        FixActionType.CHECK_VPN_SPLIT_TUNNEL -> Toast.makeText(context, "Allow local LAN access in your VPN app", Toast.LENGTH_SHORT).show()

        else -> Unit
    }
}
