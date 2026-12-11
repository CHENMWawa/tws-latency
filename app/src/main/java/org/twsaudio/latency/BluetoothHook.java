// SPDX-License-Identifier: Apache-2.0
package org.twsaudio.latency;

import android.app.Application;
import android.bluetooth.BluetoothDevice;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.os.Process;
import android.os.UserHandle;
import android.provider.Settings;
import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage.LoadPackageParam;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Legacy Xposed entry. No code runs in system_server, a game, or the UI process. */
public final class BluetoothHook implements IXposedHookLoadPackage {
    private static final String MANAGER = "com.android.bluetooth.vivo.GameModeManager";
    private static final String SBC = "com.android.bluetooth.vivo.SbcLowLatancy";
    private static final String A2DP = "com.android.bluetooth.a2dp.A2dpService";
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private BluetoothDevice ownedRoute; // in process only; no device identifier is persisted or returned
    private boolean closing;
    private int baselineCodec;
    private boolean registered;

    @Override public void handleLoadPackage(LoadPackageParam p) {
        if (!Protocol.BLUETOOTH.equals(p.packageName) || !Protocol.BLUETOOTH.equals(p.processName)
                || Build.VERSION.SDK_INT < Protocol.DIRECT_MIN_API) return;
        try {
            XposedHelpers.findAndHookMethod(Application.class, "attach", Context.class, new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam param) {
                    Context context = (Context) param.args[0];
                    if (!Protocol.BLUETOOTH.equals(context.getPackageName()) || registered) return;
                    try {
                        context.registerReceiver(new BroadcastReceiver() {
                            @Override public void onReceive(Context c, Intent i) {
                                // Android 14+ records the actual sending package when identity is shared.
                                // No fallback to an extra, a guessable token, or an unauthenticated broadcast.
                                int uid = getSentFromUid();
                                if (!Protocol.ACTION.equals(i.getAction()) || !isOrderedBroadcast()
                                        || !Protocol.APP.equals(getSentFromPackage()) || uid < Process.FIRST_APPLICATION_UID
                                        || !UserHandle.getUserHandleForUid(uid).equals(UserHandle.getUserHandleForUid(0))) return;
                                int verb; long time;
                                try {
                                    verb = i.getIntExtra(Protocol.TOKEN, -1);
                                    time = i.getLongExtra("elapsed", -1);
                                } catch (RuntimeException malformed) { return; }
                                if (verb < Protocol.STATUS || verb > Protocol.OFF) return;
                                PendingResult result = goAsync();
                                worker.execute(() -> {
                                    Bundle state = new Bundle();
                                    state.putBoolean(Protocol.DIRECT_ATTEMPTED, false);
                                    try {
                                        long age = SystemClock.elapsedRealtime() - time;
                                        BackendState.Snapshot reply = time < 0 || age < 0 || age > 5000
                                                ? new BackendState.Snapshot(BackendState.FAILED, "请求已过期")
                                                : call(c, p.classLoader, verb, state, time);
                                        state.putString(Protocol.RESULT_STATE, reply.state.name());
                                        state.putInt(Protocol.RESULT_ACTION, reply.action);
                                        result.setResult(Protocol.REPLY, reply.detail, state);
                                    } catch (Throwable t) {
                                        state.putString(Protocol.RESULT_STATE, BackendState.FAILED.name());
                                        state.putBoolean(Protocol.DIRECT_IDLE, false);
                                        result.setResult(Protocol.REPLY, "蓝牙接口未返回结果", state);
                                    } finally { result.finish(); }
                                });
                            }
                        }, new IntentFilter(Protocol.ACTION), Protocol.SIGNATURE_PERMISSION, null, Context.RECEIVER_EXPORTED);
                        registered = true;
                    } catch (RuntimeException ex) { XposedBridge.log("TwsLatency: receiver unavailable"); }
                }
            });
        } catch (Throwable t) { XposedBridge.log("TwsLatency: firmware signature mismatch"); }
    }

    private BackendState.Snapshot call(Context context, ClassLoader loader, int verb, Bundle state, long sent) {
        Class<?> manager, a2dp;
        try {
            manager = Class.forName(MANAGER, false, loader);
            Class<?> sbc = Class.forName(SBC, false, loader);
            a2dp = Class.forName(A2DP, false, loader);
            manager.getDeclaredField("mSbcLL");
            manager.getDeclaredMethod("getInstance");
            a2dp.getDeclaredMethod("getA2dpService");
            sbc.getDeclaredMethod("getIntoCodecChange", BluetoothDevice.class);
            sbc.getDeclaredMethod("getOutCodecChange", BluetoothDevice.class);
        } catch (ReflectiveOperationException | LinkageError e) {
            return new BackendState.Snapshot(BackendState.INCOMPATIBLE, "未识别到 vivo 蓝牙接口");
        }
        Object mgr = XposedHelpers.callStaticMethod(manager, "getInstance");
        Object impl = mgr == null ? null : XposedHelpers.getObjectField(mgr, "mSbcLL");
        Object svc = XposedHelpers.callStaticMethod(a2dp, "getA2dpService");
        if (impl == null || svc == null) return new BackendState.Snapshot(BackendState.BUSY, "A2DP 未就绪");
        BluetoothDevice route = (BluetoothDevice) XposedHelpers.callMethod(svc, "getActiveDevice");
        if (route == null || (ownedRoute != null && !route.equals(ownedRoute))) {
            return new BackendState.Snapshot(BackendState.NO_ROUTE,
                    ownedRoute == null ? "请选择蓝牙耳机作为媒体输出" : "请重连原耳机以恢复");
        }
        Object status = XposedHelpers.callMethod(svc, "getCodecStatus", route);
        Object config = status == null ? null : XposedHelpers.callMethod(status, "getCodecConfig");
        if (config == null) return new BackendState.Snapshot(BackendState.BUSY, "编码未就绪");
        int codec = (int) XposedHelpers.callMethod(config, "getCodecType");
        boolean pending = XposedHelpers.getBooleanField(impl, "is_codec_pending");
        Class<?> props = XposedHelpers.findClass("android.os.SystemProperties", null);
        boolean bitpool = (boolean) XposedHelpers.callStaticMethod(props, "getBoolean", "persist.bluetooth.enablebitpool", false);
        boolean idle = !bitpool && !pending;
        if (closing && route.equals(ownedRoute) && idle && codec == baselineCodec) {
            ownedRoute = null; closing = false;
        }
        state.putBoolean(Protocol.DIRECT_IDLE, ownedRoute == null && idle);
        String codecText = "A2DP · " + codecName(codec);
        if (ownedRoute == null && !pending && bitpool)
            return new BackendState.Snapshot(BackendState.EXTERNAL, codecText);
        if (!outsideGame(context)) return new BackendState.Snapshot(BackendState.BLOCKED, "请退出游戏后重试");
        if (verb == Protocol.STATUS) {
            if (pending) return new BackendState.Snapshot(BackendState.PENDING, codecText);
            if (closing) return new BackendState.Snapshot(BackendState.PENDING, "正在恢复编码", Protocol.OFF);
            if (ownedRoute != null) return bitpool && codec == 0
                    ? new BackendState.Snapshot(BackendState.ON, codecText + " · 低延迟标志已开启", Protocol.OFF)
                    : new BackendState.Snapshot(BackendState.PENDING, codecText, Protocol.OFF);
            return new BackendState.Snapshot(BackendState.OFF, codecText, Protocol.ON);
        }
        if (pending) return new BackendState.Snapshot(BackendState.BUSY, "编码切换中");
        if (verb == Protocol.ON && ownedRoute != null)
            return new BackendState.Snapshot(BackendState.CLEANUP, "请先关闭直切", Protocol.OFF);
        if (verb == Protocol.OFF && !route.equals(ownedRoute))
            return new BackendState.Snapshot(BackendState.OFF, codecText, Protocol.ON);
        Object active = XposedHelpers.callMethod(svc, "getActiveDevice");
        if (SystemClock.elapsedRealtime() - sent > 5000 || !route.equals(active) || !outsideGame(context))
            return new BackendState.Snapshot(BackendState.FAILED, "请求过期或系统场景、媒体输出已变化");
        if (verb == Protocol.ON) {
            baselineCodec = codec;
            ownedRoute = route;
        } else closing = true;
        state.putBoolean(Protocol.DIRECT_IDLE, false);
        state.putBoolean(Protocol.DIRECT_ATTEMPTED, true);
        XposedHelpers.callMethod(impl, verb == Protocol.ON ? "getIntoCodecChange" : "getOutCodecChange", route);
        return new BackendState.Snapshot(BackendState.PENDING, verb == Protocol.ON ? "正在切换编码" : "正在恢复编码");
    }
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
