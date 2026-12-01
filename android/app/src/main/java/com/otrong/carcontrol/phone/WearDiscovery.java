package com.otrong.carcontrol.phone;

/** Controls Vela polling while the passive Watch listener remains available. */
final class WearDiscovery {
    private boolean preferWatch;
    private boolean watchConnected;

    WearDiscovery(boolean preferWatch) {
        this.preferWatch = preferWatch;
    }

    boolean prefersWatch() { return preferWatch; }

    boolean updateConnections(boolean watch, boolean vela) {
        // Check for Vela when Watch first takes over or the last working Watch disconnects.
        boolean watchTookOver = watch && !preferWatch;
        boolean watchDisconnected = !watch && watchConnected && preferWatch;
        watchConnected = watch;
        if (vela) preferWatch = false;
        else if (watch) preferWatch = true;
        return !vela && (watchTookOver || watchDisconnected);
    }

    boolean shouldRunVela(boolean discovering, boolean authorizing) {
        return !preferWatch || discovering || authorizing;
    }
}
