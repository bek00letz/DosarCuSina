package fixtures

@Composable
fun Upcoming() {
    val today = LocalToday.current
    DSDateField(onDayChange = { day -> save(day.noon(DosarCalendar.zone())) })
    Button(onClick = { scope.launch { snooze(DosarCalendar.today()) } })
    Row(Modifier.clickable { open(DosarCalendar.today()) })
    Rows(today.day, today.zone)
}

fun build(today: CalendarDay = DosarCalendar.today()): Model = Model(today)
