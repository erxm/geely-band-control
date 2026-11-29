package com.otrong.carcontrol.phone;

import java.util.List;
import java.util.function.Consumer;

interface WearTransport {
    enum Availability { READY, MISSING_DEPENDENCY, MISSING_PERMISSION, UNAVAILABLE }

    record Session(ModuleRegistry.Wear transport, String node, long generation) {
        String confirmationKey() { return Long.toString(generation); }
    }

    interface Receiver {
        void onMessage(String node, byte[] data);
    }

    interface DiagnosticSink {
        void log(String title, String detail, boolean warning);
    }

    Availability probe();
    void connect();
    void send(String node, String text, Consumer<String> onFailure);
    void close();
    String status();
    List<String> connectedDevices();
}
