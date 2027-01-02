// SPDX-License-Identifier: Apache-2.0
package org.twsaudio.latency;

import android.app.Application;
import android.app.BroadcastOptions;
import android.bluetooth.BluetoothA2dp;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothProfile;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.database.ContentObserver;
import android.os.Build;
import android.os.Bundle;
import android.os.Process;
import android.os.SystemClock;
import android.os.UserHandle;
import android.os.UserManager;
import android.provider.Settings;
import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage.LoadPackageParam;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/** Legacy Xposed entry: all codec writes stay in the Bluetooth process on one worker. */
public final class BluetoothHook implements IXposedHookLoadPackage {
    private static final String MANAGER = "com.android.bluetooth.vivo.GameModeManager";
    private static final String SBC = "com.android.bluetooth.vivo.SbcLowLatancy";
    private static final String A2DP = "com.android.bluetooth.a2dp.A2dpService";
    private final ScheduledThreadPoolExecutor worker = new ScheduledThreadPoolExecutor(1);
    private final DirectPolicy policy = new DirectPolicy();
    private Context context;
    private Class<?> manager, a2dp, properties;
    private BluetoothDevice lastRoute, ownedRoute;
    private boolean closing, confirmed, repaired, registered, probeAgain;
    // A Bluetooth restart may have left a persisted claim without an owned route.
    private boolean releasePending = true;
    private int baselineCodec;
    private long deadline, stableSince, lostSince, flagPendingSince;
    private ScheduledFuture<?> scheduled;
    private BackendState.Snapshot lastPublished;

    @Override public void handleLoadPackage(LoadPackageParam p) {
        if (!Protocol.BLUETOOTH.equals(p.packageName) || !Protocol.BLUETOOTH.equals(p.processName)
                || Build.VERSION.SDK_INT < Protocol.DIRECT_MIN_API) return;
        try {
            XposedHelpers.findAndHookMethod(Application.class, "attach", Context.class, new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam param) {
                    Context c = (Context) param.args[0];
                    if (!Protocol.BLUETOOTH.equals(c.getPackageName()) || registered) return;
                    context = c;
                    // Keep serial execution, but let the worker exit when there is no next check.
                    worker.setKeepAliveTime(10, TimeUnit.SECONDS);
                    worker.allowCoreThreadTimeOut(true);
                    try {
                        c.registerReceiver(new BroadcastReceiver() {
                            @Override public void onReceive(Context ignored, Intent i) { receive(this, i); }
                        }, new IntentFilter(Protocol.ACTION), Protocol.SIGNATURE_PERMISSION, null, Context.RECEIVER_EXPORTED);
                        IntentFilter events = new IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED);
                        events.addAction(BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED);
                        events.addAction(Protocol.ACTIVE_ROUTE);
                        events.addAction(Protocol.CODEC_CHANGED);
                        BroadcastReceiver refresh = new BroadcastReceiver() {
                            @Override public void onReceive(Context ignored, Intent i) { worker.execute(BluetoothHook.this::update); }
                        };
                        c.registerReceiver(refresh, events, "android.permission.BLUETOOTH_PRIVILEGED", null, Context.RECEIVER_EXPORTED);
                        c.registerReceiver(refresh, new IntentFilter(Intent.ACTION_USER_UNLOCKED), Context.RECEIVER_NOT_EXPORTED);
                        ContentObserver game = new ContentObserver(null) {
                            @Override public void onChange(boolean selfChange) { worker.execute(BluetoothHook.this::update); }
                        };
                        c.getContentResolver().registerContentObserver(Settings.System.getUriFor(Protocol.GAME), false, game);
                        c.getContentResolver().registerContentObserver(Settings.System.getUriFor(Protocol.MODE), false, game);
                        c.getContentResolver().registerContentObserver(Settings.Secure.getUriFor(Protocol.MODE), false, game);
                        registered = true;
                        worker.execute(() -> {
                            try {
                                Class<?> m = Class.forName(MANAGER, false, p.classLoader);
                                Class<?> s = Class.forName(SBC, false, p.classLoader);
                                Class<?> a = Class.forName(A2DP, false, p.classLoader);
                                m.getDeclaredField("mSbcLL");
                                m.getDeclaredMethod("getInstance");
                                a.getDeclaredMethod("getA2dpService");
                                s.getDeclaredMethod("getIntoCodecChange", BluetoothDevice.class);
                                s.getDeclaredMethod("getOutCodecChange", BluetoothDevice.class);
                                properties = XposedHelpers.findClass("android.os.SystemProperties", null);
                                manager = m; a2dp = a;
                            } catch (Throwable ignored) { /* report incompatible on request */ }
                            update();
                        });
                    } catch (RuntimeException ex) { XposedBridge.log("TwsLatency: receiver unavailable"); }
                }
            });
        } catch (Throwable t) { XposedBridge.log("TwsLatency: firmware signature mismatch"); }
    }

    private void receive(BroadcastReceiver receiver, Intent i) {
        int uid = receiver.getSentFromUid();
        if (!Protocol.ACTION.equals(i.getAction()) || !receiver.isOrderedBroadcast()
                || !Protocol.APP.equals(receiver.getSentFromPackage()) || uid < Process.FIRST_APPLICATION_UID
                || !UserHandle.getUserHandleForUid(uid).equals(UserHandle.getUserHandleForUid(0))) return;
        int verb; long sent;
        try {
            verb = i.getIntExtra(Protocol.TOKEN, -1);
            sent = i.getLongExtra("elapsed", -1);
        } catch (RuntimeException malformed) { return; }
        if (verb < Protocol.STATUS || verb > Protocol.CONFIG) return;
        BroadcastReceiver.PendingResult result = receiver.goAsync();
        worker.execute(() -> {
            try {
                long age = SystemClock.elapsedRealtime() - sent;
                BackendState.Snapshot reply = sent < 0 || age < 0 || age > 5000 ? snap(BackendState.FAILED, "请求已过期")
                        : verb == Protocol.CONFIG ? reconcile(true) : request(verb, sent);
                Bundle state = new Bundle();
                state.putString(Protocol.RESULT_STATE, reply.state.name());
                state.putInt(Protocol.RESULT_ACTION, reply.action);
                result.setResult(Protocol.REPLY, reply.detail, state);
            } catch (Throwable t) {
                Bundle state = new Bundle();
                state.putString(Protocol.RESULT_STATE, BackendState.FAILED.name());
                state.putInt(Protocol.RESULT_ACTION, ownedRoute == null ? -1 : Protocol.OFF);
                result.setResult(Protocol.REPLY, "蓝牙接口未返回结果", state);
            } finally { result.finish(); schedule(); }
        });
    }

    private void update() {
        BackendState.Snapshot state;
        try { state = reconcile(false); }
        catch (Throwable t) {
            probeAgain = ownedRoute != null && DirectPolicy.inFlight(confirmed, SystemClock.elapsedRealtime(), deadline);
            state = new BackendState.Snapshot(BackendState.FAILED, "蓝牙接口未返回结果", ownedRoute == null ? -1 : Protocol.OFF);
        }
        if (lastPublished == null || state.state != lastPublished.state || state.action != lastPublished.action
                || !java.util.Objects.equals(state.detail, lastPublished.detail)) {
            lastPublished = state;
            BroadcastOptions options = BroadcastOptions.makeBasic();
            options.setShareIdentityEnabled(true);
            try { context.sendBroadcast(new Intent(Protocol.CHANGED).setPackage(Protocol.APP), null, options.toBundle()); }
            catch (RuntimeException ignored) { }
        }
        schedule();
    }
    private void schedule() {
        if (scheduled != null) scheduled.cancel(false);
        if (probeAgain) {
            scheduled = worker.schedule(this::update, 500, TimeUnit.MILLISECONDS);
        } else if (policy.needsPolling(lastRoute != null, ownedRoute != null)) {
            scheduled = worker.schedule(this::update, 3, TimeUnit.SECONDS);
        }
    }

    private Bundle config(String method, String arg) {
        try { return context.getContentResolver().call(DirectConfig.URI, method, arg, null); }
        catch (RuntimeException e) { return null; }
    }
    private boolean configOk(String method, String arg) {
        Bundle answer = config(method, arg);
        return answer != null && answer.getBoolean(DirectConfig.OK);
    }

    private BackendState.Snapshot request(int verb, long sent) {
        if (manager == null || !unlocked()) return unavailable();
        if (verb == Protocol.OFF) {
            if (!configOk("pause", null)) return new BackendState.Snapshot(BackendState.FAILED, "未能保存暂停状态", Protocol.OFF);
            policy.pause(true);
        }
        Route seen = inspect();
        if (verb == Protocol.STATUS) return state(seen);
        if (verb == Protocol.OFF && ownedRoute == null) return state(seen);
        if (!ready(seen)) return state(seen);
        if (verb == Protocol.ON && (ownedRoute != null || seen.bitpool)) return state(seen);
        if (seen.pending || (ownedRoute != null && DirectPolicy.inFlight(confirmed, SystemClock.elapsedRealtime(), deadline)))
            return state(seen);
        // A lost vendor flag with the baseline codec already back needs no second codec write.
        if (verb == Protocol.OFF && !seen.bitpool && seen.codec == baselineCodec) {
            release();
            return state(seen);
        }
        return change(seen, verb, sent, true);
    }
    private boolean unlocked() { return context.getSystemService(UserManager.class).isUserUnlocked(); }
    private BackendState.Snapshot unavailable() {
        return manager == null ? snap(BackendState.INCOMPATIBLE, "未识别到 vivo 蓝牙接口")
                : snap(BackendState.BLOCKED, "请先解锁主用户");
    }
    private BackendState.Snapshot reconcile(boolean configRequest) {
        if (manager == null || !unlocked()) return unavailable();
        Route seen = inspect();
        if (!configRequest && seen.route == null && ownedRoute == null) return state(seen);
        Bundle settings = config("read", null);
        long now = SystemClock.elapsedRealtime();
        if (settings == null) {
            policy.expire(now);
            return configRequest ? snap(BackendState.FAILED, "蓝牙进程未能读取自动化设置") : state(seen);
        }
        policy.configure(settings.getInt(Protocol.RULES));
        policy.pause(settings.getBoolean(Protocol.DIRECT_PAUSED));
        policy.foreground(settings.getBoolean(Protocol.MATCH), now);
        if (settings.getBoolean(DirectConfig.BUSY) || !ready(seen) || seen.pending
                || (ownedRoute != null && DirectPolicy.inFlight(confirmed, now, deadline))) return state(seen);
        if (ownedRoute == null) {
            if (!seen.bitpool && policy.mayEnter()) {
                return change(seen, Protocol.ON, now, false);
            }
        } else if (!closing && !policy.wants()) {
            if (!seen.bitpool && seen.codec == baselineCodec) release();
            else return change(seen, Protocol.OFF, now, false);
        } else if (!closing && confirmed && !seen.enabled() && policy.mayRepair() && !repaired) {
            repaired = true;
            return change(seen, Protocol.ON, now, false);
        }
        return state(seen);
    }
    private boolean ready(Route seen) {
        return seen.impl != null && seen.route != null && seen.codec >= 0 && (ownedRoute == null || seen.route.equals(ownedRoute))
                && outsideGame(context);
    }
    private BackendState.Snapshot change(Route seen, int verb, long sent, boolean manual) {
        boolean newClaim = verb == Protocol.ON && ownedRoute == null;
        // Only ON crosses a process boundary before the final write check.
        if (verb == Protocol.ON && !canWrite(seen, sent)) return writeChanged();
        if (newClaim && !configOk("claim", manual ? "manual" : "auto")) {
            releasePending = true;
            return snap(BackendState.BLOCKED, "直切未就绪或 Shizuku 场景未关闭");
        }
        if (verb == Protocol.ON && !newClaim && !manual && !configOk("claim", "repair"))
            return snap(BackendState.BLOCKED, "自动化已暂停或系统场景已变化");
        if (newClaim) {
            boolean stillReady = false;
            try {
                stillReady = canWrite(seen, sent) && codecType(seen.service, seen.route) == seen.codec && !bitpool();
                if (!stillReady) return writeChanged();
            } finally { if (!stillReady) release(); }
            baselineCodec = seen.codec;
            ownedRoute = seen.route;
            repaired = false;
        } else if (!canWrite(seen, sent)) return writeChanged();
        if (verb == Protocol.ON) policy.entered();
        closing = verb == Protocol.OFF;
        confirmed = false;
        stableSince = 0;
        deadline = SystemClock.elapsedRealtime() + DirectPolicy.SWITCH_TIMEOUT;
        probeAgain = true;
        XposedHelpers.callMethod(seen.impl, closing ? "getOutCodecChange" : "getIntoCodecChange", seen.route);
        if (verb == Protocol.ON && manual) {
            if (!configOk("resume", null)) return new BackendState.Snapshot(BackendState.FAILED, "已请求切换，未能保存恢复规则状态", Protocol.OFF);
            policy.manualOn();
        }
        return DirectPolicy.transition(closing, false, seen.label());
    }

    private BackendState.Snapshot writeChanged() {
        return new BackendState.Snapshot(BackendState.FAILED, "请求过期或系统场景、媒体输出已变化",
                ownedRoute == null ? -1 : Protocol.OFF);
    }
    private boolean bitpool() {
        return (boolean) XposedHelpers.callStaticMethod(properties, "getBoolean", "persist.bluetooth.enablebitpool", false);
    }
    private boolean canWrite(Route seen, long sent) {
        return SystemClock.elapsedRealtime() - sent <= 5000 && outsideGame(context)
                && seen.route.equals(XposedHelpers.callMethod(seen.service, "getActiveDevice"))
                && !XposedHelpers.getBooleanField(seen.impl, "is_codec_pending");
    }

    private record Route(Object service, Object impl, BluetoothDevice route, int codec, boolean pending, boolean bitpool) {
        boolean enabled() { return !pending && bitpool && codec == 0; }
        String label() { return "A2DP · " + codecName(codec); }
    }
    private Route inspect() {
        long now = SystemClock.elapsedRealtime();
        Object mgr = XposedHelpers.callStaticMethod(manager, "getInstance");
        Object impl = mgr == null ? null : XposedHelpers.getObjectField(mgr, "mSbcLL");
        Object svc = XposedHelpers.callStaticMethod(a2dp, "getA2dpService");
        BluetoothDevice route = svc == null ? null : (BluetoothDevice) XposedHelpers.callMethod(svc, "getActiveDevice");
        boolean pending = impl != null && XposedHelpers.getBooleanField(impl, "is_codec_pending");
        boolean bitpool = bitpool();
        Route seen = new Route(svc, impl, route, codecType(svc, route), pending, bitpool);
        if (pending) { if (flagPendingSince == 0) flagPendingSince = now; }
        else flagPendingSince = 0;
        if (ownedRoute != null) {
            boolean changed = !ownedRoute.equals(route);
            boolean disappeared = svc == null || (changed
                    && (int) XposedHelpers.callMethod(svc, "getConnectionState", ownedRoute) == BluetoothProfile.STATE_DISCONNECTED);
            if (!disappeared && changed && !bitpool && !pending) disappeared = codecType(svc, ownedRoute) == baselineCodec;
            if (disappeared && !bitpool && !pending) {
                if (lostSince == 0) lostSince = now;
                if (now - lostSince >= 2000) { release(); policy.forgetManual(); policy.routeChanged(); }
            } else lostSince = 0;
            if (ownedRoute != null && ownedRoute.equals(route)) {
                if (closing && !pending && !bitpool && seen.codec == baselineCodec) release();
                else if (!closing && seen.enabled()) {
                    confirmed = true;
                    if (stableSince == 0) stableSince = now;
                    if (now - stableSince >= 15_000) repaired = false;
                } else stableSince = 0;
            }
        } else if (releasePending && impl != null && !pending && !bitpool) release();
        if (route != null && !route.equals(lastRoute)) policy.routeChanged();
        if (route != null || ownedRoute == null) lastRoute = route;
        probeAgain = DirectPolicy.shouldProbe(now, ownedRoute != null, confirmed, deadline, flagPendingSince, lostSince != 0);
        return seen;
    }
    private static int codecType(Object svc, BluetoothDevice route) {
        Object status = route == null ? null : XposedHelpers.callMethod(svc, "getCodecStatus", route);
        Object codec = status == null ? null : XposedHelpers.callMethod(status, "getCodecConfig");
        return codec == null ? -1 : (int) XposedHelpers.callMethod(codec, "getCodecType");
    }
    private void release() {
        ownedRoute = null;
        closing = confirmed = repaired = false;
        lostSince = stableSince = 0;
        releasePending = config("release", null) == null;
    }
    private BackendState.Snapshot state(Route seen) {
        if (seen.route == null || (ownedRoute != null && !seen.route.equals(ownedRoute)))
            return ownedRoute == null ? snap(BackendState.NO_ROUTE, "请选择蓝牙音频设备作为媒体输出")
                    : new BackendState.Snapshot(BackendState.NO_ROUTE, "原媒体输出已离开，可关闭以暂停自动化；重连后核对恢复", Protocol.OFF);
        if (seen.impl == null) return snap(BackendState.BUSY, "A2DP 接口未就绪");
        if (!outsideGame(context)) return snap(BackendState.BLOCKED, "请退出游戏后重试");
        long now = SystemClock.elapsedRealtime();
        if (ownedRoute != null) {
            if (!closing && seen.enabled()) return new BackendState.Snapshot(BackendState.ON, seen.label() + " · 厂商标志已开启", Protocol.OFF);
            if (!closing && confirmed && !seen.pending) return new BackendState.Snapshot(BackendState.CLEANUP, "低延迟标志已掉落", Protocol.OFF);
            if (seen.pending && now >= deadline) return new BackendState.Snapshot(BackendState.FAILED,
                    "系统蓝牙切换未结束，请重连后再试", Protocol.OFF);
            return DirectPolicy.transition(closing, now >= deadline, seen.codec < 0 ? "编码未就绪" : seen.label());
        }
        if (seen.pending) return now - flagPendingSince >= DirectPolicy.SWITCH_TIMEOUT
                ? snap(BackendState.FAILED, "系统蓝牙切换未结束，请重连设备") : snap(BackendState.BUSY, "蓝牙正在切换编码");
        if (seen.codec < 0) return snap(BackendState.BUSY, "编码未就绪");
        if (seen.bitpool) return snap(BackendState.EXTERNAL, seen.label());
        return new BackendState.Snapshot(BackendState.OFF, seen.label(), Protocol.ON);
    }
    private static BackendState.Snapshot snap(BackendState state, String detail) { return new BackendState.Snapshot(state, detail); }
    private static boolean outsideGame(Context c) {
        String pkg = Settings.System.getString(c.getContentResolver(), Protocol.GAME);
        String secure = Settings.Secure.getString(c.getContentResolver(), Protocol.MODE);
        String mode = Settings.System.getString(c.getContentResolver(), Protocol.MODE);
        return Protocol.inactiveMode(mode) && Protocol.blank(pkg) && Protocol.inactiveMode(secure);
    }
    private static String codecName(int codec) {
        switch (codec) { case 0: return "SBC"; case 1: return "AAC"; case 2: return "aptX";
            case 3: return "aptX HD"; case 4: return "LDAC"; default: return "类型 " + codec; }
    }
}
