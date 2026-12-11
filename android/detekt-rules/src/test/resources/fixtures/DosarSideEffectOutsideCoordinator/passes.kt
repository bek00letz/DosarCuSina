package fixtures

fun readPermissionAndCancelJob(notificationManagerCompat: Any, job: Any) {
    notificationManagerCompat.areNotificationsEnabled()
    job.cancel()
}
