package com.dexstudios.dex.window.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.dexstudios.dex.core.designsystem.components.buttons.DeXButton
import com.dexstudios.dex.core.designsystem.components.buttons.DeXButtonDefaults
import com.dexstudios.dex.core.designsystem.components.buttons.DeXButtonShadow
import com.dexstudios.dex.core.designsystem.components.buttons.DeXCloseButton
import com.dexstudios.dex.core.designsystem.components.buttons.DeXCloseButtonSize
import com.dexstudios.dex.core.designsystem.components.glass.frostedSurface
import com.dexstudios.dex.core.designsystem.icons.DeXIcons
import com.dexstudios.dex.core.designsystem.theme.applePalette
import com.dexstudios.dex.core.domain.diagnostics.DiagnosticCheckResult
import com.dexstudios.dex.core.domain.diagnostics.DiagnosticSeverity
import com.dexstudios.dex.core.network.DiscoveryEngine
import com.dexstudios.dex.core.network.services.ConnectionDoctorService
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.painterResource
import org.koin.compose.koinInject

/**
 * Interactive Connection Doctor dialog powered by [ConnectionDoctorService] (Deliverable 9).
 * 1-click Run Diagnostics showing PASS / WARNING / FAIL checks and plain-English fix steps.
 */
@Composable
fun ConnectionDoctorDialog(
    onDismiss: () -> Unit,
    doctorService: ConnectionDoctorService = koinInject(),
    discoveryEngine: DiscoveryEngine = koinInject(),
) {
    val scope = rememberCoroutineScope()
    val palette = applePalette()
    val doctorController = remember(doctorService, discoveryEngine) {
        ConnectionDoctorController(doctorService = doctorService, discoveryEngine = discoveryEngine)
    }

    val report by doctorController.latestReport.collectAsState()
    val isRunning by doctorController.isRunning.collectAsState()
    val feedback by doctorController.lastActionFeedback.collectAsState()

    LaunchedEffect(Unit) {
        if (report == null) {
            doctorController.runDiagnostics()
        }
    }

    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .width(500.dp)
                .frostedSurface(
                    shape = RoundedCornerShape(22.dp),
                    backgroundColor = MaterialTheme.colorScheme.surface,
                    opacity = 0.98f,
                )
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(22.dp))
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(
                        painter = painterResource(DeXIcons.Wifi),
                        contentDescription = "Connection Doctor",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp),
                    )
                    Column {
                        Text(
                            text = "Connection Doctor",
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = "Local firewall, network profile, VPN & multicast health",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                DeXCloseButton(
                    size = DeXCloseButtonSize.Small,
                    contentDescription = "Close Connection Doctor",
                    onClick = onDismiss,
                )
            }

            // Summary Row + Run Diagnostics Button
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                val counts = remember(report) { doctorController.summarizeCounts(report) }
                if (report != null) {
                    val (statusText, statusColor) = when (report!!.overallSeverity) {
                        DiagnosticSeverity.PASS -> "All Checks Passed (${counts.passed})" to palette.green.accessible
                        DiagnosticSeverity.WARNING -> "${counts.warnings} Warning(s) • ${counts.passed} Passed" to palette.orange.accessible
                        DiagnosticSeverity.FAIL -> "${counts.failed} Issue(s) Need Attention" to MaterialTheme.colorScheme.error
                        DiagnosticSeverity.SKIPPED -> "Diagnostics Incomplete" to MaterialTheme.colorScheme.onSurfaceVariant
                    }
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(statusColor.copy(alpha = 0.14f))
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                    ) {
                        Text(
                            text = statusText,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = statusColor,
                        )
                    }
                } else {
                    Spacer(modifier = Modifier.width(1.dp))
                }

                DeXButton(
                    onClick = { scope.launch { doctorController.runDiagnostics() } },
                    enabled = !isRunning,
                    style = DeXButtonDefaults.compact,
                    containerColor = MaterialTheme.colorScheme.primary,
                ) {
                    if (isRunning) {
                        CircularProgressIndicator(
                            color = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(13.dp),
                            strokeWidth = 2.dp,
                        )
                    }
                    Text(
                        text = if (isRunning) "Running..." else "Run Diagnostics",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onPrimary,
                    )
                }
            }

            if (!feedback.isNullOrBlank()) {
                Text(
                    text = feedback.orEmpty(),
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.primary,
                )
            }

            // Checks List
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 360.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val activeReport = report
                if (activeReport == null) {
                    Box(
                        modifier = Modifier.fillMaxWidth().height(120.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator(color = MaterialTheme.colorScheme.primary, modifier = Modifier.size(28.dp))
                    }
                } else {
                    activeReport.checks.forEach { check ->
                        DoctorCheckCard(
                            check = check,
                            actionLabel = doctorController.labelForFixAction(check.fixAction),
                            onRunFix = { scope.launch { doctorController.performFixAction(check.fixAction) } },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DoctorCheckCard(
    check: DiagnosticCheckResult,
    actionLabel: String?,
    onRunFix: () -> Unit,
) {
    val palette = applePalette()
    val (badgeLabel, badgeColor) = when (check.severity) {
        DiagnosticSeverity.PASS -> "PASS" to palette.green.accessible
        DiagnosticSeverity.WARNING -> "WARN" to palette.orange.accessible
        DiagnosticSeverity.FAIL -> "FAIL" to MaterialTheme.colorScheme.error
        DiagnosticSeverity.SKIPPED -> "SKIP" to MaterialTheme.colorScheme.onSurfaceVariant
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .frostedSurface(
                shape = RoundedCornerShape(12.dp),
                backgroundColor = MaterialTheme.colorScheme.surfaceVariant,
                opacity = 0.92f,
            )
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(badgeColor),
                )
                Text(
                    text = check.title,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }

            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(badgeColor.copy(alpha = 0.14f))
                    .padding(horizontal = 7.dp, vertical = 2.dp),
            ) {
                Text(
                    text = badgeLabel,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    color = badgeColor,
                )
            }
        }

        Text(
            text = check.summary,
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        if (check.fixSteps.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                check.fixSteps.forEachIndexed { idx, step ->
                    Text(
                        text = "${idx + 1}. $step",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.88f),
                    )
                }
            }
        }

        if (actionLabel != null) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                DeXButton(
                    onClick = onRunFix,
                    style = DeXButtonDefaults.compact.copy(
                        minHeight = 26.dp,
                        horizontalPadding = 10.dp,
                        shadow = DeXButtonShadow.None,
                    ),
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                ) {
                    Text(
                        text = actionLabel,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                }
            }
        }
    }
}
