// SPDX-License-Identifier: Apache-2.0
package org.twsaudio.latency;

public final class DirectPolicyTest {
    private static void require(boolean condition, String description) {
        if (!condition) throw new AssertionError(description);
    }
    public static void main(String[] args) {
        DirectPolicy p = new DirectPolicy();
        require(!p.wants() && !p.mayEnter(), "opt in only");
        require(!p.needsPolling(true, true), "manual-only mode has no recurring poll");
        p.configure(DirectPolicy.REPAIR);
        require(!p.needsPolling(true, false) && p.needsPolling(true, true), "repair needs an owned request");
        p.configure(DirectPolicy.CONNECT);
        require(!p.needsPolling(true, false) && !p.needsPolling(true, true), "connect is event driven");
        require(p.mayEnter() && !p.mayRepair(), "connection starts once, without restoring lost flags");
        p.entered();
        require(!p.mayEnter(), "no loop if an attempt is not confirmed");
        p.routeChanged();
        require(p.mayEnter(), "new output can start");
        p.configure(DirectPolicy.CONNECT | DirectPolicy.REPAIR);
        require(!p.needsPolling(true, false) && p.needsPolling(true, true), "connect plus repair watches only an owner");
        p.configure(DirectPolicy.ALWAYS);
        require(!p.needsPolling(false, false) && p.needsPolling(true, false), "always watches an available output");
        require(p.mayEnter() && p.mayRepair(), "always-on both enters and restores");
        p.pause(true);
        require(!p.needsPolling(true, true), "pausing stops recurring checks");
        p.routeChanged();
        p.configure(DirectPolicy.ALWAYS | DirectPolicy.APPS);
        p.foreground(true, 10);
        require(!p.mayEnter() && !p.mayRepair() && !p.wants(), "manual off wins even after a new route or foreground match");
        p.pause(false);
        require(p.mayEnter(), "explicit resume");

        p = new DirectPolicy();
        p.configure(DirectPolicy.APPS | DirectPolicy.REPAIR);
        require(!p.needsPolling(false, false) && p.needsPolling(true, false), "check foreground only with output");
        require(!p.mayEnter() && !p.mayRepair(), "repair alone cannot start an inactive request");
        p.foreground(true, 100);
        require(p.mayEnter() && p.mayRepair(), "matching app enables and can recover");
        p.foreground(false, 200);
        require(!p.wants(), "leaving target restores original mode");
        p.foreground(true, 300);
        p.expire(300 + DirectPolicy.FOREGROUND_TTL);
        require(!p.wants(), "stale foreground status cannot keep ownership");
        p.manualOn();
        require(p.wants() && p.mayRepair() && !p.mayEnter(), "manual on can be repaired when app leaves");
        p.forgetManual();
        require(!p.wants(), "a disconnected manual device does not enable another device");
        p.configure(DirectPolicy.ALWAYS | DirectPolicy.APPS);
        p.foreground(false, 400);
        require(p.wants(), "other matching automation rule wins over app exit");
        for (boolean closing : new boolean[] {false, true}) {
            var inFlight = DirectPolicy.transition(closing, false, "SBC");
            var expired = DirectPolicy.transition(closing, true, "SBC");
            require(inFlight.state == BackendState.PENDING && expired.state == BackendState.FAILED
                    && expired.action == Protocol.OFF && !expired.active(), "timeout ends pending without losing recovery action");
        }
        long deadline = 100 + DirectPolicy.SWITCH_TIMEOUT;
        require(DirectPolicy.inFlight(false, deadline - 1, deadline), "do not duplicate an unconfirmed write before the deadline");
        require(!DirectPolicy.inFlight(true, deadline - 1, deadline), "a confirmed write is no longer in flight");
        require(!DirectPolicy.inFlight(false, deadline, deadline), "deadline is inclusive");
        require(DirectPolicy.shouldProbe(deadline - 1, false, false, 0, 100, false), "also watch an unowned firmware pending flag");
        require(!DirectPolicy.shouldProbe(deadline, false, false, 0, 100, false), "stuck firmware flag does not cause unbounded fast polling");
        require(DirectPolicy.shouldProbe(deadline, true, true, 0, 0, true), "verify lost-route cleanup after a debounce");
        System.out.println("PASS: event-driven connection, demand-based polling, LSPosed opt-in, one-shot connection, always-on, foreground leave/expiry, repair, manual override, bounded switch and firmware pending");
    }
}