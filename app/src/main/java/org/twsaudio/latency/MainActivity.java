// SPDX-License-Identifier: Apache-2.0
package org.twsaudio.latency;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.StatusBarManager;
import android.content.ComponentName;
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
import rikka.shizuku.Shizuku;

public final class MainActivity extends Activity {
    private static final int PERMISSION = 71;
    private BackendCoordinator backend;
    private BackendCoordinator.Mode mode;
    private boolean about;
    private LinearLayout segment, sceneBox;
    private View home, aboutPage;
    private TextView header, status, detail, packageText;
    private Button direct, scene, homeNav, aboutNav, primary, refresh, addDirect, addScene;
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
        if (!about) backend.refresh(mode);
        render();
    }
    @Override protected void onPause() { backend.remove(observer); super.onPause(); }
    @Override protected void onDestroy() { Shizuku.removeRequestPermissionResultListener(permission); super.onDestroy(); }
    @Override protected void onSaveInstanceState(Bundle out) {
        out.putBoolean("about", about); out.putString("mode", mode.name()); super.onSaveInstanceState(out);
    }
    @Override protected void onNewIntent(Intent i) {
        super.onNewIntent(i); setIntent(i); applyIntent(i); render();
    }
    private void applyIntent(Intent i) {
        String open = i.getStringExtra(LatencyTile.OPEN_MODE);
        if (BackendCoordinator.Mode.SCENE.name().equals(open)) { mode = BackendCoordinator.Mode.SCENE; about = false; }
        i.removeExtra(LatencyTile.OPEN_MODE);
    }
    private void choose(BackendCoordinator.Mode next) {
        mode = next;
        backend.prefs.edit().putBoolean("scene", isScene()).apply();
        backend.refresh(mode); render();
    }
    private void navigate(boolean showAbout) {
        if (about == showAbout) return;
        about = showAbout;
        if (!about) backend.refresh(mode);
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
        LinearLayout repo = card(aboutContent); repo.setMinimumHeight(dp(92)); repo.addView(text("GitHub 仓库", 16, ink, true));
        // Intentionally blank until a repository is published.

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