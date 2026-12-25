package fixtures

fun onSetOnHome(scope: CoroutineScope, binder: OpenBinder, template: CategoryTemplate, isOn: Boolean) {
    scope.launch {
        runCatching { withContext(Dispatchers.IO) { binder.templates.setOnHome(template, isOn) } }
    }
}

fun forget(scope: CoroutineScope, binder: OpenBinder, key: String) {
    scope.launch(Dispatchers.IO) { saveLesson(binder, key) }
}

fun snooze(scope: CoroutineScope, obligations: ObligationActions, target: Obligation) {
    scope.launch { withContext(Dispatchers.IO) { obligations.snooze(target, DAYS) } }
}

suspend fun loadExamples(open: OpenBinder) = withContext(Dispatchers.IO) { open.examples.loadExamples() }

suspend fun adopt(open: OpenBinder, id: UUID?) = withContext(Dispatchers.IO) { id?.let(open.examples::adopt) }
