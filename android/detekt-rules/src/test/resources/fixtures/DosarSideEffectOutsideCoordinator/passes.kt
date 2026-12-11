package fixtures

fun readPermissionAndCancelJob(notificationManagerCompat: Any, job: Any, context: Any) {
    notificationManagerCompat.areNotificationsEnabled()
    NotificationManagerCompat.from(context).areNotificationsEnabled()
    job.cancel()
}
