package fixtures

fun onSetOnHome(saves: ScreenSaves, binder: OpenBinder, template: CategoryTemplate, isOn: Boolean) {
    saves.run(SaveKind.IN_ORDER, binder, { binder.templates.setOnHome(template, isOn) }) {}
}

suspend fun picture(file: File) = withContext(Dispatchers.IO) { PictureDecoding.shown(file::open, MAX_SIDE) }

fun refresh(scope: CoroutineScope, intake: IntakeInbox) {
    scope.launch(Dispatchers.IO) { intake.refresh() }
}
