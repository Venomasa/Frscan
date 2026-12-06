package com.frscan.app

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import com.frscan.app.data.prefs.LocaleHelper
import com.frscan.app.data.prefs.ThemeMode
import com.frscan.app.engine.BiometricLockHelper
import com.frscan.app.ui.FrscanNavHost
import com.frscan.app.ui.theme.FrscanTheme
import kotlinx.coroutines.flow.MutableStateFlow

class MainActivity : FragmentActivity() {

    companion object {
        const val ACTION_QUICK_SCAN = "com.frscan.app.ACTION_QUICK_SCAN"
        const val ACTION_QUICK_ID_CARD = "com.frscan.app.ACTION_QUICK_ID_CARD"
        private const val LOCK_TIMEOUT_MS = 20_000L
    }

    private val pendingShortcutAction = MutableStateFlow<String?>(null)
    private var isLocked by mutableStateOf(false)
    private var backgroundedAtMs: Long = 0L

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LocaleHelper.wrapContext(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        captureShortcutAction(intent)

        val container = (application as FrscanApp).container
        if (savedInstanceState == null && container.prefsState.value.biometricLockEnabled) {
            isLocked = true
        }

        setContent {
            val prefs by container.prefsState.collectAsState()
            val shortcutAction by pendingShortcutAction.collectAsState()
            val isDark = when (prefs.themeMode) {
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
            }

            FrscanTheme(themeMode = prefs.themeMode) {
                val bgColor = MaterialTheme.colorScheme.background
                SideEffect {
                    window.decorView.setBackgroundColor(bgColor.toArgb())
                    enableEdgeToEdge(
                        statusBarStyle = if (isDark) {
                            SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                        } else {
                            SystemBarStyle.light(
                                android.graphics.Color.TRANSPARENT,
                                android.graphics.Color.TRANSPARENT
                            )
                        },
                        navigationBarStyle = if (isDark) {
                            SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                        } else {
                            SystemBarStyle.light(
                                android.graphics.Color.TRANSPARENT,
                                android.graphics.Color.TRANSPARENT
                            )
                        }
                    )
                }

                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = bgColor
                ) {
                    if (isLocked && prefs.biometricLockEnabled) {
                        LaunchedEffect(Unit) {
                            triggerUnlockPrompt()
                        }
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(bgColor)
                                .padding(32.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.Lock,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(56.dp)
                            )
                            Spacer(Modifier.height(16.dp))
                            Text(
                                text = stringResource(R.string.biometric_prompt_title),
                                style = MaterialTheme.typography.titleLarge
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = stringResource(R.string.biometric_locked_subtitle),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(Modifier.height(24.dp))
                            Button(onClick = { triggerUnlockPrompt() }) {
                                Icon(Icons.Default.Lock, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(stringResource(R.string.biometric_unlock_button))
                            }
                        }
                    } else {
                        FrscanNavHost(
                            container = container,
                            pendingShortcutAction = shortcutAction,
                            onConsumeShortcut = { pendingShortcutAction.value = null }
                        )
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        captureShortcutAction(intent)
    }

    override fun onStop() {
        super.onStop()
        backgroundedAtMs = System.currentTimeMillis()
    }

    override fun onStart() {
        super.onStart()
        val container = (application as FrscanApp).container
        if (container.prefsState.value.biometricLockEnabled &&
            backgroundedAtMs > 0L &&
            System.currentTimeMillis() - backgroundedAtMs > LOCK_TIMEOUT_MS
        ) {
            isLocked = true
        }
    }

    private fun captureShortcutAction(intent: Intent?) {
        val action = intent?.action
        if (action == ACTION_QUICK_SCAN || action == ACTION_QUICK_ID_CARD) {
            pendingShortcutAction.value = action
            intent.action = null
        }
    }

    private fun triggerUnlockPrompt() {
        if (!BiometricLockHelper.canAuthenticate(this)) {
            isLocked = false
            return
        }
        BiometricLockHelper.authenticate(
            activity = this,
            title = getString(R.string.biometric_prompt_title),
            subtitle = getString(R.string.biometric_prompt_subtitle),
            onSuccess = { isLocked = false },
            onError = { /* Keep lock screen visible so user can tap Unlock */ }
        )
    }
}
