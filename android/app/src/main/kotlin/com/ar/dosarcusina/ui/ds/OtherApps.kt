package com.ar.dosarcusina.ui.ds

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import androidx.core.net.toUri
import com.ar.dosarcusina.core.wording.Word

/** What the app asks another app to do: each says, in its own words, what to do when none can. */
enum class OtherAppTask {
    /** Call a phone number („Sună”). */
    CALL,

    /** Write a message to a phone number („Mesaj”). */
    MESSAGE,

    /** Open a web page: the privacy policy, help, a provider's key page or its terms. */
    WEB_PAGE,

    /** Send a file through the share sheet: a document, a backup. */
    SHARE,

    /** Add a deadline to the phone's calendar. */
    CALENDAR,

    /** Open one of the phone's settings pages: notifications, the screen lock, the camera's permission. */
    PHONE_SETTINGS,
}

/**
 * What the app says when the device has no app for an [OtherAppTask]: what happened and what to do
 * instead, and, where what was handed over can be copied (a number, an address), that it offers to.
 */
object OtherAppWording {
    /** What happened, and what to do instead: each task in its own words, Android's own (android-differs.json). */
    @Suppress("MaxLineLength") // Each sentence is its key, whole.
    fun noApp(task: OtherAppTask): String = when (task) {
        OtherAppTask.CALL -> Word.app(
            "Pe acest dispozitiv nu am găsit o aplicație pentru apeluri. Copiază numărul și sună de pe telefon.",
        )
        OtherAppTask.MESSAGE -> Word.app(
            "Pe acest dispozitiv nu am găsit o aplicație pentru mesaje. Copiază numărul și scrie de pe telefon.",
        )
        OtherAppTask.WEB_PAGE -> Word.app(
            "Nu am găsit o aplicație care să deschidă pagina. Copiază adresa și deschide-o pe alt dispozitiv.",
        )
        OtherAppTask.SHARE -> Word.app(
            "Nu am găsit o aplicație prin care să trimit. Instalează una, de exemplu pentru e-mail, apoi încearcă din nou.",
        )
        OtherAppTask.CALENDAR -> Word.app("Nu am găsit o aplicație de calendar. Instalează una, apoi încearcă din nou.")
        OtherAppTask.PHONE_SETTINGS -> Word.app(
            "Nu am putut deschide setările telefonului. Deschide-le din lista de aplicații.",
        )
    }.written()

    /** Whether the failure's toast offers „Copiază” for what was handed over. */
    fun offersCopy(task: OtherAppTask): Boolean = when (task) {
        OtherAppTask.CALL, OtherAppTask.MESSAGE, OtherAppTask.WEB_PAGE -> true
        OtherAppTask.SHARE, OtherAppTask.CALENDAR, OtherAppTask.PHONE_SETTINGS -> false
    }

    val copy: String get() = Word.app("Copiază").written()

    /** What the toast says once the value is copied: a number, or anything else, as the clipboard keeps it. */
    fun copied(task: OtherAppTask, kind: Clipboard.Kind): String = when {
        kind == Clipboard.Kind.PERSONAL -> Word.app("Copiat. Se șterge singur din memorie într-un minut.").written()
        task == OtherAppTask.CALL || task == OtherAppTask.MESSAGE -> Word.app("Am copiat numărul").written()
        else -> Word.app("Copiat").written()
    }
}

/**
 * The one way the app hands something to another app (the phone app, messages, a browser, the share
 * sheet, the calendar, the phone's settings). A device with no app for it (a tablet without a phone
 * app, a phone with its browser turned off) never stops the app: it says so in the failure toast, in
 * the task's words, and offers to copy a number or an address. `DosarActivityOutsideOtherApps` (detekt)
 * refuses a `startActivity` anywhere else.
 */
object OtherApps {
    /** „Sună”: the phone app with [phone]'s digits; nothing for a number with none. */
    fun call(
        context: Context,
        toasts: DSToastCenter?,
        phone: String,
        copyKind: Clipboard.Kind = Clipboard.Kind.ORDINARY,
    ) {
        val digits = dialable(phone)
        if (digits.isEmpty()) return
        val dial = Intent(Intent.ACTION_DIAL, "$TEL_SCHEME$digits".toUri())
        open(context, toasts, OtherAppTask.CALL, dial, copying = Copying(phone, copyKind))
    }

    /** „Mesaj”: the messages app, written to [phone]. */
    fun message(context: Context, toasts: DSToastCenter?, phone: String) {
        val digits = dialable(phone)
        if (digits.isEmpty()) return
        val write = Intent(Intent.ACTION_SENDTO, "$SMS_SCHEME$digits".toUri())
        open(context, toasts, OtherAppTask.MESSAGE, write, copying = Copying(phone, Clipboard.Kind.ORDINARY))
    }

    /** A web page in the browser. */
    fun webPage(context: Context, toasts: DSToastCenter?, url: String) {
        val view = Intent(Intent.ACTION_VIEW, url.toUri())
        open(context, toasts, OtherAppTask.WEB_PAGE, view, copying = Copying(url, Clipboard.Kind.ORDINARY))
    }

    /** The share sheet for [send] (an `ACTION_SEND`), titled [title]. Whether it opened. */
    fun share(context: Context, toasts: DSToastCenter?, send: Intent, title: String): Boolean =
        open(context, toasts, OtherAppTask.SHARE, Intent.createChooser(send, title))

    /** What „Copiază” in the failure toast copies, and how the clipboard keeps it. */
    data class Copying(val value: String, val kind: Clipboard.Kind)

    /**
     * Opens the first of [intents] the device has an app for, each a way to do [task] (the phone's
     * security settings, else its first settings page). When none opens, the failure toast says so,
     * with „Copiază” for [copying] where the task offers it. Whether one opened.
     */
    fun open(
        context: Context,
        toasts: DSToastCenter?,
        task: OtherAppTask,
        vararg intents: Intent,
        copying: Copying? = null,
    ): Boolean {
        val outsideAnActivity = context.activity() == null
        val opened = firstThatOpens(intents.toList()) { intent ->
            if (outsideAnActivity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }
        if (!opened && toasts != null) toasts.show(noAppToast(context, toasts, task, copying))
        return opened
    }

    private fun noAppToast(context: Context, toasts: DSToastCenter, task: OtherAppTask, copying: Copying?): DSToast {
        val offer = copying?.takeIf { OtherAppWording.offersCopy(task) }?.let { copied ->
            DSToast.Offer(OtherAppWording.copy) {
                Clipboard.copy(context, copied.value, copied.kind)
                toasts.show(DSToast(OtherAppWording.copied(task, copied.kind)))
            }
        }
        return DSToast.failure(OtherAppWording.noApp(task), offer)
    }

    /**
     * Tries [targets] in order until one starts. One the device has no app for
     * ([ActivityNotFoundException]), or one the app may not start ([SecurityException]), passes to
     * the next; any other failure isn't this one's to hide. Whether one started.
     */
    internal fun <T> firstThatOpens(targets: List<T>, start: (T) -> Unit): Boolean = targets.any { target ->
        try {
            start(target)
            true
        } catch (_: ActivityNotFoundException) {
            false
        } catch (_: SecurityException) {
            false
        }
    }

    /** The activity [this] is, or wraps (a sheet's context wraps the app's activity). */
    private tailrec fun Context.activity(): Activity? = when (this) {
        is Activity -> this
        is ContextWrapper -> baseContext.activity()
        else -> null
    }

    /** The digits a phone app dials, and a leading plus: „+40 721 000 000” is „+40721000000”. */
    fun dialable(phone: String): String = phone.filter { it.isDigit() || it == '+' }

    private const val TEL_SCHEME = "tel:"
    private const val SMS_SCHEME = "smsto:"
}
