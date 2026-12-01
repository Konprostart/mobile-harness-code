package com.mobileharness.code

import android.content.Context
import android.os.Bundle
import android.widget.Toast
import android.content.ComponentCallbacks2
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.LayoutDirection.Ltr
import androidx.compose.ui.unit.LayoutDirection.Rtl
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mobileharness.code.devtools.CrashGuard
import com.mobileharness.code.devtools.CrashGuardPolicy
import com.mobileharness.code.devtools.CrashHandler
import com.mobileharness.code.ui.AppStrings
import com.mobileharness.code.ui.LocaleHelper
import com.mobileharness.code.ui.MainViewModel
import com.mobileharness.code.ui.PocketDevApp
import com.mobileharness.code.ui.RecoveryScreen
import com.mobileharness.code.ui.theme.PocketTheme

class MainActivity : ComponentActivity() {
    private var appliedLanguageCode: String? = null

    /**
     * True when CrashGuard decided this launch must open in recovery mode. While it is true the
     * activity must never touch [mainViewModel]: constructing it is precisely the thing that can be
     * failing, and forcing it here would defeat the point of the recovery screen.
     */
    private var recoveryMode = false

    // Apply the in-app language to the Activity itself, not only to the Compose tree:
    // dialogs, dropdown menus and popups get their own window whose context is the Activity.
    override fun attachBaseContext(newBase: Context) {
        appliedLanguageCode = AppStrings.languageCode(newBase)
        super.attachBaseContext(AppStrings.context(newBase))
    }
    private val mainViewModel: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CrashHandler.install(applicationContext)
        // Count this launch and decide the mode *before* any heavy work. Exactly one call per
        // launch: calling it twice would inflate the failed-launch counter.
        recoveryMode = CrashGuard.onLaunch(applicationContext)
        enableEdgeToEdge()
        if (recoveryMode) {
            setContent {
                RecoveryScreen(
                    onTryAgain = {
                        // Clears only CrashGuard's own counters. No user data is touched.
                        CrashGuard.exitRecovery(applicationContext)
                        recreate()
                    },
                    onStartSafeMode = {
                        CrashGuard.exitRecovery(applicationContext)
                        CrashGuard.enterSafeMode()
                        recreate()
                    },
                )
            }
            return
        }
        if (CrashGuard.safeModeActive) {
            Toast.makeText(this, getString(R.string.recovery_safe_mode_active), Toast.LENGTH_LONG).show()
        }
        setContent {
            val vm = mainViewModel
            val state by vm.state.collectAsStateWithLifecycle()
            LaunchedEffect(state.languageCode) {
                if (state.languageCode != appliedLanguageCode) recreate()
            }
            // The only honest "the app works" signal: the main UI is composed and the initial load
            // has settled on a real stage. Application/Activity start-up alone proves nothing,
            // because everything that can break happens after it.
            LaunchedEffect(state.startupStage) {
                if (CrashGuardPolicy.isUsableStage(state.startupStage)) {
                    CrashGuard.markHealthy(applicationContext)
                }
            }
            val context = LocalContext.current
            val localizedContext = remember(state.languageCode, context) {
                LocaleHelper.applyLanguage(context, state.languageCode)
            }
            val localizedConfiguration = localizedContext.resources.configuration
            val layoutDirection: LayoutDirection =
                if (localizedConfiguration.layoutDirection == android.view.View.LAYOUT_DIRECTION_RTL) Rtl else Ltr
            CompositionLocalProvider(
                LocalContext provides localizedContext,
                LocalConfiguration provides localizedConfiguration,
                LocalLayoutDirection provides layoutDirection,
                LocalActivityResultRegistryOwner provides this,
            ) {
                PocketTheme(themeMode = state.themeMode, dynamicColor = state.dynamicColorEnabled) {
                    PocketDevApp(vm)
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        if (recoveryMode) return
        // Return-from-background edge: refresh live SSH status (and diagnostics after a long
        // absence) so a stale "connected" never lies. Fail-closed — never reconnects.
        mainViewModel.onAppForeground()
    }

    override fun onStop() {
        // A launch that reaches onStop finished on its own terms, so CrashGuard stops treating it as
        // a possibly-failed launch. Recorded before the ViewModel is touched, and never in recovery
        // mode where the ViewModel must stay unconstructed.
        CrashGuard.onGracefulStop(applicationContext)
        if (!recoveryMode) mainViewModel.onAppBackground()
        super.onStop()
    }

    @Suppress("DEPRECATION")
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (recoveryMode) return
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            mainViewModel.releaseMemoryCaches()
        }
    }
}
