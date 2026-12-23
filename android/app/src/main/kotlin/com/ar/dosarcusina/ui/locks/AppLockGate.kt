package com.ar.dosarcusina.ui.locks

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import com.ar.dosarcusina.app.graph.OpenBinder
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.store.BinderSnapshot
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.locks.BinderLocks
import com.ar.dosarcusina.ui.ds.DS
import com.ar.dosarcusina.ui.ds.DSAnimatedVisibility
import com.ar.dosarcusina.ui.ds.DSCenteredScroll
import com.ar.dosarcusina.ui.ds.DSLockedState
import com.ar.dosarcusina.ui.ds.DSSecondaryButton
import com.ar.dosarcusina.ui.ds.DSSpace
import com.ar.dosarcusina.ui.ds.DSText
import com.ar.dosarcusina.ui.ds.DSTextStyle
import com.ar.dosarcusina.ui.ds.dsReadableWidth
import com.ar.dosarcusina.ui.shell.LockGate
import com.ar.dosarcusina.ui.shell.RouteLock
import com.ar.dosarcusina.ui.shell.UnnamedLock
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * The app's [LockGate] over [OpenBinder] and [UnlockSession]: checks section locks through
 * [CategoryLocks] / [BinderLocks] (never missing-template `false`) and renders [DSLockedState].
 * Reads Compose state ([currentSnapshot], [currentLockGeneration], [UnlockSession.isUnlocked]) so
 * any screen inside [RouteLockGate] recomposes immediately when a lock changes or opens.
 */
class AppLockGate(
    private val binder: OpenBinder,
    private val session: UnlockSession,
) : LockGate {
    private var currentSnapshot by mutableStateOf(binder.snapshot.value)
    private var currentLockGeneration by mutableLongStateOf(binder.locks.choices.generation.value)
    private var visibleLockedGates by mutableIntStateOf(0)

    /** Whether any route or sheet is currently displaying a locked gate on screen. */
    val isShowingLockedGate: Boolean get() = visibleLockedGates > 0

    /** Keeps Compose snapshot state aligned with [binder]'s flows. */
    fun syncState(snapshot: BinderSnapshot, lockGeneration: Long) {
        currentSnapshot = snapshot
        currentLockGeneration = lockGeneration
    }

    override fun isClosed(lock: RouteLock): Boolean {
        @Suppress("UNUSED_EXPRESSION")
        currentLockGeneration
        if (session.isUnlocked) return false
        val snap = currentSnapshot
        return when (lock) {
            RouteLock.Open, RouteLock.DrawnByItsScreen -> false
            // A section that can't be found is locked while anything of the binder is (BinderLocks).
            is RouteLock.Section -> snap.all(Tables.assets).firstOrNull { it.id == lock.assetId }?.let { asset ->
                val template = snap.all(Tables.templates).firstOrNull { it.key == asset.templateKey }
                binder.locks.isSensitive(asset.templateKey, template)
            } ?: binder.binderLocks(snap).anySectionLocked
            RouteLock.UnknownSection -> binder.binderLocks(snap).anySectionLocked
        }
    }

    @Composable
    override fun Locked(lock: RouteLock, inSheet: Boolean, onClose: () -> Unit, unnamed: UnnamedLock) {
        DisposableEffect(Unit) {
            visibleLockedGates += 1
            onDispose { visibleLockedGates = maxOf(0, visibleLockedGates - 1) }
        }
        val snap = currentSnapshot
        val sectionTitle = when (lock) {
            is RouteLock.Section -> snap.all(Tables.assets).firstOrNull { it.id == lock.assetId }?.name
            else -> null
        }
        val heading = when {
            sectionTitle != null -> Word.app("„%@” e protejat", Word.text(sectionTitle)).written()
            unnamed == UnnamedLock.SECTION -> LockedWording.section
            else -> LockedWording.document
        }
        val reason = when {
            sectionTitle != null -> Word.app("Deschide secțiunea „%@”.", Word.text(sectionTitle)).written()
            unnamed == UnnamedLock.SECTION -> Word.app("Deschide secțiunea protejată.").written()
            else -> Word.app("Deschide actul protejat.").written()
        }
        LockedGateView(
            title = heading,
            message = Word.app("Deschide cu %@ ca să vezi ce e înăuntru.", Word.text(LockedWording.deviceUnlock))
                .written(),
            reason = reason,
            session = session,
            inSheet = inSheet,
            onClose = onClose,
        )
    }

    /** Checks whether [assetId] is currently locked behind [session]. */
    fun isAssetLocked(assetId: UUID): Boolean = isClosed(RouteLock.Section(assetId))

    /** Checks whether category [key] is currently locked behind [session]. */
    fun isCategoryLocked(key: String): Boolean {
        @Suppress("UNUSED_EXPRESSION")
        currentLockGeneration
        if (session.isUnlocked) return false
        val template = currentSnapshot.all(Tables.templates).firstOrNull { it.key == key }
        return binder.locks.isSensitive(key, template)
    }

    /** Current [BinderLocks] snapshot for readiness, search and listings. */
    fun binderLocks(): BinderLocks {
        @Suppress("UNUSED_EXPRESSION")
        currentLockGeneration
        return binder.binderLocks(currentSnapshot)
    }
}

/** Shared locked view for sections, readiness checklists, and app lock. */
@Composable
fun LockedGateView(
    title: String,
    message: String,
    reason: String,
    session: UnlockSession,
    inSheet: Boolean = false,
    onClose: () -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    var feedback by remember { mutableStateOf<String?>(null) }

    DSCenteredScroll {
        Column(
            modifier = Modifier.dsReadableWidth().padding(DSSpace.m),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(DSSpace.m),
        ) {
            DSLockedState(
                title = title,
                message = message,
                unlockTitle = Word.app("Deblochează").written(),
                onUnlock = {
                    if (!session.isAuthenticating) {
                        scope.launch {
                            feedback = session.unlock(reason).feedbackMessage
                        }
                    }
                },
                isWorking = session.isAuthenticating,
            )
            DSAnimatedVisibility(visible = feedback != null) {
                DSText(
                    feedback.orEmpty(),
                    DSTextStyle.SUBHEADLINE,
                    Modifier.fillMaxWidth().padding(horizontal = DSSpace.m),
                    color = DS.colors.secondaryLabel,
                    textAlign = TextAlign.Center,
                )
            }
            if (inSheet) {
                DSSecondaryButton(Word.app("Închide").written(), onClick = onClose)
            }
        }
    }
}
