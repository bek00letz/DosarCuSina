package com.ar.dosarcusina.ui.ds

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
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

    /** Take a photo with the phone's camera app. */
    CAMERA,

    /** Pick a photo: a document's pages, its back, a section's picture. */
    PHOTOS,

    /** Pick a file, or save one (a backup), through the phone's Files. */
    FILES,

    /** Pick someone from the phone's contacts. */
    CONTACTS,

    /** Ask for a permission: notifications, the camera. */
    PERMISSION,
    ;

    /**
     * Whether it is a picker the app waits on, whose answer comes back to the screen that opened it:
     * time in one isn't time away from the app ([PickerStay]), as on the iPhone, where pickers open
     * inside the app. Anything else (a call, a page, the share sheet) is leaving it.
     */
    val isPicker: Boolean
        get() = when (this) {
            CAMERA, PHOTOS, FILES, CONTACTS, PERMISSION -> true
            CALL, MESSAGE, WEB_PAGE, SHARE, CALENDAR, PHONE_SETTINGS -> false
        }
}

/**
 * Told when a picker the app opened ([OtherAppTask.isPicker]) starts and when it answers, so the
 * locks don't count the time in it as time away. Provided by the app's root ([LocalPickerStay]).
 */
interface PickerStay {
    fun opened()

    fun answered()

    companion object {
        /** Tells no one: outside the app's root, where no lock counts time away. */
        val NONE: PickerStay = object : PickerStay {
            override fun opened() = Unit

            override fun answered() = Unit
        }
    }
}

/** Where a picker says it started and answered: the unlock session, from the app's root. */
val LocalPickerStay = staticCompositionLocalOf { PickerStay.NONE }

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
        OtherAppTask.CAMERA -> Word.app(
            "Nu am găsit o aplicație de cameră. Alege o poză a actului din poze sau din Fișiere.",
        )
        OtherAppTask.PHOTOS -> Word.app(
            "Nu am găsit o aplicație din care să aleg o poză. Verifică în setările telefonului că aplicația Fișiere e pornită.",
        )
        OtherAppTask.FILES -> Word.app(
            "Nu am putut deschide aplicația Fișiere. Verifică în setările telefonului că e pornită.",
        )
        OtherAppTask.CONTACTS -> Word.app("Nu am găsit o aplicație de contacte. Scrie numele și numărul mai jos.")
        OtherAppTask.PERMISSION -> Word.app(
            "Telefonul nu a putut cere permisiunea. Dă-o din setările telefonului, la Dosar cu Șină.",
        )
    }.written()

    /** Whether the failure's toast offers „Copiază” for what was handed over. */
    fun offersCopy(task: OtherAppTask): Boolean = when (task) {
        OtherAppTask.CALL, OtherAppTask.MESSAGE, OtherAppTask.WEB_PAGE -> true
        OtherAppTask.SHARE, OtherAppTask.CALENDAR, OtherAppTask.PHONE_SETTINGS, OtherAppTask.CAMERA,
        OtherAppTask.PHOTOS, OtherAppTask.FILES, OtherAppTask.CONTACTS, OtherAppTask.PERMISSION,
        -> false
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
 * sheet, the calendar, the phone's settings), and, through [rememberOtherAppLauncher], the system's
 * pickers and requests (the camera, photos, files, contacts, a permission). A device with no app for
 * it (a tablet without a phone app, a phone with its browser or Files turned off) never stops the
 * app: it says so in the failure toast, in the task's words, and offers to copy a number or an
 * address. `DosarActivityOutsideOtherApps` (detekt) refuses a `startActivity` or an activity-result
 * launcher made anywhere else.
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
        if (!opened) sayNoApp(context, toasts, task, copying)
        return opened
    }

    /** The failure toast for [task], with „Copiază” for [copying] where the task offers it. */
    internal fun sayNoApp(context: Context, toasts: DSToastCenter?, task: OtherAppTask, copying: Copying? = null) {
        toasts?.show(noAppToast(context, toasts, task, copying))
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

    /** The digits a phone app dials, and a leading plus: „+40 721 000 000” is „+40721000000”. */
    fun dialable(phone: String): String = phone.filter { it.isDigit() || it == '+' }

    private const val TEL_SCHEME = "tel:"
    private const val SMS_SCHEME = "smsto:"
}

/**
 * A system picker or request (the camera, photos, files, saving a file, contacts, a permission) started
 * through an activity-result launcher. Made only by [rememberOtherAppLauncher], so [launch] goes the way
 * [OtherApps.open] does: when the device has no app for it, or it is turned off, the failure toast says
 * so in its task's words instead of the app stopping.
 */
class OtherAppLauncher<I> internal constructor(
    private val start: (I) -> Unit,
    private val noApp: () -> Unit,
) {
    /** Starts the picker or request with [input]. Whether it started. */
    fun launch(input: I): Boolean = launchFirst(listOf(input))

    /**
     * Starts the first of [inputs] the device has an app for, each a way to the same thing (an app's
     * page in the phone's settings, else its details page); the failure toast only when none starts.
     * Whether one started.
     */
    fun launchFirst(inputs: List<I>): Boolean = OtherApps.firstThatOpens(inputs, start).also { started ->
        if (!started) noApp()
    }
}

/**
 * The one way to make an activity-result launcher: [contract] as `rememberLauncherForActivityResult`
 * makes it, for [task], with [onResult] as its answer. The launcher keeps what Android keeps across the
 * app being closed in the background (the answer still arrives), as the one it wraps does.
 */
@Composable
fun <I, O> rememberOtherAppLauncher(
    task: OtherAppTask,
    contract: ActivityResultContract<I, O>,
    onResult: (O) -> Unit,
): OtherAppLauncher<I> {
    val stay = if (task.isPicker) LocalPickerStay.current else PickerStay.NONE
    val launcher = rememberLauncherForActivityResult(contract) { result ->
        stay.answered()
        onResult(result)
    }
    val context = LocalContext.current
    val toasts = LocalToastCenter.current
    return remember(task, launcher, context, toasts, stay) {
        OtherAppLauncher(
            // Told once it has started: a picker the device has no app for was never opened.
            start = { input ->
                launcher.launch(input)
                stay.opened()
            },
            noApp = { OtherApps.sayNoApp(context, toasts, task) },
        )
    }
}

/**
 * The one way the app opens one of its own screens (an activity of its own), as the share target or a
 * link's way in hands on to the app's main screen. It takes only an explicit intent that names one of
 * the app's own classes, so nothing reaches another app this way: anything else is refused before it
 * starts. Another app goes through [OtherApps], which says when the device has no app for it.
 * `DosarActivityOutsideOtherApps` (detekt) refuses a `startActivity` anywhere but here and there.
 */
object OwnScreens {
    /** Opens [intent], which must name one of the app's own classes. */
    fun open(context: Context, intent: Intent) {
        require(isOwn(appPackage = context.packageName, target = intent.component?.packageName)) {
            "OwnScreens opens only the app's own screens, by an explicit intent: use OtherApps for another app."
        }
        if (context.activity() == null) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }

    /** Whether an intent's [target] package is the app's own ([appPackage]); an implicit intent has none. */
    internal fun isOwn(appPackage: String, target: String?): Boolean = target != null && target == appPackage
}

/** The activity [this] is, or wraps (a sheet's context wraps the app's activity). */
private tailrec fun Context.activity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.activity()
    else -> null
}
