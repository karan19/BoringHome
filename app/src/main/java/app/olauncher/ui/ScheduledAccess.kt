package app.olauncher.ui

import android.app.TimePickerDialog
import android.content.Context
import android.content.SharedPreferences
import androidx.appcompat.app.AlertDialog
import app.olauncher.data.Friction
import app.olauncher.data.FrictionSchedule
import app.olauncher.data.InactivityKind
import app.olauncher.data.PhoneInactivity
import java.util.Calendar
import java.util.Locale

internal class ScheduledAccess(private val context: Context, private val prefs: SharedPreferences) {
    private fun read() = FrictionSchedule(
        wakeStart = prefs.getInt("wakeStart", 300), wakeEnd = prefs.getInt("wakeEnd", 660),
        officeStart = prefs.getInt("officeStart", 540), officeEnd = prefs.getInt("officeEnd", 1020),
        eveningStart = prefs.getInt("eveningStart", 1200), officeEnabled = prefs.getBoolean("officeEnabled", false))

    fun current(): Friction {
        if (!prefs.getBoolean("frictionEnabled", false)) return Friction.NONE
        val now = Calendar.getInstance()
        val minute = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE)
        val schedule = read()
        val midnight = (now.clone() as Calendar).apply {
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }
        val wake = PhoneInactivity(context).events(midnight.timeInMillis, now.timeInMillis)?.firstOrNull {
            if (it.kind != InactivityKind.UNLOCKED) false else {
                val time = (now.clone() as Calendar).apply { timeInMillis = it.wallMillis }
                val unlockMinute = time.get(Calendar.HOUR_OF_DAY) * 60 + time.get(Calendar.MINUTE)
                unlockMinute in schedule.wakeStart until schedule.wakeEnd
            }
        }
        return schedule.at(minute, wake?.let { (now.timeInMillis - it.wallMillis) / 60_000 })
    }

    fun configure(show: (android.app.Dialog) -> Unit) {
        val schedule = read()
        val keys = listOf("wakeStart", "wakeEnd", "officeStart", "officeEnd", "eveningStart")
        val values = listOf(schedule.wakeStart, schedule.wakeEnd, schedule.officeStart, schedule.officeEnd, schedule.eveningStart)
        val names = listOf("Morning unlocks from", "Morning unlocks until", "Office starts", "Office ends", "Evening starts")
        val enabled = prefs.getBoolean("frictionEnabled", false)
        val labels = names.mapIndexed { i, name ->
            String.format(Locale.getDefault(), "%s · %02d:%02d", name, values[i] / 60, values[i] % 60)
        } + listOf(if(schedule.officeEnabled) "Disable office hours" else "Enable office hours",
            if(enabled) "Turn schedule off" else "Turn schedule on")
        val menu = AlertDialog.Builder(context).setTitle("Scheduled access")
            .setItems(labels.toTypedArray()) { _, i ->
                if (i >= keys.size) {
                    if (i == keys.size) prefs.edit().putBoolean("officeEnabled", !schedule.officeEnabled).apply()
                    else prefs.edit().putBoolean("frictionEnabled", !enabled).apply()
                    configure(show)
                } else {
                    val picker = TimePickerDialog(context, { _, hour, minutes ->
                        val m = hour * 60 + minutes
                        val valid = when(i) {
                            0 -> m < schedule.wakeEnd && m < schedule.eveningStart
                            1 -> m > schedule.wakeStart
                            2 -> m < schedule.officeEnd
                            3 -> m > schedule.officeStart
                            else -> m > schedule.wakeStart
                        }
                        if(valid) prefs.edit().putInt(keys[i], m).apply()
                        else android.widget.Toast.makeText(context,"Choose a start before the end.",android.widget.Toast.LENGTH_LONG).show()
                        configure(show)
                    }, values[i]/60, values[i]%60, true)
                    show(picker)
                }
            }.setNegativeButton(android.R.string.cancel,null).create()
        show(menu)
    }
}
