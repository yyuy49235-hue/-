package com.mazakarty.app;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.drawable.Icon;
import android.media.AudioAttributes;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Build;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Calendar;
import java.util.Iterator;
import java.util.Locale;

/** Channels, notifications and alarm scheduling shared by the activity, receiver and service. */
final class Notifs {
    static final String PREFS = "mz_prefs";
    static final String ACTION_TIMER_END = "com.mazakarty.app.TIMER_END";
    static final String ACTION_REMINDER = "com.mazakarty.app.REMINDER";
    static final String ACTION_SLOT = "com.mazakarty.app.SLOT";

    static final int ID_TIMER = 1;
    static final int ID_RING = 2;
    static final int ID_REMIND = 3;
    static final int ID_SLOT = 4;

    private static final String CH_TIMER = "timer";
    private static final String CH_RING = "ring";
    private static final String CH_DONE = "done";
    private static final String CH_FALLBACK = "fallback";
    private static final String CH_REMIND = "reminder";
    private static final String CH_SLOT = "slots";

    private static final int RC_TIMER = 10;
    private static final int RC_REMIND = 20;
    private static final int RC_OPEN = 30;
    private static final int RC_STOP = 40;
    private static final int RC_SLOT = 50;

    private Notifs() {}

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static NotificationManager nm(Context c) {
        return (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
    }

    // ---------------------------------------------------------------- channels

    static void ensureChannels(Context c) {
        if (Build.VERSION.SDK_INT < 26) return;
        NotificationManager nm = nm(c);

        NotificationChannel timer = new NotificationChannel(CH_TIMER, "المؤقت", NotificationManager.IMPORTANCE_LOW);
        timer.setDescription("عدّاد تنازلي لجلسة المذاكرة");
        timer.setShowBadge(false);
        nm.createNotificationChannel(timer);

        NotificationChannel ring = new NotificationChannel(CH_RING, "انتهاء المؤقت", NotificationManager.IMPORTANCE_HIGH);
        ring.setSound(null, null);
        ring.enableVibration(false);
        nm.createNotificationChannel(ring);

        NotificationChannel done = new NotificationChannel(CH_DONE, "المؤقت انتهى", NotificationManager.IMPORTANCE_DEFAULT);
        done.setSound(null, null);
        done.enableVibration(false);
        nm.createNotificationChannel(done);

        NotificationChannel fb = new NotificationChannel(CH_FALLBACK, "انتهاء المؤقت (نغمة النظام)", NotificationManager.IMPORTANCE_HIGH);
        fb.setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM),
                new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build());
        fb.enableVibration(true);
        nm.createNotificationChannel(fb);

        NotificationChannel rem = new NotificationChannel(CH_REMIND, "تذكير المذاكرة", NotificationManager.IMPORTANCE_DEFAULT);
        nm.createNotificationChannel(rem);

        NotificationChannel slot = new NotificationChannel(CH_SLOT, "تنبيه الحصص", NotificationManager.IMPORTANCE_DEFAULT);
        nm.createNotificationChannel(slot);
    }

    private static Notification.Builder nb(Context c, String channel) {
        ensureChannels(c);
        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(c, channel)
                : new Notification.Builder(c);
        return b.setSmallIcon(R.drawable.ic_stat);
    }

    static PendingIntent openApp(Context c) {
        Intent i = new Intent(c, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        return PendingIntent.getActivity(c, RC_OPEN, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    static PendingIntent stopRingIntent(Context c) {
        Intent i = new Intent(c, RingService.class)
                .setAction(RingService.ACTION_STOP)
                .putExtra(RingService.EXTRA_DISMISS, true);
        return PendingIntent.getService(c, RC_STOP, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    // ---------------------------------------------------------------- alarms

    private static void setExact(Context c, long at, PendingIntent pi, boolean alarmClock) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        try {
            boolean can = Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms();
            if (can) {
                if (alarmClock) {
                    am.setAlarmClock(new AlarmManager.AlarmClockInfo(at, openApp(c)), pi);
                } else {
                    am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
                }
                return;
            }
        } catch (SecurityException ignored) {
            // fall through to the inexact alarm
        }
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
    }

    private static PendingIntent timerPi(Context c) {
        Intent i = new Intent(c, AlarmReceiver.class).setAction(ACTION_TIMER_END);
        return PendingIntent.getBroadcast(c, RC_TIMER, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private static PendingIntent reminderPi(Context c) {
        Intent i = new Intent(c, AlarmReceiver.class).setAction(ACTION_REMINDER);
        return PendingIntent.getBroadcast(c, RC_REMIND, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    // ---------------------------------------------------------------- timer

    static void startTimer(Context c, long endAt, String title, String endTitle, String endText) {
        prefs(c).edit()
                .putLong("timer_end", endAt)
                .putString("timer_title", title)
                .putString("end_title", endTitle)
                .putString("end_text", endText)
                .apply();
        setExact(c, endAt, timerPi(c), true);
        postTimerNotification(c, endAt, title);
    }

    /** Re-creates the alarm and the countdown notification from saved state (boot, permission result). */
    static void restoreTimer(Context c) {
        SharedPreferences p = prefs(c);
        long end = p.getLong("timer_end", 0);
        if (end > System.currentTimeMillis() + 500) {
            setExact(c, end, timerPi(c), true);
            postTimerNotification(c, end, p.getString("timer_title", "مؤقت المذاكرة"));
        } else if (end > 0) {
            clearTimerState(c);
        }
    }

    static void cancelTimer(Context c) {
        ((AlarmManager) c.getSystemService(Context.ALARM_SERVICE)).cancel(timerPi(c));
        clearTimerState(c);
    }

    /** Forget the saved timer and remove its countdown notification (the alarm already fired or was cancelled). */
    static void clearTimerState(Context c) {
        prefs(c).edit().remove("timer_end").remove("timer_title").apply();
        nm(c).cancel(ID_TIMER);
    }

    private static void postTimerNotification(Context c, long endAt, String title) {
        Notification.Builder b = nb(c, CH_TIMER)
                .setContentTitle(title)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setShowWhen(true)
                .setWhen(endAt)
                .setCategory(Notification.CATEGORY_PROGRESS)
                .setContentIntent(openApp(c));
        if (Build.VERSION.SDK_INT >= 24) {
            b.setUsesChronometer(true).setChronometerCountDown(true).setContentText("متبقي حتى نهاية الجلسة");
        } else {
            b.setContentText("المؤقت شغال");
        }
        nm(c).notify(ID_TIMER, b.build());
    }

    // ---------------------------------------------------------------- ringing

    static Notification ringNotification(Context c, String title, String text) {
        Notification.Action stop = new Notification.Action.Builder(
                Icon.createWithResource(c, R.drawable.ic_stat), "إيقاف", stopRingIntent(c)).build();
        Notification.Builder b = nb(c, CH_RING)
                .setContentTitle(title)
                .setContentText(text)
                .setCategory(Notification.CATEGORY_ALARM)
                .setOngoing(true)
                .setContentIntent(openApp(c))
                .addAction(stop);
        if (Build.VERSION.SDK_INT < 26) b.setPriority(Notification.PRIORITY_HIGH);
        return b.build();
    }

    static Notification doneNotification(Context c, String title, String text) {
        return nb(c, CH_DONE)
                .setContentTitle(title)
                .setContentText(text)
                .setAutoCancel(true)
                .setContentIntent(openApp(c))
                .build();
    }

    /** Used only if the ringing service cannot start: the channel plays the system alarm tone. */
    static void postFallback(Context c, String title, String text) {
        Notification.Builder b = nb(c, CH_FALLBACK)
                .setContentTitle(title)
                .setContentText(text)
                .setCategory(Notification.CATEGORY_ALARM)
                .setAutoCancel(true)
                .setContentIntent(openApp(c));
        if (Build.VERSION.SDK_INT < 26) {
            Uri tone = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM);
            b.setSound(tone).setDefaults(Notification.DEFAULT_VIBRATE).setPriority(Notification.PRIORITY_HIGH);
        }
        nm(c).notify(ID_RING, b.build());
    }

    // ---------------------------------------------------------------- daily reminder

    static void setReminder(Context c, boolean on, int hour, int minute) {
        prefs(c).edit().putBoolean("rem_on", on).putInt("rem_h", hour).putInt("rem_m", minute).apply();
        if (on) {
            scheduleReminder(c);
        } else {
            ((AlarmManager) c.getSystemService(Context.ALARM_SERVICE)).cancel(reminderPi(c));
        }
    }

    static void scheduleReminder(Context c) {
        SharedPreferences p = prefs(c);
        if (!p.getBoolean("rem_on", false)) return;
        Calendar cal = Calendar.getInstance();
        cal.set(Calendar.HOUR_OF_DAY, p.getInt("rem_h", 18));
        cal.set(Calendar.MINUTE, p.getInt("rem_m", 0));
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);
        if (cal.getTimeInMillis() <= System.currentTimeMillis() + 1000) cal.add(Calendar.DAY_OF_YEAR, 1);
        setExact(c, cal.getTimeInMillis(), reminderPi(c), false);
    }

    static void postReminder(Context c) {
        String text = "جه ميعاد المذاكرة، ابدأ جلستك دلوقتي";
        String exam = nextExamLine(c);
        String cards = cardsLine(c);
        if (exam != null || cards != null) {
            StringBuilder sb = new StringBuilder();
            if (exam != null) sb.append(exam);
            if (cards != null) {
                if (sb.length() > 0) sb.append(" · ");
                sb.append(cards);
            }
            text = sb.append(" — ابدأ جلستك دلوقتي").toString();
        }
        Notification n = nb(c, CH_REMIND)
                .setContentTitle("مذاكرتي")
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setAutoCancel(true)
                .setContentIntent(openApp(c))
                .build();
        nm(c).notify(ID_REMIND, n);
    }

    // ---------------------------------------------------------------- exams

    /** The page sends the upcoming exams as JSON: [{"s":"العربي","t":"منتصف الفصل","d":"2027-01-05"}]. */
    static void setExams(Context c, String json) {
        prefs(c).edit().putString("exams", json == null ? "[]" : json).apply();
    }

    /** One line about the closest exam within a week, computed when the reminder fires so it is never stale. */
    private static String nextExamLine(Context c) {
        try {
            JSONArray arr = new JSONArray(prefs(c).getString("exams", "[]"));
            Calendar today = Calendar.getInstance();
            today.set(Calendar.HOUR_OF_DAY, 12);
            today.set(Calendar.MINUTE, 0);
            today.set(Calendar.SECOND, 0);
            today.set(Calendar.MILLISECOND, 0);
            int best = Integer.MAX_VALUE;
            String name = null;
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                String[] p = o.getString("d").split("-");
                Calendar e = Calendar.getInstance();
                e.set(Integer.parseInt(p[0]), Integer.parseInt(p[1]) - 1, Integer.parseInt(p[2]), 12, 0, 0);
                e.set(Calendar.MILLISECOND, 0);
                int days = (int) Math.round((e.getTimeInMillis() - today.getTimeInMillis()) / 86400000.0);
                if (days >= 0 && days <= 7 && days < best) {
                    best = days;
                    String title = o.optString("t", "");
                    name = o.optString("s", "") + (title.isEmpty() ? "" : " (" + title + ")");
                }
            }
            if (name == null) return null;
            if (best == 0) return "امتحان " + name + " النهارده، بالتوفيق";
            if (best == 1) return "امتحان " + name + " بكره";
            if (best == 2) return "باقي يومين على امتحان " + name;
            return "باقي " + best + " أيام على امتحان " + name;
        } catch (Exception e) {
            return null;
        }
    }

    // ---------------------------------------------------------------- flashcards due

    /** The page sends {"2026-12-21": 3, ...}: how many cards fall due on each date. */
    static void setCards(Context c, String json) {
        prefs(c).edit().putString("cards", json == null ? "{}" : json).apply();
    }

    private static String todayKey() {
        Calendar c = Calendar.getInstance();
        return String.format(Locale.US, "%04d-%02d-%02d", c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH));
    }

    private static String cardsLine(Context c) {
        try {
            JSONObject m = new JSONObject(prefs(c).getString("cards", "{}"));
            String today = todayKey();
            int total = 0;
            Iterator<String> it = m.keys();
            while (it.hasNext()) {
                String k = it.next();
                if (k.compareTo(today) <= 0) total += m.optInt(k, 0);
            }
            return total > 0 ? total + " بطاقة للمراجعة" : null;
        } catch (Exception e) {
            return null;
        }
    }

    // ---------------------------------------------------------------- weekly timetable

    /** The page sends [{"d":0-6 (Sunday=0),"t":minuteOfDay,"s":"subject","u":durationMinutes}]. */
    static void setTimetable(Context c, String json, int leadMinutes, boolean on) {
        prefs(c).edit()
                .putString("slots", json == null ? "[]" : json)
                .putInt("slot_lead", leadMinutes)
                .putBoolean("slot_on", on)
                .apply();
        ((AlarmManager) c.getSystemService(Context.ALARM_SERVICE)).cancel(slotPi(c));
        if (on) scheduleNextSlot(c);
    }

    private static PendingIntent slotPi(Context c) {
        Intent i = new Intent(c, AlarmReceiver.class).setAction(ACTION_SLOT);
        return PendingIntent.getBroadcast(c, RC_SLOT, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private static int[][] slotArrays(JSONArray arr) throws org.json.JSONException {
        int[] days = new int[arr.length()];
        int[] mins = new int[arr.length()];
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.getJSONObject(i);
            days[i] = o.getInt("d");
            mins[i] = o.getInt("t");
        }
        return new int[][]{days, mins};
    }

    static void scheduleNextSlot(Context c) {
        SharedPreferences p = prefs(c);
        if (!p.getBoolean("slot_on", false)) return;
        try {
            int[][] a = slotArrays(new JSONArray(p.getString("slots", "[]")));
            long trig = SlotMath.nextTrigger(a[0], a[1], p.getInt("slot_lead", 10) * 60000L, System.currentTimeMillis());
            if (trig > 0) setExact(c, trig, slotPi(c), false);
        } catch (Exception ignored) {
            // bad data: nothing to schedule
        }
    }

    private static String leadText(int lead) {
        return lead + (lead <= 10 ? " دقايق" : " دقيقة");
    }

    /** Posts one notification for the slot(s) whose warning time has just arrived. */
    static void postDueSlots(Context c) {
        SharedPreferences p = prefs(c);
        if (!p.getBoolean("slot_on", false)) return;
        try {
            JSONArray arr = new JSONArray(p.getString("slots", "[]"));
            int[][] a = slotArrays(arr);
            int lead = p.getInt("slot_lead", 10);
            long[] due = SlotMath.due(a[0], a[1], lead * 60000L, System.currentTimeMillis(), p.getLong("slot_last", 0));
            StringBuilder names = new StringBuilder();
            int count = 0;
            long max = 0;
            int minutes = 0;
            for (int i = 0; i < due.length; i++) {
                if (due[i] < 0) continue;
                JSONObject o = arr.getJSONObject(i);
                if (count > 0) names.append("، ");
                names.append(o.optString("s", ""));
                minutes = o.optInt("u", 0);
                max = Math.max(max, due[i]);
                count++;
            }
            if (count == 0) return;
            String text = (count == 1 ? "حصة " : "حصص ") + names + " بعد " + leadText(lead)
                    + (count == 1 && minutes > 0 ? " (" + minutes + " د)" : "");
            Notification n = nb(c, CH_SLOT)
                    .setContentTitle("مذاكرتي")
                    .setContentText(text)
                    .setAutoCancel(true)
                    .setContentIntent(openApp(c))
                    .build();
            nm(c).notify(ID_SLOT, n);
            p.edit().putLong("slot_last", max).apply();
        } catch (Exception ignored) {
            // bad data: skip this round
        }
    }
}
