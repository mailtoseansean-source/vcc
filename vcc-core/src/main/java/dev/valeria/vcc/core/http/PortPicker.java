package dev.valeria.vcc.core.http;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;

/** Finds the first loopback port in a range that nothing is listening on. */
public final class PortPicker {
    private PortPicker() {}

    public static int pick(int first, int lastInclusive) throws IOException {
        for (int p = first; p <= lastInclusive; p++) {
            try (ServerSocket s = new ServerSocket()) {
                s.setReuseAddress(false);
                s.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), p));
                return p;
            } catch (IOException busy) {
                // try the next one
            }
        }
        throw new IOException("No free port between " + first + " and " + lastInclusive);
    }
}
