// SPDX-License-Identifier: Apache-2.0
package org.twsaudio.latency;

import android.app.PendingIntent;
import android.content.Intent;
import android.os.Build;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;
import android.widget.Toast;

/** Passive tiles: query afresh each time the shade starts listening. */
public abstract class LatencyTile extends TileService {
    static final String OPEN_MODE = Protocol.APP + ".OPEN_MODE";
    private BackendCoordinator backend;
    private boolean listening, destroyed;
    private final Runnable observer = this::render;
    abstract BackendCoordinator.Mode mode();
    abstract String title();

    @Override public void onCreate() {
        super.onCreate();
        backend = BackendCoordinator.get(this);
    }
    @Override public void onStartListening() {
        super.onStartListening();
        listening = true;
        backend.observe(observer, this::mode);
        backend.refresh(mode());
        render();
    }
    @Override public void onStopListening() {
        listening = false;
        backend.remove(observer);
        super.onStopListening();
    }
    @Override public void onDestroy() {
        destroyed = true;
        backend.remove(observer);
        super.onDestroy();
    }
    @Override public void onClick() {
        super.onClick();
        if (isLocked()) unlockAndRun(this::toggle);
        else toggle();
    }
    private void toggle() {
        if (destroyed) return;
        if (mode() == BackendCoordinator.Mode.SCENE) {
            BackendState.Snapshot prerequisite = BackendCoordinator.scenePrerequisite();
            if (prerequisite != null && prerequisite.needsSetup()) { openSetup(); return; }
        }
        backend.toggle(mode(), reply -> {
            if (destroyed || reply.detail == null || reply.detail.isEmpty()) return;
            if (!reply.active() && reply.state != BackendState.OFF && reply.state != BackendState.PENDING)
                Toast.makeText(this, reply.detail, Toast.LENGTH_SHORT).show();
        });
    }
    private void openSetup() {
        Intent i = new Intent(this, MainActivity.class).putExtra(OPEN_MODE, mode().name())
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(PendingIntent.getActivity(this, mode().ordinal() + 100, i,
                    PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));
        } else startLegacy(i);
    }
    @SuppressWarnings("deprecation") private void startLegacy(Intent intent) { startActivityAndCollapse(intent); }
    private void render() {
        if (!listening) return;
        Tile tile = getQsTile();
        if (tile == null) return;
        BackendState.Snapshot snapshot = backend.state(mode());
        // INACTIVE remains clickable for setup, errors, and a fresh retry. Never highlight an unconfirmed request.
        tile.setState(snapshot.active() ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
        tile.setLabel(title());
        tile.setSubtitle(snapshot.state.title);
        tile.setStateDescription(snapshot.state.title);
        tile.updateTile();
    }
}
