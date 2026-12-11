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
    static String run(Context app, int verb, String pkg) throws Exception {
        Shizuku.UserServiceArgs args = new Shizuku.UserServiceArgs(new ComponentName(app, SceneService.class))
                .processNameSuffix("scene").tag("scene-v1").version(1).daemon(false);
        CompletableFuture<IBinder> connection = new CompletableFuture<>();
        ServiceConnection callbacks = new ServiceConnection() {
            @Override public void onServiceConnected(ComponentName name, IBinder service) { connection.complete(service); }
            @Override public void onServiceDisconnected(ComponentName name) {
                connection.completeExceptionally(new IllegalStateException("Shizuku 服务已断开。"));
            }
        };
        try {
            Shizuku.bindUserService(args, callbacks);
            IBinder remote = connection.get(8, TimeUnit.SECONDS);
            SceneController controller = new SceneController((op, value) -> call(remote, op, value),
                    journal(app.getSharedPreferences("scene_journal", Context.MODE_PRIVATE)));
            return controller.perform(verb, pkg);
        } finally {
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
                if (!Protocol.validPackage(requested)) throw new IllegalStateException("本地回滚记录损坏。");
                return new SceneController.Entry(requested, prefs.getString("before", null));
            }
            public void save(SceneController.Entry entry) {
                if (!prefs.edit().putString("requested", entry.requested).putString("before", entry.beforePackage).commit()) {
                    throw new IllegalStateException("无法保存本地回滚记录，未写入系统。");
                }
            }
            public void clear() {
                if (!prefs.edit().clear().commit()) throw new IllegalStateException("无法清理本地回滚记录。");
            }
        };
    }
    private static String call(IBinder remote, int op, String value) throws Exception {
        Parcel data = Parcel.obtain(), reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(SceneService.DESCRIPTOR);
            data.writeInt(op); data.writeString(value);
            if (!remote.transact(SceneService.REQUEST, data, reply, 0)) throw new IllegalStateException("Shizuku 接口版本不匹配。");
            reply.readException();
            if (reply.readInt() != 0) throw new IllegalStateException("固件拒绝操作、用户不受支持或命令超时。");
            return reply.readString();
        } finally { reply.recycle(); data.recycle(); }
    }
    private SceneClient() {}
}
