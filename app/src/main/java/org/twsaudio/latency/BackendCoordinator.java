// SPDX-License-Identifier: Apache-2.0
package org.twsaudio.latency;

import android.app.BroadcastOptions;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.os.SystemClock;
import android.os.UserHandle;
import android.provider.Settings;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Supplier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import rikka.shizuku.Shizuku;

/** One application-process owner for backend state, I/O and interlocks. Main-thread entry points. */
final class BackendCoordinator {
    enum Mode { DIRECT, SCENE }
    static final String PREFS = "preferences", PACKAGE = "package";
    private static final String DIRECT_PENDING_BOOT = "direct_pending_boot";
    private static BackendCoordinator instance;

    private final Context app;
    final SharedPreferences prefs;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService work = Executors.newSingleThreadExecutor();
    private final BackendState.Snapshot[] states = new BackendState.Snapshot[Mode.values().length];
    private final Map<Runnable, Supplier<Mode>> observers = new LinkedHashMap<>();
    private final Set<Mode> queuedReads = new LinkedHashSet<>();
    private Mode running;
    private boolean writing;
    private Runnable queuedToggle;

    static BackendCoordinator get(Context context) {
        if (instance == null) instance = new BackendCoordinator(context.getApplicationContext());
        return instance;
    }
    private BackendCoordinator(Context app) {
        this.app = app;
        prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        Shizuku.addBinderReceivedListener(() -> main.post(this::onShizukuChanged));
        Shizuku.addBinderDeadListener(() -> main.post(this::onShizukuChanged));
    }
    private void onShizukuChanged() {
        states[Mode.SCENE.ordinal()] = null;
        if (observes(Mode.SCENE)) refresh(Mode.SCENE);
    }
    void observe(Runnable listener, Supplier<Mode> mode) { observers.put(listener, mode); }
    private boolean observes(Mode mode) { return observers.values().stream().anyMatch(observer -> observer.get() == mode); }
    void remove(Runnable listener) { observers.remove(listener); }
    private void notifyChanged() { for (Runnable observer : new ArrayList<>(observers.keySet())) observer.run(); }
    boolean busy() { return running != null; }
    BackendState.Snapshot state(Mode mode) {
        if (running == mode) return result(writing ? BackendState.WORKING : BackendState.READING, "");
        BackendState.Snapshot current = states[mode.ordinal()];
        if (current == null) return result(BackendState.UNKNOWN, "");
        BackendState.Snapshot blocked = current.action == Protocol.ON ? interlock(mode) : null;
        return blocked != null ? blocked : current;
    }
    void refresh(Mode mode) {
        if (busy()) { queuedReads.add(mode); return; }
        running = mode;
        writing = false;
        notifyChanged();
        execute(mode, Protocol.STATUS, reply -> finish(mode, reply, null));
    }
    void toggle(Mode mode, Consumer<BackendState.Snapshot> done) {
        // The first tap may arrive while onStartListening is still reading either tile.
        if (busy() && !writing && queuedToggle == null) {
            queuedToggle = () -> startWrite(mode, -1, done);
            return;
        }
        startWrite(mode, -1, done);
    }
    void change(Mode mode, int verb, Consumer<BackendState.Snapshot> done) {
        if (verb == Protocol.ON || verb == Protocol.OFF) startWrite(mode, verb, done);
    }
    private void startWrite(Mode mode, int requested, Consumer<BackendState.Snapshot> done) {
        if (busy()) { if (done != null) done.accept(result(BackendState.BUSY, "请稍后重试")); return; }
        running = mode;
        writing = true;
        notifyChanged();
        // A tile never chooses an action from a cached color; resolve fresh state under this same lock.
        if (requested < 0) execute(mode, Protocol.STATUS, status -> {
            if (status.action < 0) finish(mode, status, done);
            else write(mode, status.action, done);
        });
        else write(mode, requested, done);
    }
    private void write(Mode mode, int verb, Consumer<BackendState.Snapshot> done) {
        BackendState.Snapshot blocked = verb == Protocol.ON ? interlock(mode) : null;
        if (blocked != null) { finish(mode, blocked, done); return; }
        execute(mode, verb, reply -> {
            Mode other = mode == Mode.DIRECT ? Mode.SCENE : Mode.DIRECT;
            states[other.ordinal()] = null;
            if (observes(other)) queuedReads.add(other);
            if (mode == Mode.DIRECT && reply.state == BackendState.PENDING) checkDirect(0, done);
            else if (mode == Mode.DIRECT && reply.state == BackendState.FAILED) {
                execute(mode, Protocol.STATUS, latest -> finish(mode, new BackendState.Snapshot(latest.state,
                        latest.action >= 0 ? latest.detail : reply.detail, latest.action), done));
            }
            else if (mode == Mode.SCENE && reply.state == BackendState.FAILED && SceneClient.hasJournal(app)) {
                execute(mode, Protocol.STATUS, latest -> finish(mode, latest.action == Protocol.OFF
                        ? new BackendState.Snapshot(latest.state, reply.detail, Protocol.OFF) : reply, done));
            } else finish(mode, reply, done);
        });
    }
    private void checkDirect(int attempt, Consumer<BackendState.Snapshot> done) {
        main.postDelayed(() -> execute(Mode.DIRECT, Protocol.STATUS, reply -> {
            if (attempt < 2 && (reply.state == BackendState.PENDING || reply.state == BackendState.BUSY))
                checkDirect(attempt + 1, done);
            else finish(Mode.DIRECT, reply, done);
        }), attempt == 0 ? 350 : 850);
    }
    private void finish(Mode mode, BackendState.Snapshot reply, Consumer<BackendState.Snapshot> done) {
        states[mode.ordinal()] = reply;
        running = null;
        writing = false;
        notifyChanged();
        if (done != null) done.accept(state(mode));
        if (!busy() && queuedToggle != null) {
            Runnable next = queuedToggle;
            queuedToggle = null;
            next.run();
        }
        if (!busy() && !queuedReads.isEmpty()) {
            Mode next = queuedReads.iterator().next();
            queuedReads.remove(next);
            refresh(next);
        }
    }
    private void execute(Mode mode, int verb, Consumer<BackendState.Snapshot> done) {
        if (!Process.myUserHandle().equals(UserHandle.getUserHandleForUid(0))) {
            main.post(() -> done.accept(result(BackendState.BLOCKED, "请使用手机主用户"))); return;
        }
        if (mode == Mode.DIRECT) { direct(verb, done); return; }
        BackendState.Snapshot unavailable = scenePrerequisite();
        if (unavailable != null) { main.post(() -> done.accept(unavailable)); return; }
        String pkg = prefs.getString(PACKAGE, Protocol.DEFAULT_PACKAGE);
        work.execute(() -> {
            BackendState.Snapshot reply;
            try { reply = SceneClient.run(app, verb, pkg); }
            catch (Exception e) {
                String detail = e instanceof IllegalStateException || e instanceof IllegalArgumentException ? e.getMessage() : null;
                reply = result(BackendState.FAILED, detail == null ? "场景接口未响应" : detail);
            }
            BackendState.Snapshot answer = reply;
            main.post(() -> done.accept(answer));
        });
    }
    private void direct(int verb, Consumer<BackendState.Snapshot> done) {
        if (Build.VERSION.SDK_INT < Protocol.DIRECT_MIN_API) {
            main.post(() -> done.accept(result(BackendState.INCOMPATIBLE, "直切需要 Android 14 或更新版本"))); return;
        }
        int now = verb == Protocol.ON ? bootCount() : -1;
        int before = prefs.getInt(DIRECT_PENDING_BOOT, -1);
        boolean newMarker = verb == Protocol.ON && (!prefs.contains(DIRECT_PENDING_BOOT)
                || (before >= 0 && now >= 0 && before != now));
        if (verb == Protocol.ON && !prefs.edit().putInt(DIRECT_PENDING_BOOT, now).commit()) {
            main.post(() -> done.accept(result(BackendState.FAILED, "无法保存直切记录"))); return;
        }
        Intent i = new Intent(Protocol.ACTION).setPackage(Protocol.BLUETOOTH).putExtra(Protocol.TOKEN, verb)
                .putExtra("elapsed", SystemClock.elapsedRealtime());
        BroadcastOptions options = BroadcastOptions.makeBasic();
        options.setShareIdentityEnabled(true);
        BackendState.Snapshot offline = result(BackendState.DIRECT_OFFLINE, "检查蓝牙作用域并重启");
        final class Reply extends BroadcastReceiver implements Runnable {
            boolean finished;
            public void run() { finish(offline); }
            private void finish(BackendState.Snapshot reply) {
                if (finished) return;
                finished = true;
                main.removeCallbacks(this);
                done.accept(reply);
            }
            @Override public void onReceive(Context c, Intent intent) {
                if (finished) return;
                Bundle extras = getResultExtras(false);
                if (getResultCode() != Protocol.REPLY || extras == null) { run(); return; }
                BackendState answer;
                try { answer = BackendState.valueOf(extras.getString(Protocol.RESULT_STATE, "UNKNOWN")); }
                catch (IllegalArgumentException e) { answer = BackendState.UNKNOWN; }
                if (extras.getBoolean(Protocol.DIRECT_IDLE)
                        || (newMarker && !extras.getBoolean(Protocol.DIRECT_ATTEMPTED, true)))
                    prefs.edit().remove(DIRECT_PENDING_BOOT).commit();
                finish(new BackendState.Snapshot(answer, getResultData(), extras.getInt(Protocol.RESULT_ACTION, -1)));
            }
        }
        Reply reply = new Reply();
        try {
            app.sendOrderedBroadcast(i, null, options.toBundle(), reply, main, 0, null, null);
            main.postDelayed(reply, 6500);
        } catch (RuntimeException e) { main.post(reply); }
    }
    private int bootCount() {
        try { return Settings.Global.getInt(app.getContentResolver(), Settings.Global.BOOT_COUNT, -1); }
        catch (RuntimeException e) { return -1; }
    }
    private BackendState.Snapshot interlock(Mode mode) {
        if (mode == Mode.DIRECT && SceneClient.hasJournal(app))
            return result(BackendState.BLOCKED, "请先关闭 Shizuku 场景");
        if (mode == Mode.SCENE && prefs.contains(DIRECT_PENDING_BOOT)) {
            int before = prefs.getInt(DIRECT_PENDING_BOOT, -1), now = bootCount();
            if (before < 0 || now < 0 || before == now)
                return result(BackendState.BLOCKED, "请先关闭 LSPosed 直切");
        }
        return null;
    }
    static BackendState.Snapshot scenePrerequisite() {
        try {
            if (!Shizuku.pingBinder()) return result(BackendState.SCENE_OFFLINE, "请启动 Shizuku");
            if (Shizuku.getVersion() < 13) return result(BackendState.INCOMPATIBLE, "需要 Shizuku v13 或更新版本");
            if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED)
                return result(BackendState.AUTH, "请授权 Shizuku");
            return null;
        } catch (RuntimeException e) { return result(BackendState.SCENE_OFFLINE, "请检查 Shizuku"); }
    }
    private static BackendState.Snapshot result(BackendState state, String detail) {
        return new BackendState.Snapshot(state, detail);
    }
}