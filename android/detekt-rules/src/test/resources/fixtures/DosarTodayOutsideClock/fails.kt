package fixtures

@Composable
fun Upcoming() {
    val today = remember { DosarCalendar.today() }
    val zone = DosarCalendar.zone()
    Rows(today, zone)
}

@Composable
fun Badge(today: CalendarDay = DosarCalendar.today()) {
    Column { Text(DueWording.text(today, DosarCalendar.zone())) }
}
