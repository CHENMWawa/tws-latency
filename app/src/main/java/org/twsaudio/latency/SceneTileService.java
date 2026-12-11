// SPDX-License-Identifier: Apache-2.0
package org.twsaudio.latency;

public final class SceneTileService extends LatencyTile {
    @Override BackendCoordinator.Mode mode() { return BackendCoordinator.Mode.SCENE; }
    @Override String title() { return getString(R.string.tile_scene); }
}
