package com.mobileharness.code.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mobileharness.code.R
import com.mobileharness.code.data.AppPreferences
import com.mobileharness.code.devtools.CrashGuard
import com.mobileharness.code.devtools.CrashGuardPolicy
import com.mobileharness.code.devtools.CrashLogStore
import com.mobileharness.code.ui.theme.AppThemeMode
import com.mobileharness.code.ui.theme.PocketTheme
import java.text.DateFormat
import java.util.Date

/**
 * Shown instead of the normal UI after repeated start-up failures.
 *
 * **It must not depend on [MainViewModel]**, because a `MainViewModel` that fails to construct (a
 * corrupt preference file, an unreadable workspace index, a failed runtime check) is one of the
 * exact situations this screen exists to handle. Everything here is read straight from
 * Android storage: [CrashGuard] for the failure evidence, [CrashLogStore] for the crash history,
 * and [AppPreferences] for the theme. No ViewModel, no repository, no runtime, no network.
 *
 * **It never deletes user data.** The only state this screen clears is CrashGuard's own failure
 * counters (`onTryAgain` / `onStartSafeMode`). Projects, workspaces, Git repositories, agent
 * sessions, API keys, keystores, SSH keys and provider settings are untouched — the screen says so
 * explicitly, because a scared user tapping recovery buttons deserves to know what will not happen.
 */
@Composable
fun RecoveryScreen(
    onTryAgain: () -> Unit,
    onStartSafeMode: () -> Unit,
) {
    val context = LocalContext.current
    val preferences = remember(context) { AppPreferences(context) }
    val themeMode = remember(preferences) {
        runCatching { AppThemeMode.valueOf(preferences.themeMode.uppercase()) }
            .getOrDefault(AppThemeMode.DARK)
    }
    val evidence = remember(context) { CrashGuard.currentState(context) }
    val report = remember(context) { CrashGuard.lastCrashReport(context) }
    val history = remember(context) { CrashLogStore.read(context).take(3) }
    var showDetails by remember { mutableStateOf(false) }

    PocketTheme(themeMode = themeMode, dynamicColor = preferences.dynamicColorEnabled) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .safeDrawingPadding()
                    .verticalScroll(rememberScrollState())
                    .padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Text(
                    stringResource(R.string.recovery_title),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                )
                Text(stringResource(R.string.recovery_body), style = MaterialTheme.typography.bodyMedium)
                Text(
                    stringResource(R.string.recovery_data_safe),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                EvidenceSummary(evidence)

                Button(onClick = onTryAgain, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.recovery_try_again))
                }
                OutlinedButton(onClick = onStartSafeMode, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.recovery_safe_mode))
                }
                Text(
                    stringResource(R.string.recovery_safe_mode_help),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                HorizontalDivider()

                TextButton(
                    onClick = { showDetails = !showDetails },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        stringResource(
                            if (showDetails) R.string.recovery_details_hide else R.string.recovery_details_show,
                        ),
                    )
                }

                if (showDetails) {
                    if (report.isNullOrBlank() && history.isEmpty()) {
                        Text(
                            stringResource(R.string.recovery_no_details),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        if (!report.isNullOrBlank()) {
                            Text(
                                stringResource(R.string.recovery_details_title),
                                style = MaterialTheme.typography.titleSmall,
                            )
                            Card(modifier = Modifier.fillMaxWidth()) {
                                Text(
                                    report.lineSequence().take(10).joinToString("\n"),
                                    modifier = Modifier.padding(12.dp),
                                    style = MaterialTheme.typography.bodySmall,
                                    fontFamily = FontFamily.Monospace,
                                )
                            }
                            TextButton(
                                onClick = {
                                    copyToClipboard(context, report)
                                    Toast.makeText(
                                        context,
                                        context.getString(R.string.recovery_copied),
                                        Toast.LENGTH_SHORT,
                                    ).show()
                                },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(stringResource(R.string.recovery_copy_details))
                            }
                        }
                        if (history.isNotEmpty()) {
                            Text(
                                stringResource(R.string.recovery_history_title),
                                style = MaterialTheme.typography.titleSmall,
                            )
                            history.forEach { record ->
                                val stamp = remember(record.timestampMillis) {
                                    runCatching {
                                        DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
                                            .format(Date(record.timestampMillis))
                                    }.getOrDefault("")
                                }
                                Text(
                                    stringResource(
                                        R.string.recovery_history_entry,
                                        stamp,
                                        record.throwableSummary,
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Plain-language summary of *why* recovery was triggered, so the screen is never vague. */
@Composable
private fun EvidenceSummary(evidence: com.mobileharness.code.devtools.CrashGuardState) {
    val now = remember { System.currentTimeMillis() }
    val recentCrashes = remember(evidence) {
        evidence.crashTimes.count { now - it < CrashGuardPolicy.CRASH_WINDOW_MILLIS }
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (recentCrashes >= CrashGuardPolicy.CRASHES_BEFORE_RECOVERY) {
            Text(
                stringResource(R.string.recovery_evidence_crashes, recentCrashes),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
            )
        }
        if (evidence.failedLaunches >= CrashGuardPolicy.FAILED_LAUNCHES_BEFORE_RECOVERY) {
            Text(
                stringResource(R.string.recovery_evidence_launches, evidence.failedLaunches),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}

private fun copyToClipboard(context: Context, text: String) {
    runCatching {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("Mobile Harness crash report", text))
    }
}
