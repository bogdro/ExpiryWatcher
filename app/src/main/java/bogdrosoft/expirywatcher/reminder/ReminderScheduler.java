/*
 * Copyright (C) 2026 Bogdan Drozdowski, bogdro (at) users . sourceforge . net
 * License: GNU General Public License, v3+
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <http://www.gnu.org/licenses/>.
 */

package bogdrosoft.expirywatcher.reminder;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

import androidx.work.WorkManager;

import java.time.ZonedDateTime;

import bogdrosoft.expirywatcher.util.Constants;
import bogdrosoft.expirywatcher.util.SharedPrefsHelper;

/**
 * Keeps a single alarm set for the next daily expiry check, handled by {@link ReminderReceiver}.
 * An alarm rather than a periodic WorkManager job, since the system may postpone the latter by
 * many hours while the device is idle.
 */
public final class ReminderScheduler {

    // The value of SharedPrefsHelper.getNextReminderAt() when no alarm was ever set.
    private static final long NEVER_SCHEDULED = 0;

    private ReminderScheduler() {
    }

    /**
     * Idempotent: safe to call on every app start. Also called when the system drops the alarm
     * (reboot, app update) or when the clock or time zone changes.
     *
     * If the previously set time has passed without the check having run (e.g. the device was
     * off, or the system is only just about to deliver the alarm), that time is kept instead of
     * moving on to the next day, which makes the alarm go off right away rather than get lost.
     */
    public static synchronized void schedule(Context context) {
        long now = System.currentTimeMillis();
        long scheduled = SharedPrefsHelper.getNextReminderAt(context);
        if (scheduled == NEVER_SCHEDULED) {
            // Versions up to 3.0.7 used a periodic WorkManager job, which survives an update.
            WorkManager.getInstance(context).cancelUniqueWork(Constants.WORK_NAME_EXPIRY_CHECK);
        }
        boolean overdue = scheduled != NEVER_SCHEDULED && scheduled <= now;
        setAlarm(context, overdue ? scheduled : nextReminderTime(context));
    }

    /**
     * Used when the user changes the reminder time in Settings: moves the alarm to the next
     * occurrence of the new time.
     */
    public static synchronized void reschedule(Context context) {
        setAlarm(context, nextReminderTime(context));
    }

    /**
     * Called when the alarm goes off: sets the one for the next day.
     *
     * @return whether the check should run now; {@code false} for a repeated delivery of an
     *         alarm that was already handled
     */
    static synchronized boolean onAlarm(Context context) {
        if (SharedPrefsHelper.getNextReminderAt(context) > System.currentTimeMillis()) {
            return false;
        }
        setAlarm(context, nextReminderTime(context));
        return true;
    }

    private static void setAlarm(Context context, long triggerAtMillis) {
        SharedPrefsHelper.setNextReminderAt(context, triggerAtMillis);
        Intent intent = new Intent(context, ReminderReceiver.class);
        intent.setAction(ReminderReceiver.ACTION_REMINDER);
        PendingIntent pendingIntent = PendingIntent.getBroadcast(
                context, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        AlarmManager alarmManager = context.getSystemService(AlarmManager.class);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            // At most about an hour late. Exact alarms need a special permission from here on,
            // which a daily summary doesn't justify.
            alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pendingIntent);
        } else {
            // Inexact alarms had no such limit in the older versions and could be many hours
            // late, but the exact ones didn't need any permission.
            alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pendingIntent);
        }
    }

    private static long nextReminderTime(Context context) {
        int hour = SharedPrefsHelper.getReminderHour(context);
        int minute = SharedPrefsHelper.getReminderMinute(context);
        ZonedDateTime now = ZonedDateTime.now();
        ZonedDateTime next = now.withHour(hour).withMinute(minute).withSecond(0).withNano(0);
        if (!next.isAfter(now)) {
            next = next.plusDays(1);
        }
        return next.toInstant().toEpochMilli();
    }
}
