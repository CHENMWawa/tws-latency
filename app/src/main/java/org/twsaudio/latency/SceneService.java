// SPDX-License-Identifier: Apache-2.0
package org.twsaudio.latency;

import android.content.Context;
import android.os.Binder;
import android.os.Parcel;
import android.os.Process;
import android.os.UserHandle;
import android.os.UserManager;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

/** Non-daemon Shizuku UserService. Not an exported Android component, no generic shell endpoint. */
public final class SceneService extends Binder {
    static final String DESCRIPTOR = Protocol.APP + ".ScenePortV1";
    static final int REQUEST = FIRST_CALL_TRANSACTION;
    private final int owner;
    private final UserManager users;

    public SceneService(Context context) throws Exception {
        owner = context.getPackageManager().getPackageUid(Protocol.APP, 0);
        if (owner < Process.FIRST_APPLICATION_UID || !UserHandle.getUserHandleForUid(owner).equals(UserHandle.getUserHandleForUid(0)))
            throw new SecurityException("Scene service requires the device owner user");
        users = context.getSystemService(UserManager.class);
        attachInterface(null, DESCRIPTOR);
    }

    @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) {
        if (code == INTERFACE_TRANSACTION && reply != null) { reply.writeString(DESCRIPTOR); return true; }
        if (code == 16777115) { // Shizuku UserService destroy convention
            int caller = Binder.getCallingUid();
            if (caller == owner || caller == 0 || caller == 2000) Process.killProcess(Process.myPid());
            return true;
        }
        if (code != REQUEST || reply == null) return false;
        data.enforceInterface(DESCRIPTOR);
        if (Binder.getCallingUid() != owner) throw new SecurityException("Not the owning app");
        int op = data.readInt();
        String arg = data.readString();
        data.enforceNoDataAvail();
        String result;
        try { result = run(op, arg); }
        catch (Exception e) { reply.writeNoException(); reply.writeInt(1); return true; }
        reply.writeNoException(); reply.writeInt(0); reply.writeString(result); return true;
    }

    private synchronized String run(int op, String arg) throws Exception {
        // These settings and the rollback journal still belong to the device owner.
        if (!users.isUserForeground()) throw new IllegalStateException();
        switch (op) {
            case SceneController.READ_MODE: return get("system", Protocol.MODE);
            case SceneController.READ_PACKAGE: return get("system", Protocol.GAME);
            case SceneController.READ_SECURE: return get("secure", Protocol.MODE);
            case SceneController.READ_BITPOOL: return cmd("/system/bin/getprop", "persist.bluetooth.enablebitpool");
            case SceneController.PUT_MODE:
                if (!"".equals(arg) && !"0".equals(arg) && !"1".equals(arg)) throw new IllegalArgumentException();
                return settings("put", "system", Protocol.MODE, arg);
            case SceneController.PUT_PACKAGE:
                if (!"".equals(arg) && !Protocol.validPackage(arg)) throw new IllegalArgumentException();
                return settings("put", "system", Protocol.GAME, arg);
            case SceneController.DELETE_MODE: return settings("delete", "system", Protocol.MODE);
            case SceneController.DELETE_PACKAGE: return settings("delete", "system", Protocol.GAME);
            default: throw new IllegalArgumentException();
        }
    }
    private static String get(String ns, String name) throws Exception {
        String out = settings("get", ns, name);
        return "null".equals(out) ? null : out;
    }
    private static String settings(String... args) throws Exception {
        String[] argv = new String[3 + args.length];
        argv[0] = "/system/bin/settings"; argv[1] = "--user"; argv[2] = "0";
        System.arraycopy(args, 0, argv, 3, args.length);
        return cmd(argv);
    }
    private static String cmd(String... argv) throws Exception {
        java.lang.Process p = new ProcessBuilder(argv).redirectErrorStream(true).start();
        try {
            // Fixed commands have small text responses. Bound execution even if the provider hangs.
            if (!p.waitFor(4, TimeUnit.SECONDS) || p.exitValue() != 0) throw new IllegalStateException();
            try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                String line = r.readLine();
                if (r.readLine() != null) throw new IllegalStateException();
                return line == null ? "" : line;
            }
        } finally { if (p.isAlive()) p.destroyForcibly(); }
    }
}
