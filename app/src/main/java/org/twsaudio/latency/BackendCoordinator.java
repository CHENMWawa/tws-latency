// SPDX-License-Identifier: Apache-2.0
package org.twsaudio.latency;

import android.app.BroadcastOptions;
import android.bluetooth.BluetoothAdapter;
import android.database.ContentObserver;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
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
    private final boolean[] stale = {true, true};
    private String lastOperation;
    private final Runnable directChanged = () -> {
        invalidate(Mode.DIRECT);
        BackendState.Snapshot scene = states[Mode.SCENE.ordinal()];
        if (scene != null && (scene.action == Protocol.ON || scene.state == BackendState.EXTERNAL)) invalidate(Mode.SCENE);
        notifyChanged();
    };
    private final Runnable sceneChanged = () -> invalidate(Mode.SCENE);

    static BackendCoordinator get(Context context) {
        if (instance == null) instance = new BackendCoordinator(context.getApplicationContext());
        return instance;
    }
    private BackendCoordinator(Context app) {
        this.app = app;
        prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        Shizuku.addBinderReceivedListener(() -> main.post(this::onShizukuChanged));
        Shizuku.addBinderDeadListener(() -> main.post(this::onShizukuChanged));
        IntentFilter bluetooth = new IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED);
        bluetooth.addAction(Protocol.CHANGED);
        app.registerReceiver(new BroadcastReceiver() {
            @Override public void onReceive(Context c, Intent i) {
                if (!Protocol.CHANGED.equals(i.getAction()) || (Build.VERSION.SDK_INT >= Protocol.DIRECT_MIN_API
                        && Protocol.BLUETOOTH.equals(getSentFromPackage()))) {
                    main.removeCallbacks(directChanged);
                    main.postDelayed(directChanged, 250);
                }
            }
        }, bluetooth, "android.permission.BLUETOOTH_PRIVILEGED", null, Context.RECEIVER_EXPORTED);
        ContentObserver game = new ContentObserver(main) {
            @Override public void onChange(boolean selfChange) {
                main.removeCallbacks(sceneChanged);
                main.postDelayed(sceneChanged, 300);
            }
        };
        app.getContentResolver().registerContentObserver(Settings.System.getUriFor(Protocol.MODE), false, game);
        app.getContentResolver().registerContentObserver(Settings.System.getUriFor(Protocol.GAME), false, game);
        app.getContentResolver().registerContentObserver(Settings.Secure.getUriFor(Protocol.MODE), false, game);
    }
    private void onShizukuChanged() {
        invalidate(Mode.SCENE);
    }
    private void invalidate(Mode mode) {
        stale[mode.ordinal()] = true;
        if (observes(mode) && (running != mode || writing)) refresh(mode);
    }
    void observe(Runnable listener, Supplier<Mode> mode) { observers.put(listener, mode); }
    void ensure(Mode mode) {
        if (running != mode && (stale[mode.ordinal()] || states[mode.ordinal()] == null)) refresh(mode);
    }
    String lastOperation() { return lastOperation; }
    void configureDirect(int rules, String packages, boolean paused, Consumer<BackendState.Snapshot> done) {
        if (busy()) { done.accept(result(BackendState.BUSY, "正在操作，请重试设置")); return; }
        DirectConfig.saveRules(app, rules, packages, paused);
        stale[Mode.SCENE.ordinal()] = true;
        running = Mode.DIRECT;
        stale[Mode.DIRECT.ordinal()] = false;
        writing = true;
        notifyChanged();
        execute(Mode.DIRECT, Protocol.CONFIG, reply -> {
            Consumer<BackendState.Snapshot> configured = result -> {
                lastOperation = "LSPosed · 自动化设置已保存 · " + result.state.title
                        + (result.detail == null ? "" : "\n" + result.detail);
                done.accept(result);
            };
            if (reply.state == BackendState.PENDING) checkDirect(SystemClock.elapsedRealtime(), configured);
            else finish(Mode.DIRECT, reply, configured);
        });
    }
    private boolean observes(Mode mode) { return observers.values().stream().anyMatch(observer -> observer.get() == mode); }
    void remove(Runnable listener) { observers.remove(listener); }
    private void notifyChanged() { for (Runnable observer : new ArrayList<>(observers.keySet())) observer.run(); }
    boolean busy() { return running != null; }
    BackendState.Snapshot state(Mode mode) {
        if (running == mode && (writing || states[mode.ordinal()] == null))
            return result(writing ? BackendState.WORKING : BackendState.READING, "");
        BackendState.Snapshot current = states[mode.ordinal()];
        if (current == null) return result(BackendState.UNKNOWN, "");
        BackendState.Snapshot blocked = current.action == Protocol.ON ? interlock(mode) : null;
        return blocked != null ? blocked : current;
    }
    void refresh(Mode mode) {
        if (busy()) { queuedReads.add(mode); return; }
        queuedReads.remove(mode);
        running = mode;
        writing = false;
        stale[mode.ordinal()] = false;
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
        stale[mode.ordinal()] = false;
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
        // beginScene checks the scene interlock while holding the claim lock.
        BackendState.Snapshot blocked = mode == Mode.DIRECT && verb == Protocol.ON ? interlock(mode) : null;
        if (blocked != null) { finish(mode, blocked, done); return; }
        long started = SystemClock.elapsedRealtime();
        if (mode == Mode.SCENE && !DirectConfig.beginScene(app, verb == Protocol.ON)) {
            finish(mode, result(BackendState.BLOCKED, "请先关闭 LSPosed 直切或暂停自动化"), done);
            return;
        }
        Consumer<BackendState.Snapshot> record = reply -> {
            if (mode == Mode.SCENE) DirectConfig.endScene();
            lastOperation = (mode == Mode.DIRECT ? "LSPosed" : "Shizuku") + " · "
                    + (verb == Protocol.ON ? "开启" : "关闭") + " · " + reply.state.title
                    + (reply.detail == null || reply.detail.isEmpty() ? "" : "\n" + reply.detail)
                    + "\n耗时 " + (SystemClock.elapsedRealtime() - started) + " ms";
            if (done != null) done.accept(reply);
        };
        execute(mode, verb, reply -> {
            Mode other = mode == Mode.DIRECT ? Mode.SCENE : Mode.DIRECT;
            stale[other.ordinal()] = true;
            if (observes(other)) queuedReads.add(other);
            if (mode == Mode.DIRECT && reply.state == BackendState.PENDING) checkDirect(started, record);
            else if (mode == Mode.SCENE && reply.state == BackendState.FAILED && SceneClient.hasJournal(app)) {
                execute(mode, Protocol.STATUS, latest -> finish(mode, latest.action == Protocol.OFF
                        ? new BackendState.Snapshot(latest.state, reply.detail, Protocol.OFF) : reply, record));
            } else finish(mode, reply, record);
        });
    }
    private void checkDirect(long started, Consumer<BackendState.Snapshot> done) {
        final class Confirmation implements Runnable {
            boolean complete;
            final Runnable timeout = () -> finishOnce(new BackendState.Snapshot(BackendState.FAILED,
                    "未确认编码切换，可重试关闭", Protocol.OFF));
            void finishOnce(BackendState.Snapshot reply) {
                if (complete) return;
                complete = true;
                main.removeCallbacks(this);
                main.removeCallbacks(timeout);
                finish(Mode.DIRECT, reply, done);
            }
            @Override public void run() {
                if (complete) return;
                execute(Mode.DIRECT, Protocol.STATUS, reply -> {
                    if (complete) return;
                    if (reply.state == BackendState.PENDING || reply.state == BackendState.BUSY) main.postDelayed(this, 600);
                    else finishOnce(reply);
                });
            }
        }
        Confirmation check = new Confirmation();
        main.postDelayed(check.timeout, Math.max(0, 6000 - (SystemClock.elapsedRealtime() - started)));
        main.postDelayed(check, 600);
    }
    private void finish(Mode mode, BackendState.Snapshot reply, Consumer<BackendState.Snapshot> done) {
        states[mode.ordinal()] = reply;
        if (stale[mode.ordinal()] && observes(mode)) queuedReads.add(mode);
        running = null;
        writing = false;
        if (done != null) done.accept(reply);
        notifyChanged();
        if (!busy() && queuedToggle != null) {
            Runnable next = queuedToggle;
            queuedToggle = null;
            next.run();
        }
        if (!busy() && !queuedReads.isEmpty()) {
            refresh(queuedReads.iterator().next());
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
                finish(new BackendState.Snapshot(answer, getResultData(), extras.getInt(Protocol.RESULT_ACTION, -1)));
            }
        }
        Reply reply = new Reply();
        try {
            app.sendOrderedBroadcast(i, null, options.toBundle(), reply, main, 0, null, null);
            main.postDelayed(reply, 6500);
        } catch (RuntimeException e) { main.post(reply); }
    }
    private BackendState.Snapshot interlock(Mode mode) {
        if (mode == Mode.DIRECT && SceneClient.hasJournal(app))
            return result(BackendState.BLOCKED, "请先关闭 Shizuku 场景");
        if (mode == Mode.SCENE && DirectConfig.blocksScene(app))
            return result(BackendState.BLOCKED, "请先关闭 LSPosed 直切或暂停自动化");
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