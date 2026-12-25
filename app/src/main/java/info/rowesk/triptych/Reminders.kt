package info.rowesk.triptych

import android.Manifest.permission.POST_NOTIFICATIONS
import android.app.*
import android.content.*
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.os.Build
import android.provider.Settings
import android.text.format.DateFormat
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.content.edit
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Date

internal data class Reminder(val from: LocalDate, val through: LocalDate, val at: LocalDateTime,
                             val delivered: Boolean = false) {
    fun valid(now: LocalDateTime) = from <= through && at > now && at.hour in 8..20
    fun due(now: LocalDateTime) = !delivered && now >= at && now < at.plusHours(2) &&
        at.toLocalDate() == now.toLocalDate() && now.hour in 8..20
    fun millis() = at.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
}

private const val CHANNEL = "reminders"
private const val REMIND = "info.rowesk.triptych.REMIND"
private const val DISMISS = "info.rowesk.triptych.DISMISS"
private const val NOTICE = 37

private val Context.notifications get() = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
private val Context.alarms get() = getSystemService(Context.ALARM_SERVICE) as AlarmManager
private val Context.reminderPrefs get() = getSharedPreferences(CHANNEL, Context.MODE_PRIVATE)
private fun Context.broadcast(action: String): PendingIntent =
    PendingIntent.getBroadcast(this, 0, Intent(this, ReminderReceiver::class.java).setAction(action),
        PendingIntent.FLAG_IMMUTABLE)

private fun Context.canNotify() = notifications.areNotificationsEnabled() &&
    notifications.getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE &&
    (Build.VERSION.SDK_INT < 33 || checkSelfPermission(POST_NOTIFICATIONS) == PERMISSION_GRANTED)

internal object Reminders {
    private fun read(context: Context): Reminder? = with(context.reminderPrefs) {
        val at = getString("at", null) ?: return null
        runCatching {
            Reminder(LocalDate.ofEpochDay(getLong("from", 0)), LocalDate.ofEpochDay(getLong("through", 0)),
                LocalDateTime.parse(at), getBoolean("delivered", false))
        }.getOrNull()
    }

    fun cancel(context: Context) = with(context) {
        // Android 10 does not notify preference listeners on clear().
        reminderPrefs.edit { remove("at"); remove("from"); remove("through"); remove("delivered") }
        alarms.cancel(broadcast(REMIND))
        notifications.cancel(NOTICE)
    }

    // The alarm checks permissions only. It never queries MediaStore or opens a project.
    fun current(context: Context): Reminder? {
        val reminder = read(context) ?: return null
        if (suggestionsEnabled(context) && context.photoScope() != PhotoScope.NONE && context.canNotify() &&
            LocalDateTime.now() < reminder.at.plusDays(1)) return reminder
        cancel(context)
        return null
    }

    private fun arm(context: Context, reminder: Reminder) {
        // One inexact, non-waking alarm, replaced by any new request.
        context.alarms.set(AlarmManager.RTC, reminder.millis(), context.broadcast(REMIND))
    }

    fun schedule(context: Context, reminder: Reminder) = with(context) {
        require(reminder.valid(LocalDateTime.now()) && suggestionsEnabled(this) && photoScope() != PhotoScope.NONE)
        notifications.createNotificationChannel(NotificationChannel(CHANNEL, getString(R.string.reminder_channel),
            NotificationManager.IMPORTANCE_LOW))
        check(canNotify())
        arm(this, reminder)
        notifications.cancel(NOTICE)
        reminderPrefs.edit {
            putLong("from", reminder.from.toEpochDay())
            putLong("through", reminder.through.toEpochDay())
            putString("at", reminder.at.toString())
            putBoolean("delivered", false)
        }
    }

    fun receive(context: Context, action: String?): Unit = with(context) {
        val reminder = current(this) ?: return
        if (action == DISMISS) {
            if (reminder.delivered) cancel(this)
            return
        }
        if (reminder.delivered) return
        val now = LocalDateTime.now()
        when {
            reminder.valid(now) -> arm(this, reminder)
            !reminder.due(now) -> cancel(this)
            else -> {
                if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(POST_NOTIFICATIONS) != PERMISSION_GRANTED) {
                    cancel(this)
                    return
                }
                val launch = Intent.makeMainActivity(ComponentName(this, MainActivity::class.java))
                val open = PendingIntent.getActivity(this, 0, launch, PendingIntent.FLAG_IMMUTABLE)
                val note = Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.reminder)
                    .setContentTitle(applicationInfo.loadLabel(packageManager))
                    .setContentText(getString(R.string.reminder_notification))
                    .setVisibility(Notification.VISIBILITY_PRIVATE)
                    .setTimeoutAfter(java.time.Duration.ofDays(1).toMillis())
                    .setContentIntent(open).setDeleteIntent(broadcast(DISMISS)).setAutoCancel(true).build()
                notifications.notify(NOTICE, note)
                reminderPrefs.edit { putBoolean("delivered", true) }
            }
        }
    }
}

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        runCatching { Reminders.receive(context, intent.action) }.onFailure { Reminders.cancel(context) }
    }
}

@Composable private fun rememberReminder(): Reminder? {
    val context = LocalContext.current
    var reminder by remember(context) { mutableStateOf<Reminder?>(null) }
    DisposableEffect(context) {
        val prefs = context.reminderPrefs
        val lifecycle = (context as? LifecycleOwner)?.lifecycle
        fun refresh() { reminder = Reminders.current(context) }
        val changes = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> refresh() }
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) refresh() }
        prefs.registerOnSharedPreferenceChangeListener(changes)
        lifecycle?.addObserver(observer)
        refresh()
        onDispose {
            prefs.unregisterOnSharedPreferenceChangeListener(changes)
            lifecycle?.removeObserver(observer)
        }
    }
    return reminder
}

@Composable internal fun hasReminder() = rememberReminder() != null

@Composable private fun Details(reminder: Reminder) {
    val context = LocalContext.current
    val dates = dateRange(reminder.from, reminder.through)
    if (reminder.delivered) BodyCopy(stringResource(R.string.reminder_due, dates))
    else BodyCopy(stringResource(R.string.reminder_when, dates,
        DateFormat.getTimeFormat(context).format(Date(reminder.millis())), reminder.at.toLocalDate().displayDate()))
    Link(stringResource(if (reminder.delivered) R.string.reminder_dismiss else R.string.reminder_cancel)) {
        Reminders.cancel(context)
    }
}

@Composable internal fun ReminderSummary(t: Trip, help: Boolean = false) {
    val context = LocalContext.current
    val reminder = rememberReminder() ?: return
    if (!help && !reminder.delivered) return
    Details(reminder)
    if (help) return
    if (t.hasImport) {
        BodyCopy(stringResource(R.string.reminder_unfinished), true)
        return
    }
    Link(stringResource(R.string.reminder_review)) {
        Reminders.cancel(context)
        t.from = reminder.from
        t.through = reminder.through
        t.go(Step.DATES)
    }
}

@Composable internal fun ReminderControls(t: Trip) {
    val context = LocalContext.current
    if (!suggestionsEnabled(context)) return
    val reminder = rememberReminder()
    var calendar by rememberSaveable { mutableStateOf(false) }
    var day by rememberSaveable { mutableStateOf<String?>(null) }
    var pending by rememberSaveable { mutableStateOf<String?>(null) }
    var blocked by rememberSaveable { mutableStateOf(false) }
    fun schedule() {
        val time = pending?.let { LocalDateTime.parse(it) } ?: return
        pending = null
        if (!context.canNotify()) { blocked = true; return }
        runCatching { Reminders.schedule(context, Reminder(t.from, t.through, time)) }
            .onFailure { t.error = context.getString(R.string.reminder_error) }
    }
    val permission = rememberLauncherForActivityResult(RequestPermission()) { schedule() }
    reminder?.let { Details(it) }
    BodyCopy(stringResource(R.string.reminder_explain), true)
    Link(stringResource(if (reminder == null) R.string.reminder_choose else R.string.reminder_change)) {
        blocked = false
        calendar = true
    }
    if (blocked) {
        BodyCopy(stringResource(R.string.reminder_blocked))
        Link(stringResource(R.string.reminder_settings)) {
            runCatching { context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)) }
                .onFailure { t.error = context.getString(R.string.help_settings_error) }
        }
    }
    if (calendar) DisposableEffect(context) {
        val date = reminder?.at?.toLocalDate() ?: LocalDate.now()
        val dialog = DatePickerDialog(context, { _, y, m, d ->
            day = LocalDate.of(y, m + 1, d).toString()
        }, date.year, date.monthValue - 1, date.dayOfMonth)
        dialog.datePicker.minDate = System.currentTimeMillis()
        dialog.setOnDismissListener { calendar = false }
        dialog.show()
        onDispose { dialog.setOnDismissListener(null); dialog.dismiss() }
    }
    day?.let { date ->
        DisposableEffect(date, context) {
            val dialog = TimePickerDialog(context, { _, h, m ->
                val choice = LocalDate.parse(date).atTime(h, m)
                if (!Reminder(t.from, t.through, choice).valid(LocalDateTime.now()))
                    t.error = context.getString(R.string.reminder_invalid)
                else {
                    pending = choice.toString()
                    if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(POST_NOTIFICATIONS) != PERMISSION_GRANTED)
                        permission.launch(POST_NOTIFICATIONS)
                    else schedule()
                }
            }, reminder?.at?.hour ?: 18, reminder?.at?.minute ?: 0, DateFormat.is24HourFormat(context))
            dialog.setOnDismissListener { day = null }
            dialog.show()
            onDispose { dialog.setOnDismissListener(null); dialog.dismiss() }
        }
    }
}
