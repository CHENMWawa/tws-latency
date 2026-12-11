// SPDX-License-Identifier: Apache-2.0
package org.twsaudio.latency;

import android.content.Context;
import android.os.Binder;
import android.os.Build;
import android.os.Parcel;
import android.os.Process;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Non-daemon Shizuku UserService. Not an exported Android component, no generic shell endpoint. */
public final class SceneService extends Binder {
    static final String DESCRIPTOR = Protocol.APP + ".ScenePortV1";
    static final int REQUEST = FIRST_CALL_TRANSACTION;
    private static final Pattern ROUTE = Pattern.compile("type:0x80\\b.*?name:iQOO TWS 2\\b.*?codec:\\s*([0-9a-fA-F]+)");
    private final int owner;

    public SceneService(Context context) throws Exception {
        owner = context.getPackageManager().getPackageUid(Protocol.APP, 0);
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
        if (!Protocol.approvedBuild(Build.MODEL, Build.DISPLAY, Build.VERSION.SDK_INT)
                || !"0".equals(cmd(false, "/system/bin/am", "get-current-user"))) throw new IllegalStateException();
        switch (op) {
            case SceneController.READ_MODE: return get("system", Protocol.MODE);
            case SceneController.READ_PACKAGE: return get("system", Protocol.GAME);
            case SceneController.READ_SECURE: return get("secure", Protocol.MODE);
            case SceneController.READ_BITPOOL: return cmd(false, "/system/bin/getprop", "persist.bluetooth.enablebitpool");
            case SceneController.READ_ROUTE: return cmd(true, "/system/bin/dumpsys", "audio");
            case SceneController.PUT_MODE:
                if (!"0".equals(arg) && !"1".equals(arg)) throw new IllegalArgumentException();
                return settings("put", "system", Protocol.MODE, arg);
            case SceneController.PUT_PACKAGE:
                if (!"".equals(arg) && !Protocol.validPackage(arg)) throw new IllegalArgumentException();
                return settings("put", "system", Protocol.GAME, arg);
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
        return cmd(false, argv);
    }
    private static String cmd(boolean route, String... argv) throws Exception {
        String[] command = Arrays.copyOf(new String[]{"/system/bin/timeout", "-k", "1", "3"}, argv.length + 4);
        System.arraycopy(argv, 0, command, 4, argv.length);
        java.lang.Process p = new ProcessBuilder(command).redirectErrorStream(true).start();
        String result = route ? "未识别到媒体路由" : "";
        try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
            String line; int count = 0;
            while ((line = r.readLine()) != null) {
                if (route) {
                    Matcher match = ROUTE.matcher(line);
                    if (match.find()) {
                        String codec = match.group(1);
                        if ("1f000000".equalsIgnoreCase(codec)) result = "SBC";
                        else if ("23000000".equalsIgnoreCase(codec)) result = "LDAC";
                        else if ("0".equals(codec)) result = "未识别到媒体路由";
                        else result = "其他编码";
                    }
                } else {
                    if (count++ > 0 || line.length() > 256) throw new IllegalStateException();
                    result = line;
                }
            }
            if (p.waitFor() != 0) throw new IllegalStateException();
            return result;
        } finally { p.destroy(); }
    }
}
