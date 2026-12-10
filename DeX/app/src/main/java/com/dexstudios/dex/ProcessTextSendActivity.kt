package com.dexstudios.dex

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import com.dexstudios.dex.core.designsystem.components.buttons.DeXButton
import com.dexstudios.dex.core.designsystem.components.buttons.DeXButtonDefaults
import com.dexstudios.dex.core.domain.handoff.HandoffParseResult
import com.dexstudios.dex.core.domain.handoff.HandoffParser
import com.dexstudios.dex.core.network.services.ClipboardHubService
import com.dexstudios.dex.core.network.services.HandoffSendResult
import com.dexstudios.dex.core.network.services.HandoffService
import com.dexstudios.dex.network.AuthState
import com.dexstudios.dex.network.DeviceManager
import com.dexstudios.dex.network.WebSocketClientService
import kotlinx.coroutines.launch
import org.koin.android.ext.android.inject

/**
 * Clean Android `ACTION_PROCESS_TEXT` ("Send to DeX") handler (Phase 3):
 * Highlighting text in ANY Android app surfaces "Send to DeX" in the selection toolbar
 * (zero Quick Settings tile clutter!).
 *
 * - Plain text sends straight to the active paired device's Clipboard Hub (or queues offline).
 * - URLs, street addresses, and video links offer a quick bottom sheet choosing between
 *   **Send to Clipboard** or **Open on Device (Handoff)**.
 */
class ProcessTextSendActivity : ComponentActivity() {

    private val clipboardHubService: ClipboardHubService by inject()
    private val handoffService: HandoffService by inject()
    private val webSocketClientService: WebSocketClientService by inject()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val selectedText = extractProcessText(intent)
        if (selectedText.isNullOrBlank()) {
            finish()
            return
        }

        val targetFp = webSocketClientService.connectedFingerprint
            ?: AuthState.pairedFingerprints.firstOrNull()
        val targetAlias = targetFp?.let {
            webSocketClientService.connectedAlias ?: DeviceManager.pairedAliases[it]
        } ?: "Paired Device"

        val parsedHandoff = HandoffParser.parse(selectedText)
        if (parsedHandoff is HandoffParseResult.Valid && targetFp != null) {
            presentActionChoiceSheet(selectedText, targetFp, targetAlias)
        } else {
            sendTextToClipboard(selectedText, targetFp, targetAlias)
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    private fun presentActionChoiceSheet(text: String, targetFingerprint: String, targetAlias: String) {
        setContent {
            MaterialTheme {
                val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
                var visible by remember { mutableStateOf(true) }
                if (visible) {
                    ModalBottomSheet(
                        onDismissRequest = {
                            visible = false
                            finish()
                        },
                        sheetState = sheetState,
                        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 20.dp, vertical = 16.dp),
                        ) {
                            Text(
                                text = getString(R.string.process_text_send_to_dex),
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = text,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Spacer(Modifier.height(20.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                DeXButton(
                                    onClick = {
                                        visible = false
                                        sendAsHandoff(text, targetFingerprint, targetAlias)
                                    },
                                    modifier = Modifier.weight(1f).height(48.dp),
                                    style = DeXButtonDefaults.pill,
                                    containerColor = MaterialTheme.colorScheme.primary,
                                ) {
                                    Text(
                                        text = "Open on $targetAlias",
                                        color = MaterialTheme.colorScheme.onPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                DeXButton(
                                    onClick = {
                                        visible = false
                                        sendTextToClipboard(text, targetFingerprint, targetAlias)
                                    },
                                    modifier = Modifier.weight(1f).height(48.dp),
                                    style = DeXButtonDefaults.pill,
                                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                ) {
                                    Text(
                                        text = "Copy to Clipboard",
                                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            Spacer(Modifier.height(16.dp))
                        }
                    }
                }
            }
        }
    }

    private fun sendTextToClipboard(text: String, targetFingerprint: String?, targetAlias: String) {
        lifecycleScope.launch {
            val result = clipboardHubService.onLocalTextCopied(
                text = text,
                sourceApp = "process_text",
                isSensitive = false,
                targetFingerprint = targetFingerprint,
            )
            val msg = when {
                result.syncedToPeer -> "Sent to $targetAlias clipboard"
                !targetFingerprint.isNullOrBlank() -> "Queued for $targetAlias (offline)"
                else -> "Saved to DeX Clipboard Hub"
            }
            Toast.makeText(this@ProcessTextSendActivity, msg, Toast.LENGTH_SHORT).show()
            finish()
        }
    }

    private fun sendAsHandoff(text: String, targetFingerprint: String, targetAlias: String) {
        lifecycleScope.launch {
            val msg = when (
                handoffService.sendHandoff(
                    targetFingerprint = targetFingerprint,
                    targetAlias = targetAlias,
                    rawInput = text,
                    enqueueIfOffline = true,
                )
            ) {
                is HandoffSendResult.Sent -> "Opened on $targetAlias"
                is HandoffSendResult.QueuedOffline -> "Queued link for $targetAlias"
                is HandoffSendResult.FailedDelivery -> "Could not reach $targetAlias"
                is HandoffSendResult.Rejected -> "Unsupported link format"
            }
            Toast.makeText(this@ProcessTextSendActivity, msg, Toast.LENGTH_SHORT).show()
            finish()
        }
    }

    companion object {
        internal fun extractProcessText(intent: Intent?): String? {
            if (intent == null) return null
            val raw = intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString()
                ?: intent.getStringExtra(Intent.EXTRA_TEXT)
            return raw?.trim()?.takeIf { it.isNotEmpty() }
        }
    }
}
