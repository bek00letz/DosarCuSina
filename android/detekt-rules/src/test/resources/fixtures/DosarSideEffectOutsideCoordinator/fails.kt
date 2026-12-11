package fixtures

fun scheduleOutside(alarmManager: Any, notificationManager: Any, appWidgetManager: Any) {
    notificationManager.notify(1, Any())
    alarmManager.setAndAllowWhileIdle(0, 1L, Any())
    appWidgetManager.updateAppWidget(1, Any())
}
