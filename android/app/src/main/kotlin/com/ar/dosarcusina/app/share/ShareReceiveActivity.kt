package com.ar.dosarcusina.app.share

import android.app.Application
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.core.content.IntentCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.ar.dosarcusina.app.MainActivity
import com.ar.dosarcusina.app.appGraph
import com.ar.dosarcusina.app.locale.AppLocale
import com.ar.dosarcusina.ui.ds.DosarTheme
import com.ar.dosarcusina.ui.ds.OwnScreens
import com.ar.dosarcusina.ui.shell.PREF_NOTIFICATIONS_ON
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import java.io.File
import java.io.InputStream

/**
 * „Dosar cu Șină” in Android's share sheet, from Gmail, WhatsApp, Photos and Files: the iPhone app's
 * share extension (ios/DosarCuSinaShare/ShareViewController.swift). It only copies what it receives
 * into the inbox and says what happens next; reading the document happens later in the app, where
 * the person reviews it in De verificat. No database, no recognition here, so it stays light. A
 * backup shared alone isn't copied here: the app opens it in „Pune înapoi o copie” ([OpenedFile]).
 *
 * It is also where a file another app opens with the app arrives (a tap in Files, an attachment, a
 * download): the one way in for another app's files. It opens in the sender's task and closes there,
 * and hands a backup to the app's own task ([MainActivity.openBackupIntent]), so the binder's screens
 * never open inside the app that sent it.
 *
 * The confirmation stays until „Închide”; while copying, „Renunță” (or back) stops the share and the
 * screen closes once what it staged is gone. The share keeps running across a turn of the phone
 * ([ShareReceiveModel]).
 */
class ShareReceiveActivity : ComponentActivity() {
    private val model: ShareReceiveModel by viewModels()

    // Romanian on every phone, before Android 13 too (AppLocale).
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLocale.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        model.start(SharedIntent.items(intent, contentResolver, packageName, applicationInfo.dataDir))
        setContent {
            DosarTheme {
                // A backup shared alone went to the app's „Pune înapoi o copie”: nothing is left to say here.
                val handedOver by model.handedOver.collectAsState()
                LaunchedEffect(handedOver) { if (handedOver) finish() }
                val phase by model.phase.collectAsState()
                val stopping by model.stopping.collectAsState()
                BackHandler { if (phase == ShareConfirmation.Phase.Working) stop() else finish() }
                ShareConfirmationScreen(
                    phase = phase,
                    isStopping = stopping,
                    onClose = ::finish,
                    onStop = ::stop,
                )
            }
        }
    }

    /** „Renunță”: the share stops at once, and the screen closes once what it staged is gone. */
    private fun stop() {
        model.stop { finish() }
    }
}

/**
 * The share itself, kept across a turn of the phone, as the iPhone app's `ShareModel`: it starts
 * once, delivers away from the main thread ([ShareDelivery]), and is stopped by „Renunță” or by the
 * screen going for good while it still copies.
 */
class ShareReceiveModel(application: Application, saved: SavedStateHandle) : AndroidViewModel(application) {
    /**
     * This share's name, kept with the screen: when Android closes the app under the confirmation and
     * opens the screen again, the share runs again under the same name, and lands once ([ShareDelivery]).
     */
    private val share: UUID = saved.get<String>(SHARE_KEY)?.let { runCatching { UUID.fromString(it) }.getOrNull() }
        ?: UUID.randomUUID().also { saved[SHARE_KEY] = it.toString() }

    private val cancellation = ShareCancellation()
    private val current = MutableStateFlow<ShareConfirmation.Phase>(ShareConfirmation.Phase.Working)
    private val isStopping = MutableStateFlow(false)
    private var receiving: Job? = null

    /** What the confirmation shows and says. */
    val phase: StateFlow<ShareConfirmation.Phase> = current.asStateFlow()

    /** „Renunță” was tapped: the screen closes once, whatever else is tapped meanwhile. */
    val stopping: StateFlow<Boolean> = isStopping.asStateFlow()

    private val handOver = MutableStateFlow(false)

    /** The share was a backup, handed to the app's „Pune înapoi o copie”: the screen closes. */
    val handedOver: StateFlow<Boolean> = handOver.asStateFlow()

    /**
     * Receives [items]. A file shared or opened alone is first known by its first bytes ([OpenedFile]): a
     * backup goes to the app, which opens it in Setări's „Pune înapoi o copie” as it opens one from
     * Files; anything else is delivered into De verificat as always, and a file that is neither a
     * backup nor anything De verificat takes is said plainly ([ShareConfirmation.Phase.Unopenable]).
     */
    fun start(items: List<IncomingItem>) {
        if (receiving != null) return
        val app = getApplication<Application>()
        val graph = app.appGraph
        receiving = viewModelScope.launch {
            val alone = items.singleOrNull() as? ContentItem
            val destination = alone?.let { file ->
                withContext(Dispatchers.IO) {
                    OpenedFile.destination(OpenedFile.header(file::open), file.mimeType, file.name)
                }
            }
            if (alone != null && destination == OpenedFile.Destination.RESTORE) {
                if (!cancellation.isStopped) {
                    OwnScreens.open(app, MainActivity.openBackupIntent(app, alone.uri))
                    handOver.value = true
                }
                return@launch
            }
            val delivered = withContext(Dispatchers.IO) {
                val setting = graph.preferences[PREF_NOTIFICATIONS_ON] as? JsonPrimitive
                val notificationsOn = setting?.booleanOrNull ?: true
                ShareDelivery.deliver(
                    items = items,
                    inbox = graph.inbox,
                    center = AndroidInboxNoticeCenter(app),
                    notificationsOn = notificationsOn,
                    stop = cancellation,
                    share = share,
                )
            }
            // None: the person stopped the share; the screen is closing.
            if (delivered != null) {
                val unopenable = delivered == ShareConfirmation.Phase.Unsupported &&
                    destination == OpenedFile.Destination.CANNOT_OPEN
                current.value = if (unopenable) ShareConfirmation.Phase.Unopenable else delivered
            }
        }
    }

    /** Stops the share („Renunță”) and calls [then] once it has left nothing behind. */
    fun stop(then: () -> Unit) {
        if (isStopping.value) return
        isStopping.value = true
        cancellation.stop()
        viewModelScope.launch {
            receiving?.join()
            then()
        }
    }

    override fun onCleared() {
        // The screen went for good while copying: nothing of the share stays.
        cancellation.stop()
        super.onCleared()
    }

    private companion object {
        const val SHARE_KEY = "dosar.share.id"
    }
}

/** What a share's intent holds, as the items the inbox receives. */
internal object SharedIntent {
    /**
     * The items of a share: each file it hands over (`EXTRA_STREAM`, one or several), or the file
     * another app opened with the app (its data), else the text it carries (`EXTRA_TEXT`). Only another
     * app's files are taken: never one of this app's own.
     */
    fun items(intent: Intent?, resolver: ContentResolver, packageName: String, dataDir: String?): List<IncomingItem> {
        intent ?: return emptyList()
        val streams = when (intent.action) {
            Intent.ACTION_SEND ->
                listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
            Intent.ACTION_SEND_MULTIPLE ->
                IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                    .orEmpty()
                    .filterNotNull()
            Intent.ACTION_VIEW -> listOfNotNull(intent.data)
            else -> emptyList()
        }
        if (streams.isNotEmpty()) {
            return streams.map { ContentItem(resolver, it, intent.type, isOwn(it, packageName, dataDir)) }
        }
        val text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
        return listOf(IncomingItem.Text(text.orEmpty()))
    }

    /** Whether [uri] names one of this app's own files: its own provider, or a file in its own folder. */
    private fun isOwn(uri: Uri, packageName: String, dataDir: String?): Boolean = when (uri.scheme) {
        ContentResolver.SCHEME_CONTENT ->
            uri.authority?.let { it == packageName || it.startsWith("$packageName.") } == true
        ContentResolver.SCHEME_FILE -> {
            val path = uri.path?.let { runCatching { File(it).canonicalPath }.getOrNull() }
            path == null || (dataDir != null && path.startsWith(File(dataDir).canonicalPath))
        }
        else -> true
    }
}

/**
 * A file another app shared or opened, read through Android's content resolver: the type and name it
 * states, the size it states, and its bytes as a stream when the share copies it. [isOwn]: one of
 * this app's own files, never read as another app's.
 */
internal class ContentItem(
    private val resolver: ContentResolver,
    /** Where the sender keeps the file. */
    val uri: Uri,
    private val intentType: String?,
    private val isOwn: Boolean,
) : IncomingItem.Stream {
    private val facts: Pair<String?, Long?> by lazy { queryFacts() }

    override val mimeType: String?
        get() = runCatching { resolver.getType(uri) }.getOrNull() ?: intentType?.takeIf { !ShareInbox.saysNothing(it) }

    override val name: String? get() = facts.first

    override val statedSize: Long? get() = facts.second

    override fun open(): InputStream? {
        if (isOwn) throw SecurityException("not another app's file")
        return resolver.openInputStream(uri)
    }

    private fun queryFacts(): Pair<String?, Long?> = runCatching {
        val columns = arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        resolver.query(uri, columns, null, null, null)?.use { cursor ->
            if (!cursor.moveToFirst()) return@use null to null
            val nameColumn = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            val sizeColumn = cursor.getColumnIndex(OpenableColumns.SIZE)
            val name = if (nameColumn >= 0 && !cursor.isNull(nameColumn)) cursor.getString(nameColumn) else null
            val size = if (sizeColumn >= 0 && !cursor.isNull(sizeColumn)) cursor.getLong(sizeColumn) else null
            name to size?.takeIf { it >= 0 }
        }
    }.getOrNull() ?: (uri.lastPathSegment?.takeIf { uri.scheme == ContentResolver.SCHEME_FILE } to null)
}
