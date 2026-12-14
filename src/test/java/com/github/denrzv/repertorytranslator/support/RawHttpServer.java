package com.github.denrzv.repertorytranslator.support;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/**
 * A loopback HTTP/1.1 server on a raw socket for transport behaviors a stub library cannot express: a slow or
 * huge body, an idle keep-alive connection closed by the server. It counts complete requests and body bytes
 * written, and records when a write first failed because the client went away.
 */
public final class RawHttpServer implements AutoCloseable {

    /** What the server does with one connection after reading one complete request. */
    @FunctionalInterface
    public interface Behavior {

        /** Returns whether to keep the connection open for another request. */
        boolean respond(int requestNumber, OutputStream out, RawHttpServer server) throws IOException,
                InterruptedException;
    }

    private final ServerSocket socket;
    private final Behavior behavior;
    private final AtomicInteger requests = new AtomicInteger();
    private final AtomicLong written = new AtomicLong();
    private final AtomicReference<Instant> clientGone = new AtomicReference<>();
    private final CountDownLatch gone = new CountDownLatch(1);
    private final List<Socket> connections = new CopyOnWriteArrayList<>();
    private final Thread acceptor;

    public RawHttpServer(Behavior behavior) throws IOException {
        this.socket = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
        this.behavior = behavior;
        this.acceptor = Thread.ofVirtual().start(this::accept);
    }

    public int port() {
        return socket.getLocalPort();
    }

    public int requests() {
        return requests.get();
    }

    public long written() {
        return written.get();
    }

    public Instant clientGone() {
        return clientGone.get();
    }

    public boolean awaitClientGone(long millis) throws InterruptedException {
        return gone.await(millis, java.util.concurrent.TimeUnit.MILLISECONDS);
    }

    /** Writes body bytes and counts them; a failed write records that the client went away. */
    public void write(OutputStream out, byte[] bytes) throws IOException {
        try {
            out.write(bytes);
            out.flush();
            written.addAndGet(bytes.length);
        } catch (IOException e) {
            if (clientGone.compareAndSet(null, Instant.now())) {
                gone.countDown();
            }
            throw e;
        }
    }

    public static byte[] head(int status, long contentLength, boolean keepAlive) {
        return ("HTTP/1.1 " + status + " OK\r\nContent-Type: application/json\r\nContent-Length: " + contentLength
                + "\r\nConnection: " + (keepAlive ? "keep-alive" : "close") + "\r\n\r\n")
                .getBytes(StandardCharsets.US_ASCII);
    }

    private void accept() {
        while (!socket.isClosed()) {
            try {
                Socket connection = socket.accept();
                connections.add(connection);
                Thread.ofVirtual().start(() -> serve(connection));
            } catch (IOException e) {
                return;
            }
        }
    }

    private void serve(Socket connection) {
        try (connection) {
            InputStream in = connection.getInputStream();
            OutputStream out = connection.getOutputStream();
            boolean open = true;
            while (open && readRequest(in)) {
                open = behavior.respond(requests.incrementAndGet(), out, this);
            }
        } catch (IOException e) {
            // the client went away; recorded by write
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** Reads one request with its Content-Length body; false at end of stream. */
    private static boolean readRequest(InputStream in) throws IOException {
        ByteArrayOutputStream head = new ByteArrayOutputStream();
        int matched = 0;
        byte[] end = {'\r', '\n', '\r', '\n'};
        while (matched < end.length) {
            int b = in.read();
            if (b < 0) {
                return false;
            }
            head.write(b);
            matched = b == end[matched] ? matched + 1 : (b == '\r' ? 1 : 0);
        }
        long length = 0;
        for (String line : head.toString(StandardCharsets.US_ASCII).split("\r\n")) {
            if (line.toLowerCase(Locale.ROOT).startsWith("content-length:")) {
                length = Long.parseLong(line.substring(line.indexOf(':') + 1).strip());
            }
        }
        return in.readNBytes((int) length).length == length;
    }

    @Override
    public void close() throws IOException {
        socket.close();
        for (Socket connection : connections) {
            connection.close();
        }
        acceptor.interrupt();
    }
}
