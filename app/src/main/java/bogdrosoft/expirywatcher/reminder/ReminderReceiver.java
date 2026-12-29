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

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

import bogdrosoft.expirywatcher.data.AppDatabase;

/**
 * Runs the daily expiry check when the alarm set by {@link ReminderScheduler} goes off, and sets
 * the alarm again after the system events listed in the manifest (reboot, app update, clock or
 * time zone change).
 */
public class ReminderReceiver extends BroadcastReceiver {

    static final String ACTION_REMINDER = "bogdrosoft.expirywatcher.action.REMINDER";

    private static final String TAG = "ReminderReceiver";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (!ACTION_REMINDER.equals(intent.getAction())) {
            ReminderScheduler.schedule(context);
            return;
        }
        if (!ReminderScheduler.onAlarm(context)) {
            return;
        }
        // Run directly rather than handed over to WorkManager, which could postpone it again.
        // goAsync() keeps the process alive until finish(), as the database can't be read here
        // on the main thread.
        Context appContext = context.getApplicationContext();
        PendingResult pendingResult = goAsync();
        AppDatabase.databaseWriteExecutor.execute(() -> {
            try {
                ExpiryChecker.check(appContext);
            } catch (RuntimeException e) {
                Log.e(TAG, "Expiry check failed", e);
            } finally {
                pendingResult.finish();
            }
        });
    }
}
