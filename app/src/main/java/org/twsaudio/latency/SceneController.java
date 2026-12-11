// SPDX-License-Identifier: Apache-2.0
package org.twsaudio.latency;

import java.util.Objects;

/** Journaled compare-before-write. No background writes; Settings has no atomic CAS. */
final class SceneController {
    static final int READ_MODE = 1, READ_PACKAGE = 2, READ_SECURE = 3,
            READ_BITPOOL = 4, PUT_MODE = 5, PUT_PACKAGE = 6, DELETE_PACKAGE = 7, DELETE_MODE = 8;

    interface SettingsPort { String run(int request, String value) throws Exception; }
    interface Journal {
        Entry get() throws Exception;
        void save(Entry entry) throws Exception;
        void clear() throws Exception;
    }
    static final class Entry {
        final String requested, beforePackage, beforeMode;
        Entry(String requested, String beforePackage, String beforeMode) {
            this.requested = requested;
            this.beforePackage = beforePackage;
            this.beforeMode = beforeMode;
        }
    }
    private static final class State {
        final String mode, pkg, secure;
        State(String mode, String pkg, String secure) { this.mode = mode; this.pkg = pkg; this.secure = secure; }
        boolean idle() { return Protocol.inactiveMode(mode) && Protocol.blank(pkg) && Protocol.inactiveMode(secure); }
    }
    private final SettingsPort settings;
    private final Journal journal;
    SceneController(SettingsPort settings, Journal journal) { this.settings = settings; this.journal = journal; }

    BackendState.Snapshot perform(int verb, String pkg) throws Exception {
        Entry entry = journal.get();
        State seen = snapshot();
        if (verb == Protocol.STATUS) {
            if (entry != null && !owns(seen, entry, "1"))
                return new BackendState.Snapshot(BackendState.CLEANUP, "关闭以核对回滚记录", Protocol.OFF);
            if (entry != null) return new BackendState.Snapshot(BackendState.SCENE,
                    "耳机低延迟未确认", Protocol.OFF);
            return readiness(seen);
        }
        if (verb == Protocol.ON) {
            if (!Protocol.validPackage(pkg)) throw new IllegalArgumentException("包名无效");
            if (entry != null) {
                if (owns(seen, entry, "1")) return new BackendState.Snapshot(BackendState.SCENE, "耳机低延迟未确认", Protocol.OFF);
                throw new IllegalStateException("请先恢复场景");
            }
            BackendState.Snapshot ready = readiness(seen);
            if (ready.action != Protocol.ON) return ready;
            entry = new Entry(pkg, seen.pkg, seen.mode);
            journal.save(entry);
            State beforeWrite = snapshot();
            if (!beforeWrite.idle() || !Objects.equals(beforeWrite.pkg, entry.beforePackage)
                    || !Objects.equals(beforeWrite.mode, entry.beforeMode)) {
                journal.clear();
                throw new IllegalStateException("系统场景已变化");
            }
            if (Protocol.flagEnabled(settings.run(READ_BITPOOL, null))) {
                journal.clear();
                return new BackendState.Snapshot(BackendState.EXTERNAL, "厂商低延迟标志已开启");
            }
            try {
                settings.run(PUT_PACKAGE, pkg);
                if (!owns(snapshot(), entry, entry.beforeMode)) throw new IllegalStateException("包名被系统覆盖。");
                settings.run(PUT_MODE, "1");
                if (!owns(snapshot(), entry, "1")) throw new IllegalStateException("场景没有保持开启。");
            } catch (Exception failure) {
                // Undo only if values still match the exact transition we can recognize.
                try { restore(snapshot(), entry); } catch (Exception ignored) { /* journal retained */ }
                throw new IllegalStateException("开启失败，已尝试回滚", failure);
            }
            return new BackendState.Snapshot(BackendState.SCENE, "耳机低延迟未确认", Protocol.OFF);
        }
        if (verb != Protocol.OFF) throw new IllegalArgumentException("不支持的操作。");
        if (entry == null) return perform(Protocol.STATUS, pkg);
        boolean restored = restore(seen, entry);
        return new BackendState.Snapshot(BackendState.OFF, restored ? "游戏场景已恢复" : "系统已退出该场景", Protocol.ON);
    }

    private boolean restore(State seen, Entry entry) throws Exception {
        if (seen.idle()) return finishRestore(seen, entry);
        if (owns(seen, entry, "1")) {
            if (!owns(snapshot(), entry, "1")) throw new IllegalStateException("系统场景已被接管");
            if (entry.beforeMode == null) settings.run(DELETE_MODE, null);
            else settings.run(PUT_MODE, entry.beforeMode);
            seen = snapshot();
        }
        if (seen.idle()) return finishRestore(seen, entry);
        if (!owns(seen, entry, entry.beforeMode)) throw new IllegalStateException("请退出游戏后恢复");
        if (!owns(snapshot(), entry, entry.beforeMode)) throw new IllegalStateException("系统场景已被接管");
        if (entry.beforePackage == null) settings.run(DELETE_PACKAGE, null);
        else settings.run(PUT_PACKAGE, entry.beforePackage);
        State after = snapshot();
        if (!after.idle() || !sameBaseline(after, entry)) throw new IllegalStateException("未确认场景恢复");
        return finishRestore(after, entry);
    }
    private boolean finishRestore(State seen, Entry entry) throws Exception {
        journal.clear();
        return sameBaseline(seen, entry);
    }
    private static boolean sameBaseline(State seen, Entry entry) {
        return Objects.equals(seen.pkg, entry.beforePackage) && Objects.equals(seen.mode, entry.beforeMode);
    }

    private BackendState.Snapshot readiness(State seen) throws Exception {
        if (!seen.idle()) return new BackendState.Snapshot(BackendState.BLOCKED, "系统场景非空，请退出游戏后重试");
        if (Protocol.flagEnabled(settings.run(READ_BITPOOL, null)))
            return new BackendState.Snapshot(BackendState.EXTERNAL, "厂商低延迟标志已开启");
        return new BackendState.Snapshot(BackendState.OFF, "游戏场景", Protocol.ON);
    }
    private State snapshot() throws Exception {
        return new State(settings.run(READ_MODE, null), settings.run(READ_PACKAGE, null), settings.run(READ_SECURE, null));
    }
    private static boolean owns(State state, Entry entry, String expectedMode) {
        return Objects.equals(expectedMode, state.mode) && entry.requested.equals(state.pkg) && Protocol.inactiveMode(state.secure);
    }
}
