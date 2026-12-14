package fixtures

@Composable
fun EditSheet() {
    DSPinnedActionScaffold(action = { Save() }) { clearOfBar ->
        Column(Modifier.verticalScroll(rememberScrollState()).padding(clearOfBar)) { Fields() }
    }
}

@Composable
fun RenameSheet() {
    DSPinnedActionScaffold(action = { Save() }, content = { Column(Modifier.padding(it)) { Fields() } })
}
