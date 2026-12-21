package fixture

// A call and a web page handed straight to the system: a tablet without a phone app stops the app.
fun call(context: Context, digits: String) {
    context.startActivity(Intent(Intent.ACTION_DIAL, "tel:$digits".toUri()))
}

fun openPage(activity: Activity, url: String) {
    runCatching { activity.startActivity(Intent(Intent.ACTION_VIEW, url.toUri())) }
}
