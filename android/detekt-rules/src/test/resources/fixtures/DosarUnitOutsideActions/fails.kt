package fixtures

fun saveCompletion(binder: OpenBinder, picked: PickedDocument) {
    val done = binder.obligations.complete(deadline)
    binder.unit.perform(now = Instant.now()) { step -> keep(step, picked, done.value) }
}

fun forget(unit: UnitOfWork) = unit.performUndoable { step -> step.delete(lesson) }
