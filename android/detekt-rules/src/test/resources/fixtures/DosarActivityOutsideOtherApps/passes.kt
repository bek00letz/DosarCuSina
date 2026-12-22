package fixture

// Through the one path, which says when the device has no app for it.
fun call(context: Context, toasts: DSToastCenter?, phone: String) {
    OtherApps.call(context, toasts, phone)
}

fun openPage(context: Context, toasts: DSToastCenter?, url: String) {
    OtherApps.webPage(context, toasts, url)
}

// One of the app's own screens, by an explicit intent naming it.
fun openBackup(activity: Activity, backup: Uri) {
    OwnScreens.open(activity, MainActivity.openBackupIntent(activity, backup))
}

fun forwardLink(activity: Activity, link: Uri) {
    OwnScreens.open(activity, LinkEntryActivity.forwarding(activity, link))
}

// A picker made through OtherApps; its launch says when Files is turned off. Other launches and
// registers are not a picker's.
@Composable
fun FilePicker(onPicked: (Uri?) -> Unit) {
    val picker = rememberOtherAppLauncher(OtherAppTask.FILES, ActivityResultContracts.OpenDocument(), onPicked)
    val scope = rememberCoroutineScope()
    DSSecondaryButton(title = "Din Fișiere", onClick = { picker.launch(arrayOf("*/*")) })
    LaunchedEffect(Unit) { scope.launch { receiver.register(context) } }
}
