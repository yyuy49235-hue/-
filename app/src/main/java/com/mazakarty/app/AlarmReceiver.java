package com.mazakarty.app;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;

public class AlarmReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent intent) {
        String action = intent == null ? null : intent.getAction();
        if (action == null) return;

        if (Notifs.ACTION_TIMER_END.equals(action)) {
            SharedPreferences p = c.getSharedPreferences(Notifs.PREFS, Context.MODE_PRIVATE);
            String title = p.getString("end_title", "انتهى المؤقت");
            String text = p.getString("end_text", "");
            Notifs.clearTimerState(c);
            try {
                Intent s = new Intent(c, RingService.class)
                        .putExtra(RingService.EXTRA_TITLE, title)
                        .putExtra(RingService.EXTRA_TEXT, text);
                if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(s);
                else c.startService(s);
            } catch (Exception e) {
                Notifs.postFallback(c, title, text);
            }
        } else if (Notifs.ACTION_REMINDER.equals(action)) {
            SharedPreferences p = c.getSharedPreferences(Notifs.PREFS, Context.MODE_PRIVATE);
            if (p.getBoolean("rem_on", false)) Notifs.postReminder(c);
            Notifs.scheduleReminder(c);
        } else if (Notifs.ACTION_SLOT.equals(action)) {
            Notifs.postDueSlots(c);
            Notifs.scheduleNextSlot(c);
        } else {
            // boot, app update, clock or time-zone change: alarms were dropped or are now off by hours
            Notifs.scheduleReminder(c);
            Notifs.scheduleNextSlot(c);
            Notifs.restoreTimer(c);
        }
    }
}
