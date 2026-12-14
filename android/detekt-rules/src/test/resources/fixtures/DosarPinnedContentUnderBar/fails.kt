package fixtures

@Composable
fun EditSheet() {
    DSPinnedActionScaffold(action = { Save() }) {
        Column(Modifier.verticalScroll(rememberScrollState())) { Fields() }
    }
}

@Composable
fun MoveSheet() {
    DSPinnedActionScaffold(action = { Save() }) { clearOfBar ->
        Column(Modifier.verticalScroll(rememberScrollState())) { Fields() }
    }
}
