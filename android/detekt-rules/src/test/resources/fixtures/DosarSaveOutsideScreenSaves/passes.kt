package fixtures

fun onSetOnHome(saves: ScreenSaves, binder: OpenBinder, template: CategoryTemplate, isOn: Boolean) {
    saves.run(SaveKind.IN_ORDER, binder, { binder.templates.setOnHome(template, isOn) }) {}
}

suspend fun picture(file: File) = withContext(Dispatchers.IO) { PictureDecoding.shown(file::open, MAX_SIDE) }

fun refresh(scope: CoroutineScope, intake: IntakeInbox) {
    scope.launch(Dispatchers.IO) { intake.refresh() }
}

suspend fun page(binder: OpenBinder, digest: String) = withContext(Dispatchers.IO) {
    binder.store.files.file(digest).open().use { it.readBytes() }
}

suspend fun found(binder: OpenBinder, query: String) = withContext(Dispatchers.Default) {
    binder.search.current().search(query)
}

suspend fun locked(binder: OpenBinder) = withContext(Dispatchers.IO) { binder.binderLocks(binder.snapshot.value) }

suspend fun effects(binder: OpenBinder, switches: CategorySwitches, edited: CategoryTemplate) =
    withContext(Dispatchers.IO) { binder.templates.effects(switches, edited) }

suspend fun own(templates: List<CategoryTemplate>) = withContext(Dispatchers.Default) {
    templates.filter { !it.isBuiltIn }
}
