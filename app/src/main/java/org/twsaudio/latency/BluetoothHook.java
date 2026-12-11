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
                || !Protocol.approvedBuild(Build.MODEL, Build.DISPLAY, Build.VERSION.SDK_INT)) return;
        try {
            Class<?> manager = XposedHelpers.findClass(MANAGER, p.classLoader);
            Class<?> a2dp = XposedHelpers.findClass(A2DP, p.classLoader);
            Class<?> sbc = XposedHelpers.findClass(SBC, p.classLoader);
            manager.getDeclaredField("mSbcLL");
            sbc.getDeclaredMethod("getIntoCodecChange", BluetoothDevice.class);
            sbc.getDeclaredMethod("getOutCodecChange", BluetoothDevice.class);
            sbc.getDeclaredMethod("isInSbcGamingMode");
            XposedHelpers.findAndHookMethod(Application.class, "attach", Context.class, new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam param) {
                    Context context = (Context) param.args[0];
                    if (!Protocol.BLUETOOTH.equals(context.getPackageName()) || registered) return;
                    try {
                        context.registerReceiver(new BroadcastReceiver() {
                            @Override public void onReceive(Context c, Intent i) {
                                // Android 14+ records the actual sending package when identity is shared.
                                // No fallback to an extra, a guessable token, or an unauthenticated broadcast.
                                if (!Protocol.ACTION.equals(i.getAction()) || !isOrderedBroadcast()
                                        || !Protocol.APP.equals(getSentFromPackage()) || getSentFromUid() < 10000
                                        || getSentFromUid() >= 100000) return;
                                int verb; long time;
                                try {
                                    verb = i.getIntExtra(Protocol.TOKEN, -1);
                                    time = i.getLongExtra("elapsed", -1);
                                } catch (RuntimeException malformed) { return; }
                                if (verb < Protocol.STATUS || verb > Protocol.OFF) return;
                                PendingResult result = goAsync();
                                worker.execute(() -> {
                                    try {
                                        long age = SystemClock.elapsedRealtime() - time;
                                        Bundle state = new Bundle();
                                        String text = time < 0 || age < 0 || age > 5000
                                                ? "请求已过期，未执行。请重试。" : call(c, manager, sbc, a2dp, verb, state);
                                        result.setResult(Protocol.REPLY, text, state);
                                    } catch (Throwable t) {
                                        result.setResult(Protocol.REPLY, "蓝牙内部接口调用未能确认。刷新状态；如蓝牙异常，请停用模块并重启。", null);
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

    private String call(Context context, Class<?> manager, Class<?> sbc, Class<?> a2dpType, int verb, Bundle state) {
        Object mgr = XposedHelpers.callStaticMethod(manager, "getInstance");
        Object impl = mgr == null ? null : XposedHelpers.getObjectField(mgr, "mSbcLL");
        Object svc = XposedHelpers.callStaticMethod(a2dpType, "getA2dpService");
        if (impl == null || svc == null) return "模块在线，蓝牙 A2DP 服务尚未就绪。";
        BluetoothDevice route = (BluetoothDevice) XposedHelpers.callMethod(svc, "getActiveDevice");
        if (route == null || !Protocol.TARGET.equalsIgnoreCase(route.getName())) {
            return "当前没有 iQOO TWS 2 A2DP 媒体输出。"
                    + (ownedRoute == null ? "" : "要关闭上次请求，请先重连原耳机。");
        }
        if (!(boolean) XposedHelpers.callMethod(impl, "supportSbcLow", route)) return "固件未报告当前耳机支持此模式。";
        Object status = XposedHelpers.callMethod(svc, "getCodecStatus", route);
        Object config = status == null ? null : XposedHelpers.callMethod(status, "getCodecConfig");
        if (config == null) return "当前编码尚未就绪；请刷新。无需开始播放。";
        int codec = (int) XposedHelpers.callMethod(config, "getCodecType");
        boolean flagged = (boolean) XposedHelpers.callStaticMethod(sbc, "isInSbcGamingMode");
        boolean pending = XposedHelpers.getBooleanField(impl, "is_codec_pending");
        Class<?> props = XposedHelpers.findClass("android.os.SystemProperties", null);
        boolean bitpool = (boolean) XposedHelpers.callStaticMethod(props, "getBoolean", "persist.bluetooth.enablebitpool", false);
        if (verb == Protocol.STATUS) {
            if (route.equals(ownedRoute) && !bitpool && !flagged && codec == baselineCodec && !pending && closing) {
                ownedRoute = null; closing = false;
            }
            state.putBoolean(Protocol.DIRECT_IDLE, ownedRoute == null && !bitpool && !flagged && !pending);
            return "模块在线 · A2DP：" + codecName(codec) + "\n" + (flagged
                    ? "固件报告 SBC 低延迟标志已启用（不等于实测延迟）"
                    : "固件未报告 SBC 低延迟生效") + (closing ? "；已请求关闭" : "");
        }
        if (!outsideGame(context)) return "检测到游戏场景；此次未触碰蓝牙状态。退出场景后重试。";
        if (verb == Protocol.ON) {
            if (ownedRoute != null) return "存在本模块的直切请求；如需重试，请先关闭并刷新。";
            if (flagged || bitpool) return "低延迟已被系统或其他入口开启；本模块不会接管。";
        } else if (!route.equals(ownedRoute)) return "当前耳机没有本模块持有的请求；未改动。";
        if (pending) return "固件正在切换编码，此次未改动。请稍后刷新、再试。";
        int source = XposedHelpers.getIntField(impl, "mGameModeInValue");
        if (source != 0) return "当前固件没有使用已经分析过的蓝牙内部入口；未改动。";
        if (verb == Protocol.ON) {
            baselineCodec = codec;
            ownedRoute = route; // retain the ability to roll back if invocation throws
        } else closing = true;
        // Invoke the codec operation for the checked device, not the game wrapper
        // (the wrapper logs device/scene metadata and resolves the active device again).
        XposedHelpers.callMethod(impl, verb == Protocol.ON ? "getIntoCodecChange" : "getOutCodecChange", route);
        return verb == Protocol.ON ? "已请求厂商切换编码。请刷新查看固件标志；未改游戏设置。"
                : "已请求厂商恢复编码。请刷新查看结果；未控制播放器。";
    }
    private static boolean outsideGame(Context c) {
        String pkg = Settings.System.getString(c.getContentResolver(), Protocol.GAME);
        String secure = Settings.Secure.getString(c.getContentResolver(), Protocol.MODE);
        return "0".equals(Settings.System.getString(c.getContentResolver(), Protocol.MODE))
                && (pkg == null || pkg.isEmpty())
                && (secure == null || "0".equals(secure));
    }
    private static String codecName(int codec) {
        switch (codec) { case 0: return "SBC"; case 1: return "AAC"; case 2: return "aptX";
            case 3: return "aptX HD"; case 4: return "LDAC"; default: return "类型 " + codec; }
    }
}
