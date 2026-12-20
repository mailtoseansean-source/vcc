package dev.valeria.vcc.core.http;

import org.junit.Test;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;

import static org.junit.Assert.*;

public class PortPickerTest {
    private static ServerSocket bindAny() throws IOException {
        ServerSocket s = new ServerSocket();
        s.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0));
        return s;
    }

    @Test
    public void skipsBusyPort() throws Exception {
        try (ServerSocket busy = bindAny()) {
            int p = busy.getLocalPort();
            int picked = PortPicker.pick(p, p + 3);
            assertNotEquals(p, picked);
            assertTrue(picked > p && picked <= p + 3);
        }
    }

    @Test(expected = IOException.class)
    public void allBusyThrows() throws Exception {
        try (ServerSocket busy = bindAny()) {
            int p = busy.getLocalPort();
            PortPicker.pick(p, p);
        }
    }
}
