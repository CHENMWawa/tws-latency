// SPDX-License-Identifier: Apache-2.0
package org.twsaudio.latency;

final class SceneControllerTest {
    static final String PKG = Protocol.DEFAULT_PACKAGE;
    static final class Fixture implements SceneController.SettingsPort, SceneController.Journal {
        final SceneController subject = new SceneController(this, this);
        SceneController.Entry saved;
        String mode = "0", pkg, secure = "0", bitpool = "false";
        int writes, snapshots;
        boolean failMode, failAfterOn, failOff, takeover, takeoverAtSave, bitpoolAtSave, failJournal;
        public String run(int op, String value) {
            switch (op) {
                case SceneController.READ_MODE: snapshots++; return mode;
                case SceneController.READ_PACKAGE: return pkg;
                case SceneController.READ_SECURE: return secure;
                case SceneController.READ_BITPOOL: return bitpool;
                case SceneController.PUT_MODE:
                    writes++;
                    if (failMode || (failOff && "0".equals(value))) throw new IllegalStateException();
                    mode = value;
                    if (failAfterOn && "1".equals(value)) throw new IllegalStateException();
                    return "";
                case SceneController.PUT_PACKAGE:
                    writes++; pkg = value;
                    if (takeover) { secure = "1"; pkg = "com.example.other"; } return "";
                case SceneController.DELETE_MODE:
                    writes++; if (failOff) throw new IllegalStateException();
                    mode = null; return "";
                case SceneController.DELETE_PACKAGE: writes++; pkg = null; return "";
                default: throw new AssertionError(op);
            }
        }
        public SceneController.Entry get() { return saved; }
        public void save(SceneController.Entry entry) {
            if (failJournal) throw new IllegalStateException();
            saved = entry;
            if (takeoverAtSave) pkg = "com.example.external";
            if (bitpoolAtSave) bitpool = "true";
        }
        public void clear() { saved = null; }
        BackendState.Snapshot on() throws Exception { return subject.perform(Protocol.ON, PKG); }
        BackendState.Snapshot off() throws Exception { return subject.perform(Protocol.OFF, "com.example.changed"); }
        BackendState.Snapshot status() throws Exception { return subject.perform(Protocol.STATUS, PKG); }
    }
    public static void main(String[] args) throws Exception {
        check(Protocol.validPackage(PKG));
        check(Protocol.validPackage("com.example.App_2"));
        for (String invalid : new String[]{"", "single", "com..example", "com.2bad", "com.example;true", "com.example\nname"})
            check(!Protocol.validPackage(invalid));
        Fixture f = new Fixture();
        checkState(f.status(), BackendState.OFF, Protocol.ON);
        checkState(f.off(), BackendState.OFF, Protocol.ON);
        check(f.snapshots == 2 && f.writes == 0 && f.saved == null);
        checkState(f.on(), BackendState.SCENE, Protocol.OFF);
        checkState(f.status(), BackendState.SCENE, Protocol.OFF);
        checkState(f.off(), BackendState.OFF, Protocol.ON);
        check(f.writes == 4); f.writes = 0;
        check(!new BackendState.Snapshot(BackendState.PENDING, "request only").active());
        Fixture missing = new Fixture(); missing.mode = null; missing.secure = null; missing.bitpool = "";
        checkState(missing.status(), BackendState.OFF, Protocol.ON); check(missing.writes == 0 && missing.saved == null);
        checkState(missing.on(), BackendState.SCENE, Protocol.OFF); check(missing.saved.beforeMode == null);
        checkState(missing.off(), BackendState.OFF, Protocol.ON);
        check(missing.mode == null && missing.pkg == null && missing.saved == null && missing.writes == 4);
        Fixture missingEmpty = new Fixture(); missingEmpty.mode = null; missingEmpty.pkg = "";
        missingEmpty.on(); missingEmpty.off(); check(missingEmpty.mode == null && "".equals(missingEmpty.pkg));
        Fixture emptyMode = new Fixture(); emptyMode.mode = ""; emptyMode.secure = "";
        checkState(emptyMode.on(), BackendState.SCENE, Protocol.OFF); checkState(emptyMode.off(), BackendState.OFF, Protocol.ON);
        check("".equals(emptyMode.mode) && "".equals(emptyMode.secure) && emptyMode.saved == null);
        Fixture missingPartial = new Fixture(); missingPartial.mode = null; missingPartial.failMode = true;
        fails(missingPartial::on); check(missingPartial.mode == null && missingPartial.pkg == null && missingPartial.saved == null);
        Fixture missingFailedRestore = new Fixture(); missingFailedRestore.mode = null; missingFailedRestore.on();
        missingFailedRestore.failOff = true; fails(missingFailedRestore::off); check(missingFailedRestore.saved != null);
        missingFailedRestore.failOff = false; missingFailedRestore.off(); check(missingFailedRestore.mode == null && missingFailedRestore.saved == null);
        Fixture lost = new Fixture(); lost.on(); lost.mode = "0";
        checkState(lost.status(), BackendState.CLEANUP, Protocol.OFF);
        lost.off(); check(lost.saved == null);
        f.on(); check("1".equals(f.mode) && PKG.equals(f.pkg) && f.saved != null);
        f.on(); f.status(); check(f.writes == 2);
        f.off(); check("0".equals(f.mode) && f.pkg == null && f.saved == null && f.writes == 4);
        f.pkg = ""; f.on(); f.off(); check("".equals(f.pkg));
        f.pkg = null; f.on(); f.mode = "0"; f.pkg = ""; int before = f.writes;
        check("系统已退出该场景".equals(f.off().detail)); check(f.writes == before && f.saved == null);
        Fixture active = new Fixture(); active.secure = "1"; checkState(active.on(), BackendState.BLOCKED, -1); check(active.writes == 0);
        Fixture anotherScene = new Fixture(); anotherScene.pkg = "com.example.other";
        checkState(anotherScene.on(), BackendState.BLOCKED, -1);
        checkState(anotherScene.off(), BackendState.BLOCKED, -1);
        check(anotherScene.writes == 0 && anotherScene.snapshots == 2);
        for (String value : new String[]{"true", "1", "on", "yes", "y"}) {
            Fixture bitpool = new Fixture(); bitpool.bitpool = value;
            checkState(bitpool.status(), BackendState.EXTERNAL, -1);
            checkState(bitpool.off(), BackendState.EXTERNAL, -1);
            checkState(bitpool.on(), BackendState.EXTERNAL, -1); check(bitpool.writes == 0);
        }
        Fixture race = new Fixture(); race.takeoverAtSave = true; fails(race::on);
        check(race.writes == 0 && race.saved == null && "com.example.external".equals(race.pkg));
        Fixture bitpoolRace = new Fixture(); bitpoolRace.bitpoolAtSave = true;
        checkState(bitpoolRace.on(), BackendState.EXTERNAL, -1); check(bitpoolRace.writes == 0 && bitpoolRace.saved == null);
        Fixture durable = new Fixture(); durable.failJournal = true; fails(durable::on); check(durable.writes == 0);
        Fixture partial = new Fixture(); partial.failMode = true; fails(partial::on);
        check("0".equals(partial.mode) && partial.pkg == null && partial.saved == null);
        Fixture uncertain = new Fixture(); uncertain.failAfterOn = true; fails(uncertain::on);
        check("0".equals(uncertain.mode) && uncertain.pkg == null && uncertain.saved == null && uncertain.writes == 4);
        Fixture stuck = new Fixture(); stuck.failAfterOn = true; stuck.failOff = true; fails(stuck::on);
        check("1".equals(stuck.mode) && PKG.equals(stuck.pkg) && stuck.saved != null);
        stuck.failOff = false; stuck.off(); check("0".equals(stuck.mode) && stuck.pkg == null && stuck.saved == null);
        Fixture zero = new Fixture(); zero.bitpool = "0"; checkState(zero.status(), BackendState.OFF, Protocol.ON);
        zero.on(); zero.off();
        for (String value : new String[]{null, "", "unexpected"}) {
            Fixture unknown = new Fixture(); unknown.bitpool = value;
            checkState(unknown.on(), BackendState.SCENE, Protocol.OFF); unknown.off(); check(unknown.saved == null);
        }
        Fixture takeover = new Fixture(); takeover.takeover = true; fails(takeover::on);
        check(takeover.writes == 1 && "com.example.other".equals(takeover.pkg) && takeover.saved != null);
        fails(takeover::off); check(takeover.writes == 1);
        Fixture interrupted = new Fixture(); interrupted.saved = new SceneController.Entry(PKG, null, "0"); interrupted.pkg = PKG;
        interrupted.off(); check(interrupted.writes == 1 && interrupted.pkg == null && interrupted.saved == null);
        System.out.println("PASS: typed scene state/action, absent/empty baselines, read-only status, no unknown-property gate, rollback, interlocks, takeover, interruption");
    }
    private interface Case { BackendState.Snapshot run() throws Exception; }
    private static void fails(Case body) throws Exception {
        try { body.run(); } catch (IllegalStateException expected) { return; }
        throw new AssertionError("expected a rejected operation");
    }
    private static void checkState(BackendState.Snapshot snapshot, BackendState expected, int action) {
        check(snapshot.state == expected && snapshot.action == action);
        check(snapshot.active() == (expected == BackendState.SCENE));
    }
    private static void check(boolean yes) { if (!yes) throw new AssertionError("condition failed"); }
}
