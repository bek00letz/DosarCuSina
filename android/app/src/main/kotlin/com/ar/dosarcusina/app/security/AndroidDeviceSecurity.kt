package com.ar.dosarcusina.app.security

import android.app.KeyguardManager
import android.content.Context
import com.ar.dosarcusina.ui.locks.DeviceSecurity

/**
 * Whether the phone has a screen lock (a PIN, pattern or password; a fingerprint or face always comes with one),
 * from Android's [KeyguardManager.isDeviceSecure]. Unknown reads as a screen lock, so a lock never opens by mistake.
 */
class AndroidDeviceSecurity(private val context: Context) : DeviceSecurity {
    override fun hasScreenLock(): Boolean =
        context.getSystemService(KeyguardManager::class.java)?.isDeviceSecure ?: true
}
