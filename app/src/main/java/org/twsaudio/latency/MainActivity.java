// SPDX-License-Identifier: Apache-2.0
package org.twsaudio.latency;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.StatusBarManager;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.content.pm.ResolveInfo;
import android.provider.Settings;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Insets;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.Icon;
import android.graphics.drawable.RippleDrawable;
import android.os.Bundle;
import android.text.InputFilter;
import android.text.InputType;
import android.text.util.Linkify;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import rikka.shizuku.Shizuku;

public final class MainActivity extends Activity {
    private static final int PERMISSION = 71;
    private BackendCoordinator backend;
    private BackendCoordinator.Mode mode;
    private boolean about;
    private LinearLayout segment, sceneBox, automationBox;
    private View home, aboutPage;
    private TextView header, status, detail, packageText, automationStatus;
    private Button direct, scene, homeNav, aboutNav, primary, refresh, addDirect, addScene, automationEdit, automationPause, diagnostic;
    private ImageView indicator;
    private ProgressBar progress;
    private int bg, surface, surface2, ink, muted, accent, onAccent, selected, onSelected, good, goodBg, amber, amberBg;
    private final Runnable observer = this::render;
    private final Shizuku.OnRequestPermissionResultListener permission = (id, result) -> {
        if (id == PERMISSION) runOnUiThread(() -> backend.refresh(BackendCoordinator.Mode.SCENE));
    };

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        backend = BackendCoordinator.get(this);
        mode = backend.prefs.getBoolean("scene", false) ? BackendCoordinator.Mode.SCENE : BackendCoordinator.Mode.DIRECT;
        about = saved != null && saved.getBoolean("about");
        if (saved != null && saved.containsKey("mode")) mode = BackendCoordinator.Mode.valueOf(saved.getString("mode"));
        palette();
        buildUi();
        applyIntent(getIntent());
        render();
        Shizuku.addRequestPermissionResultListener(permission);
    }
    @Override protected void onResume() {
        super.onResume();
        backend.observe(observer, () -> about ? null : mode);
        if (!about) backend.ensure(mode);
        render();
    }
    @Override protected void onPause() { backend.remove(observer); super.onPause(); }
    @Override protected void onDestroy() { Shizuku.removeRequestPermissionResultListener(permission); super.onDestroy(); }
    @Override protected void onSaveInstanceState(Bundle out) {
        out.putBoolean("about", about); out.putString("mode", mode.name()); super.onSaveInstanceState(out);
    }
    @Override protected void onNewIntent(Intent i) {
        super.onNewIntent(i); setIntent(i); applyIntent(i);
        if (!about) backend.ensure(mode);
        render();
    }
    private void applyIntent(Intent i) {
        String open = i.getStringExtra(LatencyTile.OPEN_MODE);
        if (BackendCoordinator.Mode.SCENE.name().equals(open)) { mode = BackendCoordinator.Mode.SCENE; about = false; }
        i.removeExtra(LatencyTile.OPEN_MODE);
    }
    private void choose(BackendCoordinator.Mode next) {
        mode = next;
        backend.prefs.edit().putBoolean("scene", isScene()).apply();
        backend.ensure(mode); render();
    }
    private void navigate(boolean showAbout) {
        if (about == showAbout) return;
        about = showAbout;
        if (!about) backend.ensure(mode);
        render();
    }
    private boolean isScene() { return mode == BackendCoordinator.Mode.SCENE; }

    private void buildUi() {
        LinearLayout root = column(); root.setBackgroundColor(bg);
        root.setOnApplyWindowInsetsListener((v, i) -> {
            Insets bars = i.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom); return i;
        });
        header = text("蓝牙低延迟", 26, ink, true); header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(22), dp(9), dp(22), dp(7)); header.setMinHeight(dp(61)); root.addView(header);
        segment = new LinearLayout(this); segment.setBackground(shape(surface2, 32)); segment.setPadding(dp(3), dp(3), dp(3), dp(3));
        LinearLayout.LayoutParams seg = new LinearLayout.LayoutParams(-1, -2); seg.setMargins(dp(20), 0, dp(20), dp(10)); root.addView(segment, seg);
        direct = action("LSPosed", () -> choose(BackendCoordinator.Mode.DIRECT));
        scene = action("Shizuku · 免 Root", () -> choose(BackendCoordinator.Mode.SCENE));
        weighted(segment, direct); weighted(segment, scene);
        FrameLayout pages = new FrameLayout(this); root.addView(pages, new LinearLayout.LayoutParams(-1, 0, 1));

        LinearLayout homeContent = column(); home = page(pages, homeContent);
        LinearLayout hero = card(homeContent);
        LinearLayout top = new LinearLayout(this); top.setGravity(Gravity.CENTER_VERTICAL); hero.addView(top);
        FrameLayout glyph = new FrameLayout(this); top.addView(glyph, new LinearLayout.LayoutParams(dp(54), dp(54)));
        indicator = new ImageView(this); indicator.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        indicator.setPadding(dp(13), dp(13), dp(13), dp(13)); glyph.addView(indicator, new FrameLayout.LayoutParams(-1, -1));
        progress = new ProgressBar(this); progress.setIndeterminateTintList(ColorStateList.valueOf(accent));
        glyph.addView(progress, new FrameLayout.LayoutParams(dp(27), dp(27), Gravity.CENTER));
        LinearLayout words = column(); words.setPadding(dp(14), 0, 0, 0);
        top.addView(words, new LinearLayout.LayoutParams(0, -2, 1));
        words.addView(text("当前状态", 12, muted, true));
        status = text("", 25, ink, true); status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE); words.addView(status);
        detail = text("", 14, muted, false); detail.setPadding(0, dp(11), 0, dp(9)); hero.addView(detail);
        LinearLayout buttons = new LinearLayout(this); hero.addView(buttons);
        primary = action("检查状态", this::primaryAction); weighted(buttons, primary);
        refresh = action("刷新", () -> backend.refresh(mode));
        LinearLayout.LayoutParams ref = new LinearLayout.LayoutParams(-2, -2); ref.setMarginStart(dp(8)); buttons.addView(refresh, ref);
        style(refresh, surface2, ink);

        automationBox = card(homeContent);
        automationBox.addView(text("LSPosed 自动化", 16, ink, true));
        automationStatus = text("", 14, muted, false);
        automationStatus.setPadding(0, dp(5), 0, dp(5)); automationBox.addView(automationStatus);
        LinearLayout ruleButtons = new LinearLayout(this); automationBox.addView(ruleButtons);
        automationEdit = action("设置规则", this::editRules); weighted(ruleButtons, automationEdit);
        automationPause = action("暂停", this::toggleAutomation);
        LinearLayout.LayoutParams pause = new LinearLayout.LayoutParams(0, -2, 1);
        pause.setMarginStart(dp(8)); ruleButtons.addView(automationPause, pause);
        style(automationEdit, surface2, ink); style(automationPause, surface2, ink);

        sceneBox = card(homeContent); sceneBox.addView(text("游戏场景包名", 16, ink, true));
        packageText = text("", 14, muted, false); packageText.setTextDirection(View.TEXT_DIRECTION_LTR);
        packageText.setPadding(0, dp(5), 0, dp(5)); sceneBox.addView(packageText);
        Button edit = action("修改包名", this::editPackage); sceneBox.addView(edit, new LinearLayout.LayoutParams(-1, -2)); style(edit, surface2, ink);
        LinearLayout tiles = card(homeContent); tiles.addView(text("控制中心", 17, ink, true));
        TextView tileHelp = text("也可在控制中心的编辑页手动添加。", 13, muted, false);
        tileHelp.setPadding(0, dp(5), 0, dp(8)); tiles.addView(tileHelp);
        addDirect = action("添加 LSPosed", () -> addTile(false)); addScene = action("添加免 Root", () -> addTile(true));
        LinearLayout tileButtons = new LinearLayout(this); tiles.addView(tileButtons); weighted(tileButtons, addDirect);
        LinearLayout.LayoutParams adj = new LinearLayout.LayoutParams(0, -2, 1); adj.setMarginStart(dp(8)); tileButtons.addView(addScene, adj);
        style(addDirect, surface2, ink); style(addScene, surface2, ink);

        LinearLayout aboutContent = column(); aboutPage = page(pages, aboutContent);
        LinearLayout project = card(aboutContent); project.addView(text("TWS Latency", 24, ink, true));
        TextView version = text(appVersion() + "  ·  Apache-2.0", 14, muted, false);
        version.setPadding(0, dp(6), 0, dp(10)); project.addView(version);
        LinearLayout repo = card(aboutContent); repo.addView(text("GitHub 仓库", 16, ink, true));
        TextView link = text("https://github.com/CHENMWawa/tws-latency", 14, accent, false);
        link.setTextDirection(View.TEXT_DIRECTION_LTR);
        link.setPadding(0, dp(6), 0, 0);
        link.setLinkTextColor(accent);
        Linkify.addLinks(link, Linkify.WEB_URLS);
        repo.addView(link);
        diagnostic = action("复制最近一次操作结果", this::copyDiagnostic);
        LinearLayout diagnostics = card(aboutContent);
        diagnostics.addView(diagnostic, new LinearLayout.LayoutParams(-1, -2)); style(diagnostic, surface2, ink);

        LinearLayout nav = new LinearLayout(this); nav.setBackgroundColor(surface); nav.setPadding(dp(20), dp(4), dp(20), dp(5)); root.addView(nav);
        homeNav = action("主页", () -> navigate(false)); aboutNav = action("关于", () -> navigate(true));
        homeNav.setCompoundDrawablesWithIntrinsicBounds(0, R.drawable.ic_home, 0, 0);
        aboutNav.setCompoundDrawablesWithIntrinsicBounds(0, R.drawable.ic_info, 0, 0);
        homeNav.setCompoundDrawablePadding(dp(2)); aboutNav.setCompoundDrawablePadding(dp(2));
        homeNav.setMinHeight(dp(58)); aboutNav.setMinHeight(dp(58));
        weighted(nav, homeNav); weighted(nav, aboutNav);
        setContentView(root);
    }
    private void render() {
        header.setText(about ? "关于" : "蓝牙低延迟");
        home.setVisibility(about ? View.GONE : View.VISIBLE); aboutPage.setVisibility(about ? View.VISIBLE : View.GONE);
        segment.setVisibility(about ? View.GONE : View.VISIBLE);
        pick(homeNav, !about); pick(aboutNav, about); pick(direct, !isScene()); pick(scene, isScene());
        sceneBox.setVisibility(isScene() ? View.VISIBLE : View.GONE);
        automationBox.setVisibility(isScene() ? View.GONE : View.VISIBLE);
        int rules = rules();
        boolean paused = paused();
        automationStatus.setText(rules == 0 ? "未设置规则" : paused ? "已暂停" :
                (rules & DirectPolicy.APPS) != 0 && !DirectConfig.usageAllowed(this) ? "按应用开启需要使用情况访问权限" : "规则已设置");
        automationPause.setText(paused ? "恢复自动化" : "暂停自动化");
        automationPause.setVisibility(rules == 0 ? View.GONE : View.VISIBLE);
        automationPause.setEnabled(!backend.busy()); automationEdit.setEnabled(!backend.busy());
        diagnostic.setEnabled(backend.lastOperation() != null);
        packageText.setText(backend.prefs.getString(BackendCoordinator.PACKAGE, Protocol.DEFAULT_PACKAGE));
        BackendState.Snapshot current = backend.state(mode);
        status.setText(current.state.title);
        detail.setText(current.detail == null || current.detail.isEmpty()
                ? (isScene() ? "Shizuku · 游戏场景" : "LSPosed · 蓝牙直切") : current.detail);
        boolean attention = current.state != BackendState.OFF && current.state != BackendState.UNKNOWN && !current.working() && !current.active();
        indicator.setImageResource(isScene() ? R.drawable.ic_tile_scene : R.drawable.ic_tile_direct);
        indicator.setBackground(shape(current.active() ? goodBg : attention ? amberBg : surface2, 19));
        indicator.setImageTintList(ColorStateList.valueOf(current.active() ? good : attention ? amber : muted));
        indicator.setImageAlpha(current.working() ? 0 : 255);
        progress.setVisibility(current.working() ? View.VISIBLE : View.GONE);
        primary.setText(current.state == BackendState.AUTH ? "授权 Shizuku"
                : current.state == BackendState.SCENE_OFFLINE ? "打开 Shizuku"
                : current.action == Protocol.ON ? "开启" : current.action == Protocol.OFF ? "关闭" : "检查状态");
        style(primary, accent, onAccent);
        primary.setEnabled(!backend.busy()); refresh.setEnabled(!backend.busy());
        refresh.setVisibility(current.action >= 0 || current.state == BackendState.AUTH || current.state == BackendState.SCENE_OFFLINE
                ? View.VISIBLE : View.GONE);
    }
    private void primaryAction() {
        BackendState.Snapshot current = backend.state(mode);
        if (current.state == BackendState.AUTH) {
            try {
                if (Shizuku.shouldShowRequestPermissionRationale()) toast("请在 Shizuku 管理器中授权");
                else Shizuku.requestPermission(PERMISSION);
            } catch (RuntimeException e) { toast("授权未完成"); backend.refresh(mode); }
        } else if (current.state == BackendState.SCENE_OFFLINE) {
            Intent entry = getPackageManager().getLaunchIntentForPackage("moe.shizuku.privileged.api");
            if (entry == null) toast("请安装并启动 Shizuku");
            else try { startActivity(entry); } catch (RuntimeException e) { toast("请手动启动 Shizuku"); }
        } else if (current.action >= 0) backend.change(mode, current.action, null);
        else backend.refresh(mode);
    }
    private int rules() { return backend.prefs.getInt(Protocol.RULES, 0); }
    private boolean paused() { return backend.prefs.getBoolean(Protocol.DIRECT_PAUSED, false); }
    private String targets() { return backend.prefs.getString(Protocol.TARGETS, ""); }
    private void toggleAutomation() { saveAutomation(rules(), targets(), !paused()); }
    private void saveAutomation(int rules, String packages, boolean paused) {
        backend.configureDirect(rules, packages, paused, reply -> {
            if (isDestroyed()) return;
            switch (reply.state) {
                case DIRECT_OFFLINE, INCOMPATIBLE -> toast("规则已保存，LSPosed 直切尚未就绪");
                case FAILED -> toast("规则已保存，切换结果未确认");
                case BUSY -> { if (reply.detail != null) toast(reply.detail); }
                default -> { }
            }
        });
    }
    private void editRules() {
        String[] names = {"始终开启", "指定应用在前台时开启", "低延迟意外掉落时恢复", "蓝牙音频设备成为媒体输出时开启"};
        int[] flags = {DirectPolicy.ALWAYS, DirectPolicy.APPS, DirectPolicy.REPAIR, DirectPolicy.CONNECT};
        boolean[] checked = new boolean[flags.length];
        for (int i = 0; i < flags.length; i++) checked[i] = (rules() & flags[i]) != 0;
        Runnable apply = () -> {
            int chosen = 0;
            for (int i = 0; i < flags.length; i++) if (checked[i]) chosen |= flags[i];
            if ((chosen & DirectPolicy.APPS) != 0) chooseApps(chosen);
            else saveAutomation(chosen, "", rules() != 0 && paused());
        };
        new AlertDialog.Builder(this).setTitle("LSPosed 自动化")
                .setMultiChoiceItems(names, checked, (d, i, value) -> checked[i] = value)
                .setNegativeButton("取消", null).setPositiveButton("下一步", (d, w) -> apply.run()).show();
    }
    private void chooseApps(int rules) {
        Map<String, String> apps = new LinkedHashMap<>();
        Intent launcher = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        var launchable = new java.util.ArrayList<>(getPackageManager().queryIntentActivities(launcher, 0));
        launchable.sort(new ResolveInfo.DisplayNameComparator(getPackageManager()));
        for (ResolveInfo item : launchable) {
            String pkg = item.activityInfo.packageName;
            if (!pkg.equals(getPackageName())) apps.putIfAbsent(pkg, item.loadLabel(getPackageManager()).toString());
        }
        Set<String> selected = new LinkedHashSet<>(Arrays.asList(targets().split("\n")));
        selected.remove("");
        for (String pkg : selected) apps.putIfAbsent(pkg, pkg);
        String[] packages = apps.keySet().toArray(new String[0]);
        String[] labels = new String[packages.length];
        boolean[] checked = new boolean[packages.length];
        for (int i = 0; i < packages.length; i++) {
            labels[i] = apps.get(packages[i]);
            checked[i] = selected.contains(packages[i]);
        }
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("选择前台应用")
                .setMultiChoiceItems(labels, checked, (d, i, value) -> {
                    if (value) selected.add(packages[i]); else selected.remove(packages[i]);
                })
                .setNegativeButton("取消", null).setPositiveButton("保存", null).create();
        dialog.setOnShowListener(d -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            if (selected.isEmpty()) { toast("请至少选择一个应用"); return; }
            saveAutomation(rules, String.join("\n", selected), rules() != 0 && paused());
            dialog.dismiss();
            if (!DirectConfig.usageAllowed(this)) new AlertDialog.Builder(this)
                    .setMessage("请打开使用情况访问权限，以识别选中的前台应用。")
                    .setNegativeButton("稍后", null).setPositiveButton("去设置", (a, b) -> {
                        try { startActivity(new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)); }
                        catch (android.content.ActivityNotFoundException e) { toast("请在系统设置中授权"); }
                    }).show();
        }));
        dialog.show();
    }
    private void copyDiagnostic() {
        String report = backend.lastOperation();
        if (report == null) return;
        getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("TWS Latency", appVersion() + "\n" + report));
    }
    private void addTile(boolean compat) {
        StatusBarManager bar = getSystemService(StatusBarManager.class);
        if (bar == null) { toast("请在控制中心编辑页添加"); return; }
        addDirect.setEnabled(false); addScene.setEnabled(false);
        try {
            bar.requestAddTileService(new ComponentName(this, compat ? SceneTileService.class : DirectTileService.class),
                    getString(compat ? R.string.tile_scene : R.string.tile_direct),
                    Icon.createWithResource(this, compat ? R.drawable.ic_tile_scene : R.drawable.ic_tile_direct), getMainExecutor(), result -> {
                        if (isDestroyed()) return;
                        addDirect.setEnabled(true); addScene.setEnabled(true);
                        if (result == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED) toast("已添加");
                        else if (result == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED) toast("已在控制中心");
                        else if (result != StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_NOT_ADDED) toast("请在控制中心编辑页添加");
                    });
            addDirect.postDelayed(() -> { addDirect.setEnabled(true); addScene.setEnabled(true); }, 12000);
        } catch (RuntimeException e) {
            addDirect.setEnabled(true); addScene.setEnabled(true); toast("请在控制中心编辑页添加");
        }
    }
    private void editPackage() {
        EditText field = new EditText(this); field.setSingleLine();
        field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        field.setFilters(new InputFilter[]{new InputFilter.LengthFilter(200)});
        field.setText(backend.prefs.getString(BackendCoordinator.PACKAGE, Protocol.DEFAULT_PACKAGE));
        LinearLayout body = column(); body.setPadding(dp(22), dp(6), dp(22), 0);
        body.addView(text("仅用于下次开启。默认：三角洲行动（国服）。", 13, muted, false)); body.addView(field);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("游戏场景包名").setView(body)
                .setNegativeButton("取消", null).setNeutralButton("恢复默认", (d, w) -> savePackage(Protocol.DEFAULT_PACKAGE))
                .setPositiveButton("保存", null).create();
        dialog.setOnShowListener(d -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String value = field.getText().toString().trim();
            if (!Protocol.validPackage(value)) field.setError("请输入有效包名");
            else { savePackage(value); dialog.dismiss(); }
        }));
        dialog.show();
    }
    private void savePackage(String value) { backend.prefs.edit().putString(BackendCoordinator.PACKAGE, value).apply(); render(); }
    private String appVersion() {
        try { return getPackageManager().getPackageInfo(getPackageName(), 0).versionName; }
        catch (android.content.pm.PackageManager.NameNotFoundException e) { return ""; }
    }
    private void palette() {
        boolean night = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        bg = night ? 0xff111319 : 0xfff7f8fe; surface = night ? 0xff1d222c : 0xffffffff; surface2 = night ? 0xff2a3141 : 0xffecf0fa;
        ink = night ? 0xffe4e8f3 : 0xff171c28; muted = night ? 0xffb8c1d5 : 0xff4e596e;
        accent = night ? 0xffadc6ff : 0xff2f5fc7; onAccent = night ? 0xff082950 : 0xffffffff;
        selected = night ? 0xff223e6e : 0xffd9e6ff; onSelected = night ? 0xffd8e6ff : 0xff1b4086;
        good = night ? 0xff8ce0b6 : 0xff096846; goodBg = night ? 0xff173d31 : 0xffd8f3e4;
        amber = night ? 0xffffc789 : 0xff814500; amberBg = night ? 0xff462d18 : 0xffffecd7;
    }
    private void pick(Button b, boolean checked) {
        b.setSelected(checked); style(b, checked ? selected : (b == homeNav || b == aboutNav ? surface : surface2), checked ? onSelected : muted);
        b.setCompoundDrawableTintList(ColorStateList.valueOf(checked ? onSelected : muted));
    }
    private ScrollView page(FrameLayout parent, LinearLayout col) {
        col.setPadding(dp(20), dp(4), dp(20), dp(14));
        ScrollView scroll = new ScrollView(this); scroll.setFillViewport(true); scroll.setVerticalScrollBarEnabled(false);
        scroll.addView(col); parent.addView(scroll, new FrameLayout.LayoutParams(-1, -1)); return scroll;
    }
    private LinearLayout column() { LinearLayout l = new LinearLayout(this); l.setOrientation(LinearLayout.VERTICAL); return l; }
    private LinearLayout card(LinearLayout parent) {
        LinearLayout c = column(); c.setBackground(shape(surface, 24)); c.setPadding(dp(16), dp(15), dp(16), dp(15));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2); p.bottomMargin = dp(12); parent.addView(c, p); return c;
    }
    private TextView text(String text, int size, int color, boolean bold) {
        TextView v = new TextView(this); v.setText(text); v.setTextSize(size); v.setTextColor(color);
        v.setTypeface(Typeface.create(bold ? "sans-serif-medium" : "sans-serif", Typeface.NORMAL)); return v;
    }
    private Button action(String text, Runnable action) {
        Button b = new Button(this); b.setText(text); b.setTextSize(14); b.setAllCaps(false); b.setMinimumWidth(0); b.setMinWidth(0);
        b.setMinHeight(dp(48)); b.setMinimumHeight(dp(48)); b.setStateListAnimator(null); b.setOnClickListener(v -> action.run()); return b;
    }
    private void style(Button b, int color, int letter) {
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(0x334a79c9), shape(color, 26), null));
        b.setTextColor(new ColorStateList(new int[][] {new int[] {-android.R.attr.state_enabled}, new int[0]}, new int[] {muted, letter}));
        b.setPadding(dp(10), dp(4), dp(10), dp(4));
    }
    private static void weighted(LinearLayout row, View child) { row.addView(child, new LinearLayout.LayoutParams(0, -2, 1)); }
    private GradientDrawable shape(int color, int radius) { GradientDrawable d = new GradientDrawable(); d.setColor(color); d.setCornerRadius(dp(radius)); return d; }
    private void toast(String text) { Toast.makeText(this, text, Toast.LENGTH_SHORT).show(); }
    private int dp(int value) { return Math.round(getResources().getDisplayMetrics().density * value); }
}