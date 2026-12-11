// SPDX-License-Identifier: Apache-2.0
package org.twsaudio.latency;

public final class DirectTileService extends LatencyTile {
    @Override BackendCoordinator.Mode mode() { return BackendCoordinator.Mode.DIRECT; }
    @Override String title() { return getString(R.string.tile_direct); }
}
