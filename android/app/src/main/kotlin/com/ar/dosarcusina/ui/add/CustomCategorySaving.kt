package com.ar.dosarcusina.ui.add

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.ar.dosarcusina.app.graph.AppGraph
import com.ar.dosarcusina.app.graph.OpenBinder
import com.ar.dosarcusina.app.wording.SaveFailureWording
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.store.locks.LockLowering
import com.ar.dosarcusina.store.schema.CategoryTemplate
import com.ar.dosarcusina.store.templates.OwnFields
import com.ar.dosarcusina.store.templates.TemplateStore
import com.ar.dosarcusina.ui.locks.UnlockSession
import com.ar.dosarcusina.ui.shell.FormSaves
import com.ar.dosarcusina.ui.shell.attempting
import com.ar.dosarcusina.ui.shell.undoToast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Saving a category of one's own, from the tap to the save. First, while the form is on screen, what
 * takes time: what the change would pause or bring back is read, and Face ID is asked when its lock
 * goes off. Then the save itself, once, through the form's [saves], which keeps it through the activity
 * being made again. When the form goes while it prepares, the step stops and nothing is said of it
 * ([attempting]): the form shown next is full and can save.
 *
 * [existing] is the category being edited (none for a new one), and `wasSensitive` whether it was
 * locked as the form opened.
 */
@Stable
internal class CustomCategorySaving(
    private val binder: OpenBinder,
    private val graph: AppGraph,
    private val session: UnlockSession,
    private val scope: CoroutineScope,
    val saves: FormSaves<String>,
    val deletes: FormSaves<Unit>,
) {
    /** What the change would pause is read, or Face ID asked, before the save: the button waits for it. */
    var preparing by mutableStateOf(false)
        private set

    /** It prepares, saves or deletes. */
    val isSaving: Boolean get() = preparing || saves.isSaving || deletes.isSaving

    /**
     * The tap on „Salvează”: for a category of one's own, what the change would pause or bring back is
     * read first, and when there is something, the person is asked ([ask]) before anything is saved.
     */
    fun submit(
        existing: CategoryTemplate?,
        wasSensitive: Boolean,
        draft: CustomCategoryDraft,
        ask: (TemplateStore.SwitchEffects) -> Unit,
        failed: (String) -> Unit,
    ) {
        val edited = existing?.takeIf { !it.isBuiltIn }
        if (edited == null) return save(existing, wasSensitive, draft, changingDeadlines = false, failed)
        preparing = true
        scope.launch {
            val read = attempting { withContext(Dispatchers.IO) { binder.templates.effects(draft.switches, edited) } }
            preparing = false
            read.onSuccess { effects ->
                if (!effects.isEmpty) return@onSuccess ask(effects)
                save(existing, wasSensitive, draft, changingDeadlines = false, failed)
            }.onFailure { failed(SaveFailureWording.message(it, formKept = true)) }
        }
    }

    /** Saves [draft]: Face ID first when its lock goes off, then once, away from the main thread. */
    fun save(
        existing: CategoryTemplate?,
        wasSensitive: Boolean,
        draft: CustomCategoryDraft,
        changingDeadlines: Boolean,
        failed: (String) -> Unit,
    ) {
        preparing = true
        scope.launch {
            val lowering = attempting { lowering(existing, wasSensitive, draft.isSensitive) }
            preparing = false
            lowering.onSuccess { confirmed ->
                val save = { persist(existing, wasSensitive, draft, changingDeadlines, confirmed) }
                saves.run(binder, save = save, keep = { it })
            }.onFailure { failed(SaveFailureWording.message(it, formKept = true)) }
        }
    }

    /** Deletes [target], once, away from the main thread, with its „Anulează”. */
    fun delete(target: CategoryTemplate) = deletes.run(
        binder,
        save = { binder.templates.delete(target) },
        toast = { receipt -> undoToast(target.name, receipt) },
        keep = {},
    )

    /** The person's answer when the save turns the lock off; [LockLowering.Needed] when they didn't confirm. */
    private suspend fun lowering(
        existing: CategoryTemplate?,
        wasSensitive: Boolean,
        nextSensitive: Boolean,
    ): LockLowering? {
        if (existing == null || !wasSensitive || nextSensitive) return null
        val reason = Word.app("Protecția a rămas pornită. Ca s-o oprești, confirmă că ești tu.").written()
        return session.confirmLowering(reason) ?: throw LockLowering.Needed()
    }

    private fun persist(
        existing: CategoryTemplate?,
        wasSensitive: Boolean,
        draft: CustomCategoryDraft,
        changingDeadlines: Boolean,
        lowering: LockLowering?,
    ): String {
        val extraSection = draft.buildExtraSection()
        if (existing == null) {
            val made = binder.templates.createCustom(
                name = draft.name.trim(),
                symbol = draft.symbolSystemName,
                switches = draft.switches,
                tint = draft.tintRaw,
                isSensitive = draft.isSensitive,
                ownFields = OwnFields(extraSection),
            )
            return made.key
        }
        if (!existing.isBuiltIn) {
            binder.templates.editCustom(
                template = existing,
                name = draft.name.trim(),
                symbol = draft.symbolSystemName,
                switches = draft.switches,
                changingDeadlines = changingDeadlines,
                order = graph.boxOrder,
                ownFields = OwnFields(extraSection),
            )
        }
        if (draft.isSensitive != wasSensitive) {
            binder.templates.setSensitive(existing, draft.isSensitive, lowering)
        }
        return existing.key
    }
}
