package fixtures

fun saveCompletion(binder: OpenBinder, picked: PickedDocument) {
    binder.obligations.complete(deadline, paper = picked.asPaper())
    binder.history.file(visit, paper = picked.asPaper())
    work.perform()
}
