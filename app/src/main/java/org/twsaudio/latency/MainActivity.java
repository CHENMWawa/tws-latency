// SPDX-License-Identifier: Apache-2.0
package org.twsaudio.latency;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.BroadcastOptions;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.os.UserHandle;
import android.provider.Settings;
import android.os.SystemClock;
import android.text.InputFilter;
import android.text.InputType;
import android.view.View;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import rikka.shizuku.Shizuku;

public final class MainActivity extends Activity {
    private static final int DIRECT = 10, SCENE = 11, PERMISSION = 71;
    private static final int BG = 0xfff3f7f5, INK = 0xff1a2724, MUTED = 0xff455751, TEAL = 0xff005e55;
    private static final ExecutorService WORK = Executors.newSingleThreadExecutor();
    private static final AtomicBoolean IN_FLIGHT = new AtomicBoolean();
    private static final String DIRECT_PENDING_BOOT = "direct_pending_boot";
    private final Handler main = new Handler(Looper.getMainLooper());
    private SharedPreferences prefs;
    private LinearLayout sceneBox;
    private TextView state, info, packageText;
    private RadioGroup choices;
    private Button on, off, refresh, grant, edit;
    private boolean busy, scene, supported;
    private int generation;
    private final Shizuku.OnRequestPermissionResultListener permission = (id, result) -> {
        if (id == PERMISSION && scene && !isDestroyed()) state.setText(result == PackageManager.PERMISSION_GRANTED
                ? "Shizuku 已授权。现在可以点击开关。" : "未获授权。没有写入设置。");
    };

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        prefs = getSharedPreferences("preferences", MODE_PRIVATE);
        scene = prefs.getBoolean("scene", false);
        supported = Process.myUserHandle().equals(UserHandle.getUserHandleForUid(0))
                && Protocol.approvedBuild(Build.MODEL, Build.DISPLAY, Build.VERSION.SDK_INT);
        ScrollView scroll = new ScrollView(this); scroll.setBackgroundColor(BG); scroll.setFillViewport(true);
        LinearLayout content = column(); scroll.addView(content);
        scroll.setOnApplyWindowInsetsListener((v, insets) -> {
            android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            content.setPadding(dp(20) + bars.left, dp(20) + bars.top, dp(20) + bars.right, dp(20) + bars.bottom);
            return insets;
        });
        setContentView(scroll);
        label(content, "ORIGINOS   /   A2DP", 12, TEAL, true);
        label(content, "蓝牙低延迟开关", 30, INK, true);
        label(content, "仅适配 iQOO 9 · OriginOS 5 指定版本 · iQOO TWS 2", 14, MUTED, false);
        label(content, "选择实现方式", 17, INK, true);
        LinearLayout backend = card(content);
        choices = new RadioGroup(this); choices.setOrientation(LinearLayout.VERTICAL); backend.addView(choices);
        addOption(DIRECT, "LSPosed · 蓝牙直切（实验）");
        addOption(SCENE, "Shizuku · 游戏场景兼容");
        choices.check(scene ? SCENE : DIRECT);
        info = label(backend, "", 14, MUTED, false);
        sceneBox = column(); backend.addView(sceneBox);
        packageText = label(sceneBox, "", 14, INK, false);
        label(sceneBox, "默认三角洲行动（国服）。没有特殊需求请保持默认。此字段不会启动游戏，默认值尚未实机验证。", 13, MUTED, false);
        edit = button(sceneBox, "修改或恢复默认包名", false, v -> editPackage());
        grant = button(sceneBox, "授权 Shizuku", false, v -> authorize());
        LinearLayout control = card(content);
        label(control, "当前状态", 17, INK, true);
        state = label(control, "", 15, INK, false);
        state.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        LinearLayout row = new LinearLayout(this); control.addView(row);
        on = action(row, "开启", true, v -> act(Protocol.ON));
        off = action(row, "关闭", false, v -> act(Protocol.OFF));
        refresh = button(control, "刷新状态", false, v -> act(Protocol.STATUS));
        label(content, "点击即发起操作，不以音乐是否在播为条件。编码重配可能短暂断音，应用不会暂停或恢复音乐。切换后端前请先关闭旧请求。", 13, MUTED, false);
        label(content, "0.1.0-rc1　·　Apache-2.0　·　无联网权限、无应用遥测", 12, MUTED, false);
        choices.setOnCheckedChangeListener((group, id) -> {
            scene = id == SCENE; prefs.edit().putBoolean("scene", scene).apply(); showMode();
        });
        Shizuku.addRequestPermissionResultListener(permission);
        showMode();
    }
    @Override protected void onDestroy() {
        Shizuku.removeRequestPermissionResultListener(permission); 
        super.onDestroy();
    }
    private void showMode() {
        sceneBox.setVisibility(scene ? View.VISIBLE : View.GONE);
        info.setText(scene ? "会写入共享游戏场景，可能触发蓝牙扫描或其他游戏优化，也可能被系统覆盖。只读刷新，不会抢写。"
                : "仅在系统蓝牙进程执行，不写游戏状态。请在 LSPosed 启用模块，仅勾选「蓝牙」并重启。失败不会自动切换到游戏场景。");
        packageText.setText(prefs.getString("package", Protocol.DEFAULT_PACKAGE));
        state.setText(supported ? "尚未读取。点击「刷新状态」检查。"
                : "固件未适配。需要主用户与 V2171A / " + Protocol.BUILD + "；本机不会执行写入。");
        setBusy(false);
    }
    private void setBusy(boolean working) {
        busy = working;
        for (int i = 0; i < choices.getChildCount(); i++) choices.getChildAt(i).setEnabled(!working);
        on.setEnabled(!working && supported); off.setEnabled(!working && supported); refresh.setEnabled(!working && supported);
        grant.setEnabled(!working && supported); edit.setEnabled(!working);
    }
    private void editPackage() {
        EditText field = new EditText(this); field.setSingleLine();
        field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        field.setFilters(new InputFilter[]{new InputFilter.LengthFilter(200)});
        field.setText(prefs.getString("package", Protocol.DEFAULT_PACKAGE));
        LinearLayout body = column(); body.setPadding(dp(22), dp(6), dp(22), 0);
        label(body, "没有特殊需求请保持默认。改动仅用于下次开启，不会改写当前已开启的场景。", 14, MUTED, false);
        body.addView(field);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("游戏场景包名").setView(body)
                .setNegativeButton("取消", null).setNeutralButton("恢复默认", (d, w) -> savePackage(Protocol.DEFAULT_PACKAGE))
                .setPositiveButton("保存", null).create();
        dialog.setOnShowListener(d -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String value = field.getText().toString().trim();
            if (!Protocol.validPackage(value)) field.setError("请输入合法的 Android 包名，例如 com.example.app");
            else { savePackage(value); dialog.dismiss(); }
        }));
        dialog.show();
    }
    private void savePackage(String value) { prefs.edit().putString("package", value).apply(); packageText.setText(value); }
    private boolean checkShizuku() {
        try {
            if (!Shizuku.pingBinder()) { state.setText("Shizuku 未连接。请在 Shizuku 管理器中启动服务。"); return false; }
            if (Shizuku.getVersion() < 13) { state.setText("需要 Shizuku v13 或更新版本。"); return false; }
            return true;
        } catch (RuntimeException ex) { state.setText("无法连接 Shizuku，请检查管理器。"); return false; }
    }
    private void authorize() {
        if (!checkShizuku()) return;
        try {
            if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) state.setText("Shizuku 已授权。");
            else if (Shizuku.shouldShowRequestPermissionRationale()) state.setText("请在 Shizuku 管理器的授权列表中为本应用授权。");
            else Shizuku.requestPermission(PERMISSION);
        } catch (RuntimeException e) { state.setText("授权未完成，请检查 Shizuku。"); }
    }
    private void act(int verb) {
        if (!supported || busy) return;
        if (IN_FLIGHT.get()) { state.setText("上一条操作仍在处理，请稍后刷新。"); return; }
        if (scene && verb == Protocol.ON && directPending()) {
            state.setText("直切状态未确认关闭。请先在 LSPosed 模式按「关闭」并刷新；如模块已停用，请手动重启手机后再试。"); return;
        }
        if (!scene && verb == Protocol.ON && SceneClient.hasJournal(this)) {
            state.setText("还有游戏场景回滚记录。请在 Shizuku 模式按「关闭」后再直切。"); return;
        }
        if (scene) {
            if (!checkShizuku()) return;
            try { if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) { authorize(); return; } }
            catch (RuntimeException e) { state.setText("Shizuku 已断开。没有提交操作。"); return; }
        }
        if (!scene && verb == Protocol.ON && !prefs.edit().putInt(DIRECT_PENDING_BOOT, bootCount()).commit()) {
            state.setText("未能记录直切请求；未发送。"); return;
        }
        if (!IN_FLIGHT.compareAndSet(false, true)) return;
        int ticket = ++generation; setBusy(true); state.setText("正在与所选后端通讯…");
        if (!scene) {
            Intent i = new Intent(Protocol.ACTION).setPackage(Protocol.BLUETOOTH)
                    .putExtra(Protocol.TOKEN, verb).putExtra("elapsed", SystemClock.elapsedRealtime());
            BroadcastOptions options = BroadcastOptions.makeBasic(); options.setShareIdentityEnabled(true);
            try {
                sendOrderedBroadcast(i, null, options.toBundle(), new BroadcastReceiver() {
                    @Override public void onReceive(Context c, Intent intent) {
                        Bundle reply = getResultExtras(false);
                        if (ticket == generation && busy && getResultCode() == Protocol.REPLY
                                && reply != null && reply.getBoolean(Protocol.DIRECT_IDLE)) {
                            prefs.edit().remove(DIRECT_PENDING_BOOT).commit();
                        }
                        finishAction(ticket, getResultCode() == Protocol.REPLY && getResultData() != null
                                ? getResultData() : "蓝牙模块未应答。检查 LSPosed 作用域并重启；未回退到游戏场景。");
                    }
                }, main, 0, null, null);
                main.postDelayed(() -> finishAction(ticket, "未收到结果，状态未知。请刷新；没有自动回退。"), 6500);
            } catch (RuntimeException e) { finishAction(ticket, "无法向蓝牙模块发送请求；未回退。"); }
        } else {
            Context app = getApplicationContext(); String pkg = prefs.getString("package", Protocol.DEFAULT_PACKAGE);
            WORK.execute(() -> {
                String result;
                try { result = SceneClient.run(app, verb, pkg); }
                catch (IllegalStateException | IllegalArgumentException e) { result = e.getMessage(); }
                catch (Exception e) { result = "Shizuku 请求未能确认。请检查服务、刷新状态；必要时再按「关闭」。"; }
                final String message = result; main.post(() -> finishAction(ticket, message));
            });
        }
    }
    private int bootCount() {
        return Settings.Global.getInt(getContentResolver(), Settings.Global.BOOT_COUNT, -1);
    }
    private boolean directPending() {
        if (!prefs.contains(DIRECT_PENDING_BOOT)) return false;
        int seen = prefs.getInt(DIRECT_PENDING_BOOT, -1), now = bootCount();
        return seen < 0 || now < 0 || seen == now;
    }
    private void finishAction(int ticket, String result) {
        if (ticket != generation || !busy) return;
        busy = false;
        IN_FLIGHT.set(false);
        if (isDestroyed()) return;
        state.setText(result == null ? "状态未知，请刷新。" : result); setBusy(false);
    }
    private void addOption(int id, String text) {
        RadioButton option = new RadioButton(this); option.setId(id); option.setText(text); option.setTextColor(INK);
        option.setMinHeight(dp(48)); choices.addView(option);
    }
    private Button action(LinearLayout row, String text, boolean primary, View.OnClickListener listener) {
        Button b = newButton(text, primary, listener); row.addView(b, new LinearLayout.LayoutParams(0, dp(52), 1f)); return b;
    }
    private Button button(LinearLayout col, String text, boolean primary, View.OnClickListener listener) {
        Button b = newButton(text, primary, listener); col.addView(b, new LinearLayout.LayoutParams(-1, -2)); return b;
    }
    private Button newButton(String text, boolean primary, View.OnClickListener listener) {
        Button b = new Button(this); b.setText(text); b.setAllCaps(false); b.setMinHeight(dp(48));
        if (primary) { b.setBackgroundTintList(ColorStateList.valueOf(TEAL)); b.setTextColor(0xffffffff); }
        b.setOnClickListener(listener); return b;
    }
    private LinearLayout column() { LinearLayout l = new LinearLayout(this); l.setOrientation(LinearLayout.VERTICAL); return l; }
    private LinearLayout card(LinearLayout root) {
        LinearLayout l = column(); l.setPadding(dp(14), dp(9), dp(14), dp(9));
        GradientDrawable bg = new GradientDrawable(); bg.setCornerRadius(dp(17)); bg.setColor(0xffffffff);
        bg.setStroke(dp(1), 0xffd8e4df); l.setBackground(bg);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2); p.topMargin = dp(8); p.bottomMargin = dp(8);
        root.addView(l, p); return l;
    }
    private TextView label(LinearLayout l, String value, int size, int color, boolean strong) {
        TextView t = new TextView(this); t.setText(value); t.setTextSize(size); t.setTextColor(color);
        t.setPadding(0, dp(5), 0, dp(5)); if (strong) t.setTypeface(null, Typeface.BOLD); l.addView(t); return t;
    }
    private int dp(int pixels) { return Math.round(getResources().getDisplayMetrics().density * pixels); }
}
