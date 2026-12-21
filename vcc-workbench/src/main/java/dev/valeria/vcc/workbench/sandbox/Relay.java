package dev.valeria.vcc.workbench.sandbox;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.StandardProtocolFamily;
import java.net.UnixDomainSocketAddress;
import java.nio.ByteBuffer;
import java.nio.channels.ServerSocketChannel;
import java.nio.channels.SocketChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.Semaphore;

/**
 * Lets Sean's Minecraft client reach a test server inside its sandbox. Windows blocks localhost connections into an
 * AppContainer, but a socket FILE in the server's own folder works, and so does localhost inside one sandbox:
 *
 * <pre>
 *   Minecraft client --TCP 127.0.0.1:25565--> helper (Outside) --socket file--> relay in the server's sandbox (Inside)
 *                                                                               --TCP 127.0.0.1:25566--> Paper
 * </pre>
 *
 * Both halves only copy bytes. Nothing is parsed or logged, so nothing a plugin sends can steer the helper.
 * Outside listens on 127.0.0.1 only and allows a few connections at a time.
 */
public final class Relay {
    public static final int CLIENT_PORT = 25565, SERVER_PORT = 25566, MAX_CONNECTIONS = 8;
    public static final String SOCKET_NAME = ".vcc-relay.sock";

    private Relay() {}

    /** Inside the sandbox: {@code java -cp helper.jar dev.valeria.vcc.workbench.sandbox.Relay <socket file> <server port>}. */
    public static void main(String[] a) throws Exception {
        Path sock = Path.of(a[0]);
        int port = Integer.parseInt(a[1]);
        Files.deleteIfExists(sock);
        Semaphore slots = new Semaphore(MAX_CONNECTIONS);
        try (ServerSocketChannel ss = ServerSocketChannel.open(StandardProtocolFamily.UNIX)) {
            ss.bind(UnixDomainSocketAddress.of(sock));
            System.out.println("RELAY READY " + sock);
            while (true) {
                SocketChannel unix = ss.accept();
                if (!slots.tryAcquire()) {
                    unix.close();
                    continue;
                }
                Thread t = new Thread(() -> {
                    try (unix; SocketChannel tcp = SocketChannel.open(new InetSocketAddress(InetAddress.getLoopbackAddress(), port))) {
                        bridge(unix, tcp);
                    } catch (IOException ignored) {
                        // the server or the client went away
                    } finally {
                        slots.release();
                    }
                }, "relay-in");
                t.setDaemon(true);
                t.start();
            }
        }
    }

    /** Copies both ways until either side closes. */
    static void bridge(SocketChannel a, SocketChannel b) throws IOException {
        Thread back = new Thread(() -> copy(b, a), "relay-back");
        back.setDaemon(true);
        back.start();
        copy(a, b);
        try {
            back.join(30_000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static void copy(SocketChannel from, SocketChannel to) {
        ByteBuffer buf = ByteBuffer.allocate(64 * 1024);
        try {
            while (from.read(buf) >= 0) {
                buf.flip();
                while (buf.hasRemaining()) to.write(buf);
                buf.clear();
            }
        } catch (IOException ignored) {
            // closed
        } finally {
            try {
                to.shutdownOutput();
            } catch (IOException ignored) {
                // already closed
            }
        }
    }

    /** The helper's half: 127.0.0.1:CLIENT_PORT to the socket file. Close it to stop. */
    public static final class Outside implements AutoCloseable {
        private final ServerSocketChannel server;
        private final Thread acceptor;
        private final Semaphore slots = new Semaphore(MAX_CONNECTIONS);

        public Outside(int port, Path sock) throws IOException {
            server = ServerSocketChannel.open();
            server.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), port));
            acceptor = new Thread(() -> {
                while (server.isOpen()) {
                    try {
                        SocketChannel client = server.accept();
                        if (!slots.tryAcquire()) {
                            client.close();
                            continue;
                        }
                        Thread t = new Thread(() -> {
                            try (client; SocketChannel unix = SocketChannel.open(UnixDomainSocketAddress.of(sock))) {
                                bridge(client, unix);
                            } catch (IOException ignored) {
                                // relay or client went away
                            } finally {
                                slots.release();
                            }
                        }, "relay-out");
                        t.setDaemon(true);
                        t.start();
                    } catch (IOException e) {
                        return; // closed
                    }
                }
            }, "relay-accept");
            acceptor.setDaemon(true);
            acceptor.start();
        }

        @Override public void close() throws IOException {
            server.close();
        }
    }
}
