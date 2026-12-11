package com.ar.dosarcusina.app

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import com.ar.dosarcusina.app.graph.BinderState
import com.ar.dosarcusina.app.locale.AppLocale
import com.ar.dosarcusina.app.security.AndroidLockPrompt
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.StoredDay
import com.ar.dosarcusina.ui.ds.DosarTheme
import com.ar.dosarcusina.ui.locks.UnlockSession
import com.ar.dosarcusina.ui.shell.AppNavigator
import com.ar.dosarcusina.ui.shell.AppRoot
import com.ar.dosarcusina.ui.shell.AppRoute
import com.ar.dosarcusina.ui.shell.DeepLink
import kotlinx.coroutines.launch
import java.util.UUID

class MainActivity : ComponentActivity() {
    private var appLocked by mutableStateOf(false)
    private val navigator = AppNavigator { appLocked }
    private val unlockSession = UnlockSession(prompt = AndroidLockPrompt { this })

    // Romanian on every phone, before Android 13 too (AppLocale).
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLocale.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        handleIntent(intent)
        setContent {
            DosarTheme {
                AppRoot(
                    graph = appGraph,
                    navigator = navigator,
                    onLockChanged = { appLocked = it },
                    unlockSession = unlockSession,
                )
            }
        }
    }

    override fun onStart() {
        super.onStart()
        val binder = (appGraph.binder.value as? BinderState.Ready)?.binder ?: return
        lifecycleScope.launch { appGraph.sideEffects.reconcileNow(binder) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        if (intent == null) return
        if (intent.action == ACTION_COMPLETE_PROTECTED) {
            val rawId = intent.getStringExtra(EXTRA_OBLIGATION_ID)
            val id = rawId?.let { try { UUID.fromString(it) } catch (_: IllegalArgumentException) { null } }
            val cycle = StoredDay.day(intent.getStringExtra(EXTRA_CYCLE_ISO))
            if (id != null && cycle != null) {
                navigator.open(AppRoute.Completion(id, cycle))
                return
            }
        }
        val raw = intent.dataString ?: return
        DeepLink.route(raw)?.let(navigator::open)
    }

    companion object {
        const val ACTION_COMPLETE_PROTECTED: String = "com.ar.dosarcusina.action.COMPLETE_PROTECTED"
        private const val EXTRA_OBLIGATION_ID = "dosar.complete.obligationId"
        private const val EXTRA_CYCLE_ISO = "dosar.complete.cycleIso"

        fun completeProtectedIntent(context: Context, obligationId: UUID, cycle: CalendarDay): Intent =
            Intent(context, MainActivity::class.java).apply {
                action = ACTION_COMPLETE_PROTECTED
                putExtra(EXTRA_OBLIGATION_ID, obligationId.toString().lowercase())
                putExtra(EXTRA_CYCLE_ISO, cycle.isoString)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
    }
}
