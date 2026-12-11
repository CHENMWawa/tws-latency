// SPDX-License-Identifier: Apache-2.0
package org.twsaudio.latency;

final class SceneControllerTest {
    static final String PKG = Protocol.DEFAULT_PACKAGE;
    static final class Fixture implements SceneController.SettingsPort, SceneController.Journal {
        final SceneController subject = new SceneController(this, this);
        SceneController.Entry saved;
        String mode = "0", pkg, secure = "0", bitpool = "false", route = "LDAC";
        int writes;
        boolean failMode, failAfterOn, failOff, takeover, failJournal;
        public String run(int op, String value) {
            switch (op) {
                case SceneController.READ_MODE: return mode;
                case SceneController.READ_PACKAGE: return pkg;
                case SceneController.READ_SECURE: return secure;
                case SceneController.READ_BITPOOL: return bitpool;
                case SceneController.READ_ROUTE: return route;
                case SceneController.PUT_MODE:
                    writes++;
                    if (failMode || (failOff && "0".equals(value))) throw new IllegalStateException();
                    mode = value;
                    if (failAfterOn && "1".equals(value)) throw new IllegalStateException();
                    return "";
                case SceneController.PUT_PACKAGE:
                    writes++; pkg = value;
                    if (takeover) { secure = "1"; pkg = "com.example.other"; } return "";
                case SceneController.DELETE_PACKAGE: writes++; pkg = null; return "";
                default: throw new AssertionError(op);
            }
        }
        public SceneController.Entry get() { return saved; }
        public void save(SceneController.Entry entry) { if (failJournal) throw new IllegalStateException(); saved = entry; }
        public void clear() { saved = null; }
        String on() throws Exception { return subject.perform(Protocol.ON, PKG); }
        String off() throws Exception { return subject.perform(Protocol.OFF, "com.example.changed"); }
        String status() throws Exception { return subject.perform(Protocol.STATUS, PKG); }
    }
    public static void main(String[] args) throws Exception {
        check(Protocol.validPackage(PKG));
        check(Protocol.validPackage("com.example.App_2"));
        for (String invalid : new String[]{"", "single", "com..example", "com.2bad", "com.example;true", "com.example\nname"})
            check(!Protocol.validPackage(invalid));
        check(Protocol.approvedBuild("V2171A", Protocol.BUILD, 35));
        check(!Protocol.approvedBuild("V2171A", "other", 35));
        Fixture f = new Fixture();
        f.status(); f.off(); check(f.writes == 0);
        f.on(); check("1".equals(f.mode) && PKG.equals(f.pkg) && f.saved != null);
        f.on(); f.status(); check(f.writes == 2);
        f.off(); check("0".equals(f.mode) && f.pkg == null && f.saved == null && f.writes == 4);
        f.pkg = ""; f.on(); f.off(); check("".equals(f.pkg));
        f.on(); f.mode = "0"; f.pkg = ""; int before = f.writes;
        f.off(); check(f.writes == before && f.saved == null);
        Fixture active = new Fixture(); active.secure = "1"; fails(active::on); check(active.writes == 0);
        Fixture wrongRoute = new Fixture(); wrongRoute.route = "未识别到媒体路由"; fails(wrongRoute::on); check(wrongRoute.writes == 0);
        Fixture bitpool = new Fixture(); bitpool.bitpool = "true"; fails(bitpool::on); check(bitpool.writes == 0);
        Fixture durable = new Fixture(); durable.failJournal = true; fails(durable::on); check(durable.writes == 0);
        Fixture partial = new Fixture(); partial.failMode = true; fails(partial::on);
        check("0".equals(partial.mode) && partial.pkg == null && partial.saved == null);
        Fixture uncertain = new Fixture(); uncertain.failAfterOn = true; fails(uncertain::on);
        check("0".equals(uncertain.mode) && uncertain.pkg == null && uncertain.saved == null && uncertain.writes == 4);
        Fixture stuck = new Fixture(); stuck.failAfterOn = true; stuck.failOff = true; fails(stuck::on);
        check("1".equals(stuck.mode) && PKG.equals(stuck.pkg) && stuck.saved != null);
        stuck.failOff = false; stuck.off(); check("0".equals(stuck.mode) && stuck.pkg == null && stuck.saved == null);
        Fixture unknown = new Fixture(); unknown.bitpool = ""; fails(unknown::on); check(unknown.writes == 0);
        Fixture takeover = new Fixture(); takeover.takeover = true; fails(takeover::on);
        check(takeover.writes == 1 && "com.example.other".equals(takeover.pkg) && takeover.saved != null);
        fails(takeover::off); check(takeover.writes == 1);
        Fixture interrupted = new Fixture(); interrupted.saved = new SceneController.Entry(PKG, null); interrupted.pkg = PKG;
        interrupted.off(); check(interrupted.writes == 1 && interrupted.pkg == null && interrupted.saved == null);
        System.out.println("PASS: package/build validation, read-only status, idempotency, rollback, takeover, interruption");
    }
    private interface Case { String run() throws Exception; }
    private static void fails(Case body) throws Exception {
        try { body.run(); } catch (IllegalStateException expected) { return; }
        throw new AssertionError("expected a rejected operation");
    }
    private static void check(boolean yes) { if (!yes) throw new AssertionError("condition failed"); }
}
