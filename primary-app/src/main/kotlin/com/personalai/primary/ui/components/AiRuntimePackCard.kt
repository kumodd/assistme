package com.personalai.primary.ui.components

import android.app.Activity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.personalai.primary.ai.runtime.AiRuntimeInstallState
import com.personalai.primary.ui.theme.SecondMindColors
import com.personalai.primary.ui.theme.SovereignDarkColors

/**
 * Compact on-demand Play Feature Delivery banner for `:ai_runtime` (~26 MB).
 * Hides itself once the runtime pack is installed so there is zero chrome overhead.
 */
@Composable
fun AiRuntimePackCard(
    state: AiRuntimeInstallState,
    isDarkVault: Boolean = false,
    onInstall: () -> Unit,
    onCancel: () -> Unit,
    onConfirmIntent: (Activity?, ActivityResultLauncher<IntentSenderRequest>) -> Unit,
    modifier: Modifier = Modifier
) {
    if (state is AiRuntimeInstallState.Installed || state is AiRuntimeInstallState.Checking) return

    val context = LocalContext.current
    val activity = context as? Activity
    val confirmLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartIntentSenderForResult()
    ) { _ ->
        // Play Install session listener updates state automatically after user confirms.
    }

    val bgColor = if (isDarkVault) SovereignDarkColors.Card else SecondMindColors.BlueSoftContainer
    val borderColor = if (isDarkVault) SovereignDarkColors.InfoBlue.copy(alpha = 0.45f) else SecondMindColors.HairlineBorder
    val titleColor = if (isDarkVault) SovereignDarkColors.Ink else SecondMindColors.PrimaryInk
    val subColor = if (isDarkVault) SovereignDarkColors.Muted else SecondMindColors.SecondaryInk
    val accentColor = if (isDarkVault) SovereignDarkColors.InfoBlue else SecondMindColors.CyanAccent

    Surface(
        color = bgColor,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, borderColor),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.Memory,
                        contentDescription = null,
                        tint = accentColor,
                        modifier = Modifier.size(18.dp)
                    )
                    Column {
                        Text(
                            text = "Local AI Engine Pack",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = titleColor
                        )
                        val detail = when (state) {
                            is AiRuntimeInstallState.NotInstalled ->
                                state.note ?: "One-time ~${state.approxSizeMb} MB native runtime for ASR, LLM, Embeddings & Diarization."
                            is AiRuntimeInstallState.Downloading -> {
                                val doneMb = state.bytesDownloaded / (1024.0 * 1024.0)
                                val totMb = state.totalBytes / (1024.0 * 1024.0)
                                "${state.statusLabel} (%.1f / %.1f MB)".format(doneMb, totMb)
                            }
                            is AiRuntimeInstallState.RequiresConfirmation ->
                                "Google Play needs confirmation to download Local AI Engine."
                            is AiRuntimeInstallState.Failed -> state.message
                            AiRuntimeInstallState.Installed, AiRuntimeInstallState.Checking -> ""
                        }
                        Text(
                            text = detail,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (state is AiRuntimeInstallState.Failed) {
                                if (isDarkVault) SovereignDarkColors.AlertRed else SecondMindColors.CoralAlert
                            } else {
                                subColor
                            }
                        )
                    }
                }

                when (state) {
                    is AiRuntimeInstallState.NotInstalled, is AiRuntimeInstallState.Failed -> {
                        Button(
                            onClick = onInstall,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = accentColor,
                                contentColor = if (isDarkVault) Color.Black else Color.White
                            ),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                            Text(
                                text = if (state is AiRuntimeInstallState.Failed) " Retry" else " Install (~26 MB)",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                    is AiRuntimeInstallState.RequiresConfirmation -> {
                        Button(
                            onClick = { onConfirmIntent(activity, confirmLauncher) },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = accentColor,
                                contentColor = if (isDarkVault) Color.Black else Color.White
                            ),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text("Confirm", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    is AiRuntimeInstallState.Downloading -> {
                        IconButton(onClick = onCancel, modifier = Modifier.size(28.dp)) {
                            Icon(Icons.Default.Close, contentDescription = "Cancel", tint = subColor, modifier = Modifier.size(16.dp))
                        }
                    }
                    AiRuntimeInstallState.Installed, AiRuntimeInstallState.Checking -> Unit
                }
            }

            if (state is AiRuntimeInstallState.Downloading) {
                val frac = if (state.totalBytes > 0L) {
                    (state.bytesDownloaded.toFloat() / state.totalBytes.toFloat()).coerceIn(0f, 1f)
                } else {
                    0f
                }
                if (frac > 0f) {
                    LinearProgressIndicator(
                        progress = { frac },
                        modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(4.dp)),
                        color = accentColor
                    )
                } else {
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(4.dp)),
                        color = accentColor
                    )
                }
            }
        }
    }
}
