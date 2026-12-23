package fixture

// What the person types, written into what Android saves of the screen.
@Composable
fun Search() {
    val field = rememberTextFieldState()
    var query by rememberSaveable { mutableStateOf("") }
    var note by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue()) }
}
