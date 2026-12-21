package com.mazakarty.app;

import java.util.Calendar;

/** Pure date math for the weekly timetable notifications (no Android classes, so it can be unit-tested on a plain JVM). */
final class SlotMath {
    private static final long STALE_MS = 30 * 60 * 1000L;

    private SlotMath() {}

    /** Start of a slot on the day {@code offset} days after {@code base}'s day, or -1 if the slot does not run on that weekday. */
    static long startOn(int weekday, int minuteOfDay, Calendar base, int offset) {
        Calendar d = (Calendar) base.clone();
        d.add(Calendar.DAY_OF_YEAR, offset);
        if (d.get(Calendar.DAY_OF_WEEK) - 1 != weekday) return -1;
        d.set(Calendar.HOUR_OF_DAY, minuteOfDay / 60);
        d.set(Calendar.MINUTE, minuteOfDay % 60);
        d.set(Calendar.SECOND, 0);
        d.set(Calendar.MILLISECOND, 0);
        return d.getTimeInMillis();
    }

    /** Earliest notification time (slot start minus lead) after {@code now}, or -1 when there is none. */
    static long nextTrigger(int[] weekdays, int[] minutes, long leadMs, long now) {
        Calendar base = Calendar.getInstance();
        base.setTimeInMillis(now);
        long best = -1;
        for (int i = 0; i < weekdays.length; i++) {
            for (int k = 0; k <= 8; k++) {
                long start = startOn(weekdays[i], minutes[i], base, k);
                if (start < 0) continue;
                long trig = start - leadMs;
                if (trig > now + 1000) {
                    if (best < 0 || trig < best) best = trig;
                    break;
                }
            }
        }
        return best;
    }

    /**
     * For each slot, the notification time that is due now (after {@code last}, at most 30 minutes old), or -1.
     * Looks one day back and forward so slots just after midnight and late alarms are handled.
     */
    static long[] due(int[] weekdays, int[] minutes, long leadMs, long now, long last) {
        Calendar base = Calendar.getInstance();
        base.setTimeInMillis(now);
        long[] out = new long[weekdays.length];
        for (int i = 0; i < out.length; i++) {
            out[i] = -1;
            for (int k = -1; k <= 1; k++) {
                long start = startOn(weekdays[i], minutes[i], base, k);
                if (start < 0) continue;
                long trig = start - leadMs;
                if (trig > last && trig <= now + 1000 && now - trig <= STALE_MS) { out[i] = trig; break; }
            }
        }
        return out;
    }
}
