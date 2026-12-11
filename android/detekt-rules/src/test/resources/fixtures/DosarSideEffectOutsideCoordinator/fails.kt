package fixtures

fun scheduleOutside(alarmManager: Any, notificationManager: Any, appWidgetManager: Any) {
    notificationManager.notify(1, Any())
    alarmManager.setAndAllowWhileIdle(0, 1L, Any())
    appWidgetManager.updateAppWidget(1, Any())
}

fun postAroundTheRule(context: Any) {
    val notice = NotificationCompat.Builder(context, "channel").build()
    val center = NotificationManagerCompat.from(context)
    center.notify(1, notice)
}
