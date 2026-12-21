@file:Suppress("MatchingDeclarationName") // Mirrors iOS Clipboard name without clashing with stdlib/compose.

package com.ar.dosarcusina.ui.ds

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PersistableBundle
import android.os.SystemClock
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.core.content.edit
import com.ar.dosarcusina.core.values.MachineText
import java.security.KeyStore
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKey

/**
 * The one way the app puts a value on the clipboard, matching the iOS app's `Clipboard`
 * (`ios/DosarCuSina/Views/DesignSystem/Components/Clipboard.swift`).
 */
object Clipboard {
    enum class Kind {
        /** A phone number or policy number. */
        ORDINARY,

        /**
         * A personal value (CNP, document number, locked section value) or a code: marked sensitive
         * (Android 13 and later) and taken off the clipboard by [PersonalCopies]' rule.
         */
        PERSONAL,
    }

    /**
     * The earlier way: a timer in the process cleared the copy after a minute. Android lets an app read
     * the clipboard only while it is in front, and the timer ended with the process, so it cleared
     * nothing once the person had left. Switched off; kept as the way back.
     */
    private const val CLEARS_FROM_A_TIMER = false

    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }

    fun copy(context: Context, text: String, kind: Kind) {
        val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        val clip = ClipData.newPlainText("", text)
        if (kind == Kind.PERSONAL && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            clip.description.extras = PersistableBundle().apply {
                putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
            }
        }
        manager.setPrimaryClip(clip)
        if (kind != Kind.PERSONAL) return
        if (CLEARS_FROM_A_TIMER) {
            mainHandler.postDelayed({ clearIfUnchanged(manager, text) }, PersonalCopies.LIFETIME_MILLIS)
        } else {
            PersonalCopyKeeper.copied(context, text)
        }
    }

    /** The app's activity started: the person came back to the app (or opened it). */
    fun appStarted(context: Context) = PersonalCopyKeeper.started(context)

    /** The app's window gained or lost the focus Android reads the clipboard by. */
    fun windowFocusChanged(context: Context, hasFocus: Boolean) = PersonalCopyKeeper.focusChanged(context, hasFocus)

    private fun clearIfUnchanged(manager: ClipboardManager, copied: String) {
        val current = manager.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString()
        if (current == copied) manager.clearPrimaryClip()
    }
}

/**
 * Runs [PersonalCopies] in the app: the copy is checked when the window next has focus after the
 * activity started (Android hands the clipboard to the app only once its window has focus, after
 * `onStart` and `onResume`), and at the minute while the window keeps it. The phone's unlock prompt
 * or a dialog takes the focus without the person leaving the app; that is not a return.
 */
private object PersonalCopyKeeper {
    private var copies: PersonalCopies? = null
    private var returned = false
    private var hasFocus = false
    private val handler by lazy { Handler(Looper.getMainLooper()) }
    private val minuteCheck = Runnable { if (hasFocus) copies?.check(PersonalCopies.Moment.IN_FRONT) }

    private fun copies(context: Context): PersonalCopies = copies ?: run {
        val app = context.applicationContext
        val manager = app.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        PersonalCopies(
            store = PreferencesPendingCopyStore(app),
            clipboard = AndroidPersonalClipboard(manager),
            digester = KeystoreCopyDigester(),
            clock = SystemClock::elapsedRealtime,
        ).also { copies = it }
    }

    fun copied(context: Context, text: String) {
        copies(context).copied(text)
        handler.removeCallbacks(minuteCheck)
        handler.postDelayed(minuteCheck, PersonalCopies.LIFETIME_MILLIS)
    }

    fun started(context: Context) {
        copies(context)
        returned = true
    }

    fun focusChanged(context: Context, focused: Boolean) {
        hasFocus = focused
        if (!focused) return
        val moment = if (returned) PersonalCopies.Moment.RETURNED else PersonalCopies.Moment.IN_FRONT
        returned = false
        copies(context).check(moment)
    }
}

/** The clipboard through Android's manager; away from the front, every read is null. */
private class AndroidPersonalClipboard(private val manager: ClipboardManager?) : PersonalClipboard {
    override fun stamp(): Long? = runCatching { manager?.primaryClipDescription?.timestamp }.getOrNull()

    override fun text(): String? = runCatching {
        manager?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString()
    }.getOrNull()

    override fun clear() {
        runCatching { manager?.clearPrimaryClip() }
    }
}

/** The pending copy in a preferences file of its own, which no backup or transfer takes. */
private class PreferencesPendingCopyStore(context: Context) : PendingCopyStore {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    override fun read(): PendingCopy? {
        val digest = prefs.getString(KEY_DIGEST, null) ?: return null
        val stamp = prefs.getLong(KEY_STAMP, NO_STAMP).takeIf { it != NO_STAMP }
        return PendingCopy(digest = digest, copiedAt = prefs.getLong(KEY_COPIED_AT, 0L), clipStamp = stamp)
    }

    override fun write(copy: PendingCopy) = prefs.edit {
        putString(KEY_DIGEST, copy.digest)
        putLong(KEY_COPIED_AT, copy.copiedAt)
        putLong(KEY_STAMP, copy.clipStamp ?: NO_STAMP)
    }

    override fun forget() = prefs.edit { clear() }

    private companion object {
        const val PREFS_NAME = "dosar_personal_copy"
        const val KEY_DIGEST = "digest"
        const val KEY_COPIED_AT = "copiedAt"
        const val KEY_STAMP = "clipStamp"
        const val NO_STAMP = -1L
    }
}

/**
 * A digest keyed with an HMAC key of this phone's Keystore, which never leaves it: the digest of a
 * short value (a PIN, a CNP) can't be checked against guesses anywhere else. Null when the Keystore
 * can't answer, and the copy is then not remembered.
 */
private class KeystoreCopyDigester : PersonalCopyDigester {
    override fun digest(text: String): String? = runCatching {
        val mac = Mac.getInstance(KeyProperties.KEY_ALGORITHM_HMAC_SHA256)
        mac.init(key())
        MachineText.hex(mac.doFinal(text.toByteArray(Charsets.UTF_8)))
    }.getOrNull()

    private fun key(): SecretKey {
        val store = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (store.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry)?.secretKey?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_HMAC_SHA256, ANDROID_KEYSTORE)
        generator.init(KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_SIGN).build())
        return generator.generateKey()
    }

    private companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val KEY_ALIAS = "dosar_personal_copy_digest"
    }
}
