package dev.valeria.vcc.workbench.sandbox;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.Assert.*;

public class RelayTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    @Test public void bytesFlowBothWaysThroughBothHalves() throws Exception {
        try (ServerSocket fakeServer = new ServerSocket(0, 5, InetAddress.getLoopbackAddress())) {
            Thread echo = new Thread(() -> {
                try (Socket s = fakeServer.accept()) {
                    DataInputStream in = new DataInputStream(s.getInputStream());
                    DataOutputStream out = new DataOutputStream(s.getOutputStream());
                    int n = in.readInt();
                    out.writeInt(n * 2);
                    out.flush();
                } catch (Exception ignored) {
                    // test ends
                }
            });
            echo.start();
            Path sock = tmp.getRoot().toPath().resolve(Relay.SOCKET_NAME);
            Thread inside = new Thread(() -> {
                try {
                    Relay.main(new String[]{sock.toString(), String.valueOf(fakeServer.getLocalPort())});
                } catch (Exception ignored) {
                    // stopped
                }
            });
            inside.setDaemon(true);
            inside.start();
            for (int i = 0; i < 50 && !Files.exists(sock); i++) Thread.sleep(50);
            int port;
            try (ServerSocket probe = new ServerSocket(0)) {
                port = probe.getLocalPort();
            }
            try (Relay.Outside outside = new Relay.Outside(port, sock);
                 Socket client = new Socket(InetAddress.getLoopbackAddress(), port)) {
                new DataOutputStream(client.getOutputStream()).writeInt(21);
                assertEquals(42, new DataInputStream(client.getInputStream()).readInt());
            }
        }
    }
}
