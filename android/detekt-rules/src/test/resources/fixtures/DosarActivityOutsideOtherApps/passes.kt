package fixture

// Through the one path, which says when the device has no app for it.
fun call(context: Context, toasts: DSToastCenter?, phone: String) {
    OtherApps.call(context, toasts, phone)
}

fun openPage(context: Context, toasts: DSToastCenter?, url: String) {
    OtherApps.webPage(context, toasts, url)
}
