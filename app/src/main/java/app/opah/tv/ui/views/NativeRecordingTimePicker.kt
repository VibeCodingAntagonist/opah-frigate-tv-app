package app.opah.tv.ui.views

import android.app.AlertDialog
import android.app.DatePickerDialog
import android.app.Dialog
import android.app.TimePickerDialog
import androidx.activity.ComponentActivity
import app.opah.tv.ui.historyMomentLabel
import app.opah.tv.ui.motionWallTimes
import java.util.Calendar
import java.util.TimeZone

internal fun chooseRecordingTime(
    activity: ComponentActivity,
    originalSeconds: Long,
    zone: TimeZone,
    show: (Dialog) -> Unit,
    onSkippedTime: () -> Unit,
    onTime: (Long) -> Unit,
    use24HourClock: Boolean = android.text.format.DateFormat.is24HourFormat(activity),
) {
    val initial = Calendar.getInstance(zone).apply { timeInMillis = originalSeconds * 1000 }
    val date = DatePickerDialog(activity, { _, year, month, day ->
        show(TimePickerDialog(activity, { _, hour, minute ->
            val times = motionWallTimes(year, month, day, hour, minute, zone)
            when (times.size) {
                0 -> onSkippedTime()
                1 -> onTime(times.single())
                else -> show(AlertDialog.Builder(activity).setTitle("Choose which occurrence")
                    .setItems(times.map { historyMomentLabel(it.toDouble(), zone) }.toTypedArray()) { _, index -> onTime(times[index]) }
                    .setNegativeButton("Cancel", null).create())
            }
        }, initial.get(Calendar.HOUR_OF_DAY), initial.get(Calendar.MINUTE), use24HourClock))
    }, initial.get(Calendar.YEAR), initial.get(Calendar.MONTH), initial.get(Calendar.DAY_OF_MONTH))
    show(date)
}
