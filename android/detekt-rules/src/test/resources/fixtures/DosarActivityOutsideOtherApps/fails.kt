package fixture

// A call and a web page handed straight to the system: a tablet without a phone app stops the app.
fun call(context: Context, digits: String) {
    context.startActivity(Intent(Intent.ACTION_DIAL, "tel:$digits".toUri()))
}

fun openPage(activity: Activity, url: String) {
    runCatching { activity.startActivity(Intent(Intent.ACTION_VIEW, url.toUri())) }
}

// The app's own screen, started bare: it goes through OwnScreens, which takes only the app's own.
fun openBackup(activity: Activity, backup: Uri) {
    activity.startActivity(MainActivity.openBackupIntent(activity, backup))
}

// Pickers whose launch stops the app when Files or the contacts app is turned off.
@Composable
fun FilePicker(onPicked: (Uri?) -> Unit) {
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument(), onPicked)
    DSSecondaryButton(title = "Din Fișiere", onClick = { picker.launch(arrayOf("*/*")) })
}

class ContactsActivity : ComponentActivity() {
    private val picker = registerForActivityResult(ActivityResultContracts.PickContact()) { }
    private val camera = activityResultRegistry.register("camera", ActivityResultContracts.TakePicturePreview()) { }
}
