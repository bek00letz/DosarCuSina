package com.ar.dosarcusina.ui.dosar

import com.ar.dosarcusina.app.graph.OpenBinder
import com.ar.dosarcusina.app.wording.SaveFailureWording
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.ui.ds.DSToastTone
import com.ar.dosarcusina.ui.shell.SaveKind
import com.ar.dosarcusina.ui.shell.ScreenSaves
import com.ar.dosarcusina.ui.shell.undoToast

/**
 * „Șterge exemplele”, the one way from the end of the binder and from Setări › Exemple, as the iPhone
 * app's `ExampleRemoval`: every example goes, with „Anulează” bringing each back, and what the person
 * added to one stays theirs, which the toast says too.
 */
object ExampleRemoval {
    /** Removes the examples through the screen's [saves]; a failure is said by [onError]. */
    fun remove(saves: ScreenSaves, binder: OpenBinder, onError: (String) -> Unit) = saves.run(
        SaveKind.ONCE,
        binder,
        save = { binder.examples.removeExamples() },
        toast = { removed -> undoToast(said(removed.value), removed.receipt, tone = DSToastTone.DELETED) },
    ) { result -> result.onFailure { onError(SaveFailureWording.message(it, formKept = false)) } }

    /** What the toast says: [kept] names the examples that stayed, for what the person put in them. */
    private fun said(kept: List<String>): String = if (kept.isEmpty()) {
        Word.app("Am șters exemplele.").written()
    } else {
        Word.app("Am șters exemplele. Ce ai pus tu în ele a rămas al tău.").written()
    }
}
