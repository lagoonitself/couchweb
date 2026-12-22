package com.freedooom.tv;

/** Same calls as android.util.Log; every line also goes into the {@link ActivityLog}. */
final class Log {
    static void i(String tag, String message) {
        android.util.Log.i(tag, message);
        ActivityLog.line("info", tag, message, null);
    }

    static void w(String tag, String message) { w(tag, message, null); }

    static void w(String tag, String message, Throwable error) {
        android.util.Log.w(tag, message, error);
        ActivityLog.line("warn", tag, message, error);
    }

    static void e(String tag, String message, Throwable error) {
        android.util.Log.e(tag, message, error);
        ActivityLog.line("error", tag, message, error);
    }
}
