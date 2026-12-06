package app.olauncher.data

enum class Friction(val waitSeconds: Int) { NONE(0), MORNING(15), OFFICE(15), EVENING(30) }

data class FrictionSchedule(
    val wakeStart: Int = 300, val wakeEnd: Int = 660,
    val officeStart: Int = 540, val officeEnd: Int = 1020,
    val eveningStart: Int = 1200, val officeEnabled: Boolean = false,
) {
    fun at(minute: Int, minutesSinceWake: Long?): Friction = when {
        minute >= eveningStart || minute < wakeStart -> Friction.EVENING
        minutesSinceWake != null && minutesSinceWake in 0L..59L -> Friction.MORNING
        officeEnabled && minute in officeStart until officeEnd -> Friction.OFFICE
        else -> Friction.NONE
    }
}
