package fixture

// What the person types kept in memory; what the screen shows kept by id or by choice.
@Composable
fun Search() {
    val field = remember { TextFieldState("") }
    var query by rememberTypedSearch(AppTab.SEARCH)
    var note by rememberDraft(assetId) { "" }
    var editingKey by rememberSaveable { mutableStateOf<String?>(null) }
    var isAdding by rememberSaveable { mutableStateOf(false) }
    var grouping by rememberSaveable { mutableStateOf(AgendaGrouping.TRADE) }
}
