package fixtures

fun onSetOnHome(scope: CoroutineScope, binder: OpenBinder, template: CategoryTemplate, isOn: Boolean) {
    scope.launch {
        runCatching { withContext(Dispatchers.IO) { binder.templates.setOnHome(template, isOn) } }
    }
}

fun forget(scope: CoroutineScope, binder: OpenBinder, key: String) {
    scope.launch(Dispatchers.IO) { saveLesson(binder, key) }
}
