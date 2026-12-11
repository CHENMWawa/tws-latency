// SPDX-License-Identifier: Apache-2.0
package org.twsaudio.latency;

import android.app.AppOpsManager;
import android.app.KeyguardManager;
import android.app.usage.UsageEvents;
import android.app.usage.UsageStatsManager;
import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.PowerManager;
import android.os.Process;
import android.os.UserHandle;
import android.provider.Settings;
import java.util.Arrays;

/** Narrow Bluetooth-process port: flags and foreground match, never the app list or device data. */
public final class DirectConfig extends ContentProvider {
    static final Uri URI = Uri.parse("content://" + Protocol.CONFIG_AUTHORITY);
    static final String BUSY = "scene_busy", OK = "ok";
    private static final String PENDING_BOOT = "direct_pending_boot";
    private static final Object LOCK = new Object();
    private static boolean sceneWriting;
    private long usageCursor;
    private String lastResumed, lastActivity;

    @Override public boolean onCreate() { return true; }
    @Override public Bundle call(String method, String arg, Bundle in) {
        Context c = getContext();
        int caller = Binder.getCallingUid();
        try {
            if (!UserHandle.getUserHandleForUid(caller).equals(UserHandle.getUserHandleForUid(0))
                    || !Process.myUserHandle().equals(UserHandle.getUserHandleForUid(0))
                    || caller != c.getPackageManager().getPackageUid(Protocol.BLUETOOTH, 0))
                throw new SecurityException("Bluetooth process required");
        } catch (android.content.pm.PackageManager.NameNotFoundException e) { throw new SecurityException("Bluetooth unavailable"); }
        long identity = Binder.clearCallingIdentity();
        try {
            Bundle result = new Bundle();
            SharedPreferences prefs = prefs(c);
            synchronized (LOCK) {
                boolean blocked = sceneWriting || SceneClient.hasJournal(c);
                switch (method) {
                    case "read":
                        int rules = prefs.getInt(Protocol.RULES, 0);
                        result.putInt(Protocol.RULES, rules);
                        result.putBoolean(Protocol.DIRECT_PAUSED, prefs.getBoolean(Protocol.DIRECT_PAUSED, false));
                        result.putBoolean(BUSY, blocked);
                        result.putBoolean(Protocol.MATCH, !blocked && !prefs.getBoolean(Protocol.DIRECT_PAUSED, false) && (rules & DirectPolicy.APPS) != 0
                                && matches(c, prefs.getString(Protocol.TARGETS, "")));
                        break;
                    case "claim":
                        if (!blocked && canClaim(c, prefs, arg))
                            result.putBoolean(OK, prefs.edit().putInt(PENDING_BOOT, bootCount(c)).commit());
                        break;
                    case "release":
                        if (prefs.contains(PENDING_BOOT)) prefs.edit().remove(PENDING_BOOT).apply();
                        break;
                    case "resume":
                    case "pause": result.putBoolean(OK, prefs.edit().putBoolean(Protocol.DIRECT_PAUSED, "pause".equals(method)).commit()); break;
                    default: throw new IllegalArgumentException("Unknown request");
                }
            }
            return result;
        } finally { Binder.restoreCallingIdentity(identity); }
    }
    private boolean canClaim(Context c, SharedPreferences prefs, String reason) {
        if ("manual".equals(reason)) return true;
        if (prefs.getBoolean(Protocol.DIRECT_PAUSED, false)) return false;
        int rules = prefs.getInt(Protocol.RULES, 0);
        return "repair".equals(reason) ? (rules & (DirectPolicy.REPAIR | DirectPolicy.ALWAYS)) != 0
                : "auto".equals(reason) && ((rules & (DirectPolicy.ALWAYS | DirectPolicy.CONNECT)) != 0
                        || ((rules & DirectPolicy.APPS) != 0 && matches(c, prefs.getString(Protocol.TARGETS, ""))));
    }
    static void saveRules(Context c, int rules, String packages, boolean paused) {
        synchronized (LOCK) {
            prefs(c).edit().putInt(Protocol.RULES, rules).putString(Protocol.TARGETS, packages)
                    .putBoolean(Protocol.DIRECT_PAUSED, paused).apply();
        }
    }
    private boolean matches(Context c, String targets) {
        if (targets.isEmpty() || !usageAllowed(c)) { usageCursor = 0; lastResumed = lastActivity = null; return false; }
        if (!c.getSystemService(PowerManager.class).isInteractive()
                || c.getSystemService(KeyguardManager.class).isKeyguardLocked()) return false;
        long now = System.currentTimeMillis();
        if (usageCursor == 0 || usageCursor > now || now - usageCursor > 86_400_000) {
            usageCursor = now - 86_400_000;
            lastResumed = lastActivity = null;
        }
        UsageEvents events = c.getSystemService(UsageStatsManager.class).queryEvents(usageCursor, now);
        if (events == null) return false;
        UsageEvents.Event event = new UsageEvents.Event();
        while (events.hasNextEvent() && events.getNextEvent(event)) {
            int type = event.getEventType();
            if (type == UsageEvents.Event.ACTIVITY_RESUMED) {
                lastResumed = event.getPackageName();
                lastActivity = event.getClassName();
            } else if ((type == UsageEvents.Event.ACTIVITY_PAUSED || type == UsageEvents.Event.ACTIVITY_STOPPED)
                    && lastResumed != null && lastResumed.equals(event.getPackageName())
                    && java.util.Objects.equals(lastActivity, event.getClassName())) lastResumed = lastActivity = null;
            else if (type == UsageEvents.Event.DEVICE_SHUTDOWN || type == UsageEvents.Event.DEVICE_STARTUP)
                lastResumed = lastActivity = null;
        }
        // Overlap slightly to include events that were still being delivered at the last query.
        usageCursor = Math.max(usageCursor, now - 1_000);
        return lastResumed != null && Arrays.asList(targets.split("\n")).contains(lastResumed);
    }
    static boolean usageAllowed(Context c) {
        return c.getSystemService(AppOpsManager.class).unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(), c.getPackageName()) == AppOpsManager.MODE_ALLOWED;
    }
    static boolean beginScene(Context c, boolean opening) {
        synchronized (LOCK) {
            if (sceneWriting || (opening && blocksScene(c))) return false;
            sceneWriting = true;
            return true;
        }
    }
    static void endScene() { synchronized (LOCK) { sceneWriting = false; } }
    static boolean blocksScene(Context c) {
        SharedPreferences prefs = prefs(c);
        if (!prefs.getBoolean(Protocol.DIRECT_PAUSED, false)
                && (prefs.getInt(Protocol.RULES, 0) & (DirectPolicy.ALWAYS | DirectPolicy.APPS | DirectPolicy.CONNECT)) != 0) return true;
        int before = prefs.getInt(PENDING_BOOT, -1), now = bootCount(c);
        return prefs.contains(PENDING_BOOT) && (before < 0 || now < 0 || before == now);
    }
    private static int bootCount(Context c) {
        try { return Settings.Global.getInt(c.getContentResolver(), Settings.Global.BOOT_COUNT, -1); }
        catch (RuntimeException e) { return -1; }
    }
    private static SharedPreferences prefs(Context c) { return c.getSharedPreferences(BackendCoordinator.PREFS, Context.MODE_PRIVATE); }
    @Override public Cursor query(Uri uri, String[] columns, String selection, String[] args, String order) { return null; }
    @Override public String getType(Uri uri) { return null; }
    @Override public Uri insert(Uri uri, ContentValues values) { throw new UnsupportedOperationException(); }
    @Override public int delete(Uri uri, String selection, String[] args) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri uri, ContentValues values, String selection, String[] args) { throw new UnsupportedOperationException(); }
}
