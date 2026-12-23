package com.gathin.tvhome;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Calendar;
import java.util.Locale;

/** Next prayer time from JAKIM e-Solat, cached so it keeps working without a connection. */
final class Solat {

    private static final String ZONE = "NGS02";
    private static final String ADDRESS =
            "https://www.e-solat.gov.my/index.php?r=esolatApi/takwimsolat&period=week&zone=" + ZONE;
    private static final String[] KEYS = {"fajr", "dhuhr", "asr", "maghrib", "isha"};
    private static final String[] NAMES = {"Subuh", "Zohor", "Asar", "Maghrib", "Isyak"};

    private static volatile boolean loading;
    private static long lastTry;

    private Solat() {
    }

    /** The line to show now; fetches in the background and runs onLoaded when new data arrives. */
    static String line(Context context, Runnable onLoaded) {
        SharedPreferences prefs = context.getSharedPreferences("solat", Context.MODE_PRIVATE);
        Calendar now = Calendar.getInstance();
        String json0 = prefs.getString("json", null);
        String text = next(json0, now);
        if (text != null) return text + hijri(json0, now);
        long time = System.currentTimeMillis();
        if (!loading && time - lastTry > 60_000) {
            lastTry = time;
            loading = true;
            new Thread(() -> {
                try {
                    String json = download();
                    if (next(json, Calendar.getInstance()) != null) {
                        prefs.edit().putString("json", json).apply();
                        onLoaded.run();
                    }
                } catch (Exception e) {
                    android.util.Log.w("TvHome.Solat", "fetch failed", e);
                } finally {
                    loading = false;
                }
            }).start();
        }
        return "Waktu solat: tiada data";
    }

    /** JAKIM's Hijri date for today, e.g. "  |  14 Rejab 1448H"; empty if it cannot be read. */
    private static String hijri(String json, Calendar now) {
        String[] months = {"Muharram", "Safar", "Rabiulawal", "Rabiulakhir", "Jamadilawal", "Jamadilakhir",
                "Rejab", "Syaaban", "Ramadan", "Syawal", "Zulkaedah", "Zulhijjah"};
        try {
            String[] part = find(new JSONObject(json).getJSONArray("prayerTime"), now)
                    .getString("hijri").split("-");
            return "  |  " + Integer.parseInt(part[2]) + " " + months[Integer.parseInt(part[1]) - 1]
                    + " " + part[0] + "H";
        } catch (Exception e) {
            return "";
        }
    }

    private static String next(String json, Calendar now) {
        if (json == null) return null;
        try {
            JSONArray days = new JSONObject(json).getJSONArray("prayerTime");
            JSONObject today = find(days, now);
            if (today == null) return null;
            int minutes = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE);
            for (int i = 0; i < KEYS.length; i++) {
                String at = today.getString(KEYS[i]);
                if (minutesOf(at) > minutes) return NAMES[i] + " " + format(at);
            }
            Calendar later = (Calendar) now.clone();
            later.add(Calendar.DAY_OF_MONTH, 1);
            JSONObject tomorrow = find(days, later);
            return NAMES[0] + " " + format((tomorrow != null ? tomorrow : today).getString(KEYS[0]));
        } catch (Exception e) {
            return null;
        }
    }

    /** Matches on month and year too, so an old cached week is never mistaken for this one. */
    private static JSONObject find(JSONArray days, Calendar day) throws Exception {
        String[] months = {"Jan", "Feb", "Ma", "Apr", "Ma|Me", "Jun", "Jul", "Aug|Og", "Sep", "Oct|Ok", "Nov", "Dec|Dis"};
        String pattern = String.format(Locale.US, "%02d-(%s)[a-z]*-%d",
                day.get(Calendar.DAY_OF_MONTH), months[day.get(Calendar.MONTH)], day.get(Calendar.YEAR));
        for (int i = 0; i < days.length(); i++) {
            JSONObject entry = days.getJSONObject(i);
            if (entry.getString("date").matches(pattern)) return entry;
        }
        return null;
    }

    private static int minutesOf(String time) {
        String[] part = time.split(":");
        return Integer.parseInt(part[0]) * 60 + Integer.parseInt(part[1]);
    }

    private static String format(String time) {
        int total = minutesOf(time);
        int hour = total / 60;
        return String.format(Locale.US, "%d:%02d %s",
                hour % 12 == 0 ? 12 : hour % 12, total % 60, hour < 12 ? "AM" : "PM");
    }

    private static String download() throws Exception {
        HttpURLConnection connection = (HttpURLConnection) new URL(ADDRESS).openConnection();
        connection.setConnectTimeout(15_000);
        connection.setReadTimeout(15_000);
        try (InputStream in = connection.getInputStream()) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            for (int n; (n = in.read(buffer)) > 0; ) out.write(buffer, 0, n);
            return out.toString("UTF-8");
        } finally {
            connection.disconnect();
        }
    }
}
