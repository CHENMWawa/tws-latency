// SPDX-License-Identifier: Apache-2.0
package org.twsaudio.latency;

import android.content.ComponentName;
import android.content.Context;
import android.content.ServiceConnection;
import android.content.SharedPreferences;
import android.os.IBinder;
import android.os.Parcel;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import rikka.shizuku.Shizuku;

final class SceneClient {
    static BackendState.Snapshot run(Context app, int verb, String pkg) throws Exception {
        Shizuku.UserServiceArgs args = new Shizuku.UserServiceArgs(new ComponentName(app, SceneService.class))
                .processNameSuffix("scene").tag("scene-v1").version(3).daemon(false);
        CompletableFuture<IBinder> connection = new CompletableFuture<>();
        ServiceConnection callbacks = new ServiceConnection() {
            @Override public void onServiceConnected(ComponentName name, IBinder service) { connection.complete(service); }
            @Override public void onServiceDisconnected(ComponentName name) {
                connection.completeExceptionally(new IllegalStateException("Shizuku 已断开"));
            }
        };
        try {
            Shizuku.bindUserService(args, callbacks);
            IBinder remote = connection.get(8, TimeUnit.SECONDS);
            SceneController controller = new SceneController((op, value) -> call(remote, op, value),
                    journal(app.getSharedPreferences("scene_journal", Context.MODE_PRIVATE)));
            return controller.perform(verb, pkg);
        } finally {
            // Shizuku 13.1.5 separates remote destruction from callback removal.
            try { Shizuku.unbindUserService(args, callbacks, true); } catch (RuntimeException ignored) {}
            try { Shizuku.unbindUserService(args, callbacks, false); } catch (RuntimeException ignored) {}
        }
    }

    static boolean hasJournal(Context c) {
        return c.getSharedPreferences("scene_journal", Context.MODE_PRIVATE).contains("requested");
    }
    private static SceneController.Journal journal(SharedPreferences prefs) {
        return new SceneController.Journal() {
            public SceneController.Entry get() {
                String requested = prefs.getString("requested", null);
                if (requested == null) return null;
                if (!Protocol.validPackage(requested)) throw new IllegalStateException("回滚记录损坏");
                // The first release only wrote scenes when the original mode was "0".
                String mode = prefs.getString("before_mode", "0");
                if ("null".equals(mode)) mode = null;
                if (!Protocol.inactiveMode(mode)) throw new IllegalStateException("回滚记录损坏");
                return new SceneController.Entry(requested, prefs.getString("before", null), mode);
            }
            public void save(SceneController.Entry entry) {
                if (!prefs.edit().putString("requested", entry.requested).putString("before", entry.beforePackage)
                        .putString("before_mode", entry.beforeMode == null ? "null" : entry.beforeMode).commit()) {
                    throw new IllegalStateException("无法保存回滚记录");
                }
            }
            public void clear() {
                if (!prefs.edit().clear().commit()) throw new IllegalStateException("无法清理回滚记录");
            }
        };
    }
    private static String call(IBinder remote, int op, String value) throws Exception {
        Parcel data = Parcel.obtain(), reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(SceneService.DESCRIPTOR);
            data.writeInt(op); data.writeString(value);
            if (!remote.transact(SceneService.REQUEST, data, reply, 0)) throw new IllegalStateException("Shizuku 接口不匹配");
            reply.readException();
            if (reply.readInt() != 0) throw new IllegalStateException("场景接口未响应");
            return reply.readString();
        } finally { reply.recycle(); data.recycle(); }
    }
    private SceneClient() {}
}
