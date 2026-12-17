package com.frscan.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import com.frscan.app.data.prefs.LocaleHelper
import com.frscan.app.data.prefs.ThemeMode
import com.frscan.app.data.prefs.UserPreferences
import com.frscan.app.engine.BiometricAvailability
import com.frscan.app.engine.BiometricLockHelper
import com.frscan.app.ui.ExternalLaunchHost
import com.frscan.app.ui.FrscanNavHost
import com.frscan.app.ui.theme.FrscanTheme
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/** True while the biometric lock overlay is active; Dialogs/BottomSheets must not compose while locked. */
val LocalAppLocked = compositionLocalOf { false }

sealed interface IncomingSharePayload {
    data class Images(val uris: List<Uri>) : IncomingSharePayload
    data class Pdf(val uri: Uri) : IncomingSharePayload
}

class MainActivity : FragmentActivity(), ExternalLaunchHost {

    companion object {
        const val ACTION_QUICK_SCAN = "com.frscan.app.ACTION_QUICK_SCAN"
        const val ACTION_QUICK_ID_CARD = "com.frscan.app.ACTION_QUICK_ID_CARD"
        /** Opens one document (home screen widget); the id travels in [EXTRA_DOCUMENT_ID]. */
        const val ACTION_OPEN_DOCUMENT = "com.frscan.app.ACTION_OPEN_DOCUMENT"
        const val EXTRA_DOCUMENT_ID = "com.frscan.app.extra.DOCUMENT_ID"
        private const val OPEN_DOCUMENT_PREFIX = "$ACTION_OPEN_DOCUMENT:"

        /** Document id carried by a pending "open document" action, or null. */
        fun parseOpenDocumentAction(action: String?): Long? =
            action?.takeIf { it.startsWith(OPEN_DOCUMENT_PREFIX) }
                ?.removePrefix(OPEN_DOCUMENT_PREFIX)
                ?.toLongOrNull()
                ?.takeIf { it > 0 }
        private const val LOCK_TIMEOUT_MS = 20_000L
        /** Generous grace period while inside an external scanner/camera/file picker launched by Frscan. */
        private const val EXTERNAL_LAUNCH_GRACE_MS = 5L * 60_000L
        private const val KEY_IS_LOCKED = "state_is_locked"
        private const val KEY_BG_ELAPSED = "state_bg_elapsed"
        private const val KEY_COLD_LOCK_DONE = "state_cold_lock_done"
        private const val KEY_UNLOCKED_SESSION = "state_unlocked_session"
        private const val KEY_EXTERNAL_LAUNCH_AT = "state_external_launch_at"
        private const val KEY_PENDING_SHORTCUT = "state_pending_shortcut"
        private const val KEY_PENDING_SHARE_KIND = "state_pending_share_kind"
        private const val KEY_PENDING_SHARE_URIS = "state_pending_share_uris"
        private const val SHARE_KIND_PDF = "pdf"
        private const val SHARE_KIND_IMAGES = "images"
    }

    private val pendingShortcutAction = MutableStateFlow<String?>(null)
    private val pendingSharePayload = MutableStateFlow<IncomingSharePayload?>(null)
    private var isLocked by mutableStateOf(false)
    private var backgroundedAtElapsedMs: Long = 0L
    private var externalLaunchElapsedMs: Long = 0L
    private var hasEvaluatedColdStartLock: Boolean = false
    private var hasUnlockedThisSession by mutableStateOf(false)

    /** Last insets applied while not frozen; replayed while an external scanner opens. */
    private var lastAppliedInsets: WindowInsetsCompat? = null
    private var insetsFrozen = false
    private val unfreezeInsetsRunnable = Runnable { unfreezeInsets() }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LocaleHelper.wrapContext(newBase))
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        // On API 24-27 onSaveInstanceState runs BEFORE onStop: ensure a background timestamp is
        // persisted if we are not simply rotating, so process death in background always re-locks.
        val bgStamp = if (backgroundedAtElapsedMs > 0L) {
            backgroundedAtElapsedMs
        } else if (!isChangingConfigurations) {
            SystemClock.elapsedRealtime()
        } else {
            0L
        }
        outState.putBoolean(KEY_IS_LOCKED, isLocked)
        outState.putLong(KEY_BG_ELAPSED, bgStamp)
        outState.putLong(KEY_EXTERNAL_LAUNCH_AT, externalLaunchElapsedMs)
        outState.putBoolean(KEY_COLD_LOCK_DONE, hasEvaluatedColdStartLock)
        outState.putBoolean(KEY_UNLOCKED_SESSION, hasUnlockedThisSession)
        // A share or shortcut that arrived while locked must survive rotation / process recreation
        pendingShortcutAction.value?.let { outState.putString(KEY_PENDING_SHORTCUT, it) }
        when (val payload = pendingSharePayload.value) {
            is IncomingSharePayload.Pdf -> {
                outState.putString(KEY_PENDING_SHARE_KIND, SHARE_KIND_PDF)
                outState.putParcelableArrayList(KEY_PENDING_SHARE_URIS, arrayListOf(payload.uri))
            }
            is IncomingSharePayload.Images -> {
                outState.putString(KEY_PENDING_SHARE_KIND, SHARE_KIND_IMAGES)
                outState.putParcelableArrayList(KEY_PENDING_SHARE_URIS, ArrayList(payload.uris))
            }
            null -> Unit
        }
    }

    @Suppress("DEPRECATION")
    private fun restorePendingIntents(state: Bundle) {
        pendingShortcutAction.value = state.getString(KEY_PENDING_SHORTCUT)
        val kind = state.getString(KEY_PENDING_SHARE_KIND) ?: return
        val uris: List<Uri> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            state.getParcelableArrayList(KEY_PENDING_SHARE_URIS, Uri::class.java)
        } else {
            state.getParcelableArrayList(KEY_PENDING_SHARE_URIS)
        }.orEmpty()
        if (uris.isEmpty()) return
        pendingSharePayload.value = when (kind) {
            SHARE_KIND_PDF -> IncomingSharePayload.Pdf(uris.first())
            else -> IncomingSharePayload.Images(uris)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        ViewCompat.setOnApplyWindowInsetsListener(window.decorView) { view, insets ->
            val applied = if (insetsFrozen) {
                lastAppliedInsets ?: insets
            } else {
                insets.also { lastAppliedInsets = it }
            }
            ViewCompat.onApplyWindowInsets(view, applied)
        }

        if (savedInstanceState != null) {
            isLocked = savedInstanceState.getBoolean(KEY_IS_LOCKED, false)
            backgroundedAtElapsedMs = savedInstanceState.getLong(KEY_BG_ELAPSED, 0L)
            externalLaunchElapsedMs = savedInstanceState.getLong(KEY_EXTERNAL_LAUNCH_AT, 0L)
            hasEvaluatedColdStartLock = savedInstanceState.getBoolean(KEY_COLD_LOCK_DONE, false)
            hasUnlockedThisSession = savedInstanceState.getBoolean(KEY_UNLOCKED_SESSION, false)
            restorePendingIntents(savedInstanceState)
        } else {
            captureIncomingIntent(intent)
            if (UserPreferences.isBiometricLockEnabledSync(this)) {
                isLocked = true
                hasEvaluatedColdStartLock = true
            } else {
                hasUnlockedThisSession = true
            }
        }

        val container = (application as FrscanApp).container
        if (isLocked || UserPreferences.isBiometricLockEnabledSync(this)) {
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }

        setContent {
            val prefs by container.prefsState.collectAsState()
            val shortcutAction by pendingShortcutAction.collectAsState()
            val sharePayload by pendingSharePayload.collectAsState()
            val isDark = when (prefs.themeMode) {
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
            }

            LaunchedEffect(prefs.isLoaded, prefs.biometricLockEnabled) {
                if (prefs.isLoaded) {
                    if (!hasEvaluatedColdStartLock) {
                        hasEvaluatedColdStartLock = true
                        if (prefs.biometricLockEnabled && !hasUnlockedThisSession) {
                            isLocked = true
                        }
                    }
                    if (!prefs.biometricLockEnabled) {
                        isLocked = false
                    }
                }
            }

            val showLockOverlay = isLocked && (prefs.biometricLockEnabled || !prefs.isLoaded)

            LaunchedEffect(prefs.isLoaded, prefs.biometricLockEnabled, showLockOverlay) {
                if (prefs.biometricLockEnabled || showLockOverlay) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                } else if (prefs.isLoaded) {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                }
            }

            FrscanTheme(themeMode = prefs.themeMode) {
                val bgColor = MaterialTheme.colorScheme.background
                LaunchedEffect(isDark, bgColor) {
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
                    CompositionLocalProvider(LocalAppLocked provides showLockOverlay) {
                        Box(modifier = Modifier.fillMaxSize()) {
                            // Never mount app content before first unlock on cold start; on timeout
                            // re-lock keep nav backstack alive but hide content, block TalkBack, and
                            // detach all Dialog/BottomSheet windows via LocalAppLocked.
                            if (hasUnlockedThisSession || !showLockOverlay) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .then(
                                            if (showLockOverlay) {
                                                Modifier
                                                    .alpha(0f)
                                                    .clearAndSetSemantics { }
                                            } else {
                                                Modifier
                                            }
                                        )
                                ) {
                                    FrscanNavHost(
                                        container = container,
                                        isLocked = showLockOverlay,
                                        pendingShortcutAction = shortcutAction,
                                        onConsumeShortcut = { pendingShortcutAction.value = null },
                                        pendingSharePayload = sharePayload,
                                        onConsumeShare = { pendingSharePayload.value = null }
                                    )
                                }
                            }

                            if (showLockOverlay) {
                                BackHandler(enabled = true) {
                                    // Consume back press while app is locked
                                }
                                LaunchedEffect(Unit) {
                                    triggerUnlockPrompt()
                                }
                                Column(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .background(bgColor)
                                        .pointerInput(Unit) {
                                            awaitPointerEventScope {
                                                while (true) {
                                                    awaitPointerEvent().changes.forEach { it.consume() }
                                                }
                                            }
                                        }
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
                            }
                        }
                    }
                }
            }
        }
    }

    override fun prepareExternalLaunch() {
        externalLaunchElapsedMs = SystemClock.elapsedRealtime()
        if (lastAppliedInsets == null) return
        insetsFrozen = true
        // Safety net: if the external activity never covers us, stop replaying old insets.
        window.decorView.removeCallbacks(unfreezeInsetsRunnable)
        window.decorView.postDelayed(unfreezeInsetsRunnable, 2500L)
    }

    private fun unfreezeInsets() {
        window.decorView.removeCallbacks(unfreezeInsetsRunnable)
        if (!insetsFrozen) return
        insetsFrozen = false
        ViewCompat.requestApplyInsets(window.decorView)
    }

    override fun onPause() {
        super.onPause()
        // Covered by the scanner: keep the freeze until we are back (cancel the safety net)
        if (insetsFrozen) window.decorView.removeCallbacks(unfreezeInsetsRunnable)
    }

    override fun onResume() {
        super.onResume()
        unfreezeInsets()
        externalLaunchElapsedMs = 0L
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        captureIncomingIntent(intent)
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) {
            backgroundedAtElapsedMs = SystemClock.elapsedRealtime()
        }
    }

    override fun onStart() {
        super.onStart()
        val container = (application as FrscanApp).container
        val lockEnabled = container.prefsState.value.biometricLockEnabled ||
            UserPreferences.isBiometricLockEnabledSync(this)
        if (lockEnabled && backgroundedAtElapsedMs > 0L) {
            val now = SystemClock.elapsedRealtime()
            val elapsed = now - backgroundedAtElapsedMs
            val inExternalLaunch = externalLaunchElapsedMs > 0L &&
                (backgroundedAtElapsedMs - externalLaunchElapsedMs) in 0L..10_000L
            val timeoutMs = if (inExternalLaunch) EXTERNAL_LAUNCH_GRACE_MS else LOCK_TIMEOUT_MS
            if (elapsed < 0L || elapsed > timeoutMs) {
                isLocked = true
            }
        }
        backgroundedAtElapsedMs = 0L
    }

    private fun safeGetMimeType(uri: Uri): String? =
        runCatching { contentResolver.getType(uri) }.getOrNull()

    private fun captureIncomingIntent(intent: Intent?) {
        if (intent == null) return
        val action = intent.action
        if (action == ACTION_QUICK_SCAN || action == ACTION_QUICK_ID_CARD) {
            pendingShortcutAction.value = action
            intent.action = null
            return
        }
        if (action == ACTION_OPEN_DOCUMENT) {
            val docId = intent.getLongExtra(EXTRA_DOCUMENT_ID, -1L)
            if (docId > 0) pendingShortcutAction.value = "$OPEN_DOCUMENT_PREFIX$docId"
            intent.action = null
            return
        }

        when (action) {
            Intent.ACTION_SEND -> {
                val streamUri = readStreamUri(intent)
                if (streamUri != null) {
                    val mime = intent.type.orEmpty()
                    if (mime.equals("application/pdf", ignoreCase = true) ||
                        safeGetMimeType(streamUri)?.equals("application/pdf", ignoreCase = true) == true
                    ) {
                        pendingSharePayload.value = IncomingSharePayload.Pdf(streamUri)
                    } else {
                        pendingSharePayload.value = IncomingSharePayload.Images(listOf(streamUri))
                    }
                    intent.action = null
                }
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                val uris = readStreamUris(intent)
                if (uris.isNotEmpty()) {
                    val singlePdf = uris.size == 1 && (
                        intent.type.orEmpty().equals("application/pdf", ignoreCase = true) ||
                            safeGetMimeType(uris.first())?.equals("application/pdf", ignoreCase = true) == true
                        )
                    pendingSharePayload.value = if (singlePdf) {
                        IncomingSharePayload.Pdf(uris.first())
                    } else {
                        IncomingSharePayload.Images(uris)
                    }
                    intent.action = null
                }
            }
            Intent.ACTION_VIEW -> {
                val dataUri = intent.data
                if (dataUri != null && !isPrivateAppFileUri(dataUri)) {
                    val mime = intent.type ?: safeGetMimeType(dataUri).orEmpty()
                    if (mime.equals("application/pdf", ignoreCase = true) ||
                        dataUri.toString().endsWith(".pdf", ignoreCase = true)
                    ) {
                        pendingSharePayload.value = IncomingSharePayload.Pdf(dataUri)
                        intent.action = null
                    }
                }
            }
        }
    }

    /** Rejects file:// URIs targeting this app's own private storage directory. */
    private fun isPrivateAppFileUri(uri: Uri): Boolean {
        if (!uri.scheme.equals("file", ignoreCase = true)) return false
        val path = uri.path ?: return true
        val target = runCatching { java.io.File(path).canonicalPath }.getOrNull() ?: return true
        val roots = listOfNotNull(
            runCatching { filesDir.canonicalPath }.getOrNull(),
            runCatching { cacheDir.canonicalPath }.getOrNull(),
            runCatching { applicationInfo.dataDir?.let { java.io.File(it).canonicalPath } }.getOrNull()
        )
        return roots.any { root -> target == root || target.startsWith(root + java.io.File.separator) }
    }

    @Suppress("DEPRECATION")
    private fun readStreamUri(intent: Intent): Uri? {
        val extraUri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        } else {
            intent.getParcelableExtra(Intent.EXTRA_STREAM)
        }
        if (extraUri != null) return extraUri
        return intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
    }

    @Suppress("DEPRECATION")
    private fun readStreamUris(intent: Intent): List<Uri> {
        val extraUris = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
        } else {
            intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM).orEmpty()
        }
        if (extraUris.isNotEmpty()) return extraUris
        val clip = intent.clipData ?: return emptyList()
        val out = ArrayList<Uri>(clip.itemCount)
        for (i in 0 until clip.itemCount) {
            clip.getItemAt(i)?.uri?.let { out.add(it) }
        }
        return out
    }

    private fun triggerUnlockPrompt() {
        when (BiometricLockHelper.checkAvailability(this)) {
            BiometricAvailability.NOT_ENROLLED_OR_UNSUPPORTED -> {
                // The device no longer has a screen lock or biometrics: the app lock cannot protect
                // anything, so turn it off visibly instead of silently pretending to be locked
                isLocked = false
                hasUnlockedThisSession = true
                val preferences = (application as FrscanApp).container.preferences
                lifecycleScope.launch {
                    runCatching { preferences.setBiometricLockEnabled(false) }
                }
                Toast.makeText(this, R.string.biometric_lock_disabled_no_security, Toast.LENGTH_LONG).show()
                return
            }
            BiometricAvailability.TRANSIENT_UNAVAILABLE -> {
                // Keep lock screen visible; user can tap Unlock once sensor is ready
                return
            }
            BiometricAvailability.READY -> {
                BiometricLockHelper.authenticate(
                    activity = this,
                    title = getString(R.string.biometric_prompt_title),
                    subtitle = getString(R.string.biometric_prompt_subtitle),
                    onSuccess = {
                        isLocked = false
                        hasUnlockedThisSession = true
                    },
                    onError = { errMsg ->
                        if (errMsg.isNotBlank()) {
                            Toast.makeText(this, errMsg, Toast.LENGTH_SHORT).show()
                        }
                    }
                )
            }
        }
    }
}
