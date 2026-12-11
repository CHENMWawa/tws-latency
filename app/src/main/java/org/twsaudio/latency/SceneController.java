// SPDX-License-Identifier: Apache-2.0
package org.twsaudio.latency;

import java.util.Objects;

/** Journaled compare-before-write. No background writes; Settings has no atomic CAS. */
final class SceneController {
    static final int READ_MODE = 1, READ_PACKAGE = 2, READ_SECURE = 3,
            READ_BITPOOL = 4, PUT_MODE = 5, PUT_PACKAGE = 6, DELETE_PACKAGE = 7,
            READ_ROUTE = 8;

    interface SettingsPort { String run(int request, String value) throws Exception; }
    interface Journal {
        Entry get() throws Exception;
        void save(Entry entry) throws Exception;
        void clear() throws Exception;
    }
    static final class Entry {
        final String requested, beforePackage;
        Entry(String requested, String beforePackage) {
            this.requested = requested;
            this.beforePackage = beforePackage;
        }
    }
    private static final class State {
        final String mode, pkg, secure;
        State(String mode, String pkg, String secure) { this.mode = mode; this.pkg = pkg; this.secure = secure; }
        boolean idle() { return "0".equals(mode) && blank(pkg) && (secure == null || "0".equals(secure)); }
        static boolean blank(String value) { return value == null || value.isEmpty(); }
    }
    private final SettingsPort settings;
    private final Journal journal;
    SceneController(SettingsPort settings, Journal journal) { this.settings = settings; this.journal = journal; }

    String perform(int verb, String pkg) throws Exception {
        Entry entry = journal.get();
        State seen = snapshot();
        if (verb == Protocol.STATUS) {
            String state;
            if (entry == null) state = seen.idle() ? "没有本应用的场景请求" : "系统有其他场景状态，本应用未接管";
            else if (owns(seen, entry, "1")) state = "场景请求仍在（不代表耳机已生效）";
            else state = "场景状态已变化；按「关闭」核对并清理本地记录";
            String route = settings.run(READ_ROUTE, null);
            return state + "\n当前 TWS 2 A2DP 编码：" + route + "（不等于实测延迟）";
        }
        if (verb == Protocol.ON) {
            if (!Protocol.validPackage(pkg)) throw new IllegalArgumentException("请输入合法的 Android 包名。");
            if (entry != null) {
                if (owns(seen, entry, "1")) return "已有场景请求；改包名前请先关闭。不验证耳机实际延迟。";
                throw new IllegalStateException("有待清理的场景记录，请先按「关闭」。");
            }
            if (!seen.idle()) throw new IllegalStateException("检测到其他场景或状态不明确，未写入。先退出游戏再试。");
            if (!"false".equals(settings.run(READ_BITPOOL, null))) {
                throw new IllegalStateException("厂商低延迟标志已开启或状态不明。请先关闭其他路径或恢复蓝牙。");
            }
            if ("未识别到媒体路由".equals(settings.run(READ_ROUTE, null))) {
                throw new IllegalStateException("请先将 iQOO TWS 2 连接为媒体输出；不需要播放音乐。");
            }
            entry = new Entry(pkg, seen.pkg);
            journal.save(entry);
            State beforeWrite = snapshot();
            if (!beforeWrite.idle() || !Objects.equals(beforeWrite.pkg, entry.beforePackage)) {
                journal.clear();
                throw new IllegalStateException("写入前系统场景发生变化，未写入。");
            }
            try {
                settings.run(PUT_PACKAGE, pkg);
                if (!owns(snapshot(), entry, "0")) throw new IllegalStateException("包名被系统覆盖。");
                settings.run(PUT_MODE, "1");
                if (!owns(snapshot(), entry, "1")) throw new IllegalStateException("场景没有保持开启。");
            } catch (Exception failure) {
                // Undo only if values still match the exact transition we can recognize.
                try { restore(snapshot(), entry); } catch (Exception ignored) { /* journal retained */ }
                throw new IllegalStateException("开启未能确认；已尝试回滚。请刷新状态，必要时再按「关闭」。", failure);
            }
            return "场景请求已写入，尚未确认耳机实际低延迟。";
        }
        if (verb != Protocol.OFF) throw new IllegalArgumentException("不支持的操作。");
        if (entry == null) return "没有本应用的场景请求；未改动系统。";
        return restore(seen, entry);
    }

    private String restore(State seen, Entry entry) throws Exception {
        if (seen.idle()) {
            journal.clear();
            return "场景已由系统清理；未改动系统。请检查耳机编码是否已恢复。";
        }
        if (owns(seen, entry, "1")) {
            if (!owns(snapshot(), entry, "1")) throw new IllegalStateException("场景已被接管，未写入；请刷新。 ");
            settings.run(PUT_MODE, "0");
            seen = snapshot();
        }
        if (seen.idle()) { journal.clear(); return "场景已关闭；编码恢复可能延后。"; }
        if (!owns(seen, entry, "0")) throw new IllegalStateException("系统场景已变更，未覆盖。退出游戏后再按「关闭」。");
        if (!owns(snapshot(), entry, "0")) throw new IllegalStateException("场景已被接管，未写入；请刷新。");
        if (entry.beforePackage == null) settings.run(DELETE_PACKAGE, null);
        else settings.run(PUT_PACKAGE, entry.beforePackage);
        State after = snapshot();
        if (!after.idle() || !Objects.equals(entry.beforePackage, after.pkg)) {
            throw new IllegalStateException("关闭尚未确认。请刷新后重试。");
        }
        journal.clear();
        return "场景已关闭并还原原值。耳机恢复编码可能延后，应用不会控制播放器。";
    }

    private State snapshot() throws Exception {
        return new State(settings.run(READ_MODE, null), settings.run(READ_PACKAGE, null), settings.run(READ_SECURE, null));
    }
    private static boolean owns(State state, Entry entry, String expectedMode) {
        return expectedMode.equals(state.mode) && entry.requested.equals(state.pkg) && (state.secure == null || "0".equals(state.secure));
    }
}
