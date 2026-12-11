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
import com.ar.dosarcusina.app.locale.AppLocale
import com.ar.dosarcusina.ui.ds.DosarTheme
import com.ar.dosarcusina.ui.shell.AppNavigator
import com.ar.dosarcusina.ui.shell.AppRoot
import com.ar.dosarcusina.ui.shell.DeepLink

class MainActivity : ComponentActivity() {
    private var appLocked by mutableStateOf(false)
    private val navigator = AppNavigator { appLocked }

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
                AppRoot(appGraph, navigator, onLockChanged = { appLocked = it })
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        val raw = intent?.dataString ?: return
        DeepLink.route(raw)?.let(navigator::open)
    }
}
