package com.netlimit.app;

import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;

/** Loopback SOCKS5 server (CONNECT + UDP ASSOCIATE) that paces traffic. Logs nothing. */
final class Proxy {
    final Bucket down = new Bucket(), up = new Bucket();
    private ServerSocket server;
    private ExecutorService pool;
    private ScheduledExecutorService timers;
    private final Set<Closeable> open = ConcurrentHashMap.newKeySet();

    int start() throws IOException {
        pool = Executors.newCachedThreadPool();
        timers = Executors.newScheduledThreadPool(1);
        server = new ServerSocket(0, 256, InetAddress.getByName("127.0.0.1"));
        pool.execute(() -> {
            while (!server.isClosed()) {
                try { Socket c = server.accept(); open.add(c); pool.execute(() -> handle(c)); }
                catch (IOException | RejectedExecutionException e) { return; }
            }
        });
        return server.getLocalPort();
    }

    void stop() {
        close(server);
        for (Closeable c : open) close(c);
        open.clear();
        if (pool != null) pool.shutdownNow();
        if (timers != null) timers.shutdownNow();
    }

    private void close(Closeable c) {
        if (c == null) return;
        open.remove(c);
        try { c.close(); } catch (Exception ignored) {}
    }

    private void handle(Socket c) {
        Socket remote = null;
        try {
            DataInputStream in = new DataInputStream(c.getInputStream());
            OutputStream out = c.getOutputStream();
            if (in.readUnsignedByte() != 5) return;
            in.readFully(new byte[in.readUnsignedByte()]);
            out.write(new byte[]{5, 0});
            in.readUnsignedByte();
            int cmd = in.readUnsignedByte();
            in.readUnsignedByte();
            int type = in.readUnsignedByte();
            InetAddress addr;
            if (type == 3) {
                byte[] n = new byte[in.readUnsignedByte()]; in.readFully(n);
                addr = InetAddress.getByName(new String(n));
            } else {
                byte[] a = new byte[type == 4 ? 16 : 4]; in.readFully(a);
                addr = InetAddress.getByAddress(a);
            }
            int port = in.readUnsignedShort();
            if (cmd == 1) {
                remote = new Socket();
                open.add(remote);
                if (port != 53) remote.setReceiveBufferSize(32768);
                try { remote.connect(new InetSocketAddress(addr, port), 20000); }
                catch (IOException e) { out.write(new byte[]{5, 5, 0, 1, 0,0,0,0, 0,0}); return; }
                remote.setTcpNoDelay(true); c.setTcpNoDelay(true);
                out.write(new byte[]{5, 0, 0, 1, 0,0,0,0, 0,0});
                final Socket r = remote;
                final boolean free = port == 53;
                Future<?> f = pool.submit(() -> pump(c, r, free ? null : up));
                pump(r, c, free ? null : down);
                f.get();
            } else if (cmd == 3) {
                udp(c, in, out);
            }
        } catch (Exception ignored) {
        } finally { close(c); close(remote); }
    }

    private void pump(Socket from, Socket to, Bucket b) {
        byte[] buf = new byte[16384];
        try {
            InputStream in = from.getInputStream();
            OutputStream out = to.getOutputStream();
            while (true) {
                int n = in.read(buf, 0, b == null ? buf.length : b.chunk(buf.length));
                if (n < 0) break;
                if (b != null) b.take(n);
                out.write(buf, 0, n);
            }
            to.shutdownOutput();
        } catch (Exception e) { close(from); close(to); }
    }

    private void udp(Socket ctl, InputStream ctlIn, OutputStream out) throws IOException {
        DatagramSocket local = new DatagramSocket(0, InetAddress.getByName("127.0.0.1"));
        DatagramSocket remote = new DatagramSocket();
        open.add(local); open.add(remote);
        int p = local.getLocalPort();
        out.write(new byte[]{5, 0, 0, 1, 127, 0, 0, 1, (byte) (p >> 8), (byte) p});
        final SocketAddress[] client = new SocketAddress[1];
        Lane upLane = new Lane(up), downLane = new Lane(down);
        Future<?> a = pool.submit(() -> {
            byte[] buf = new byte[65535];
            try {
                while (true) {
                    DatagramPacket d = new DatagramPacket(buf, buf.length);
                    local.receive(d);
                    client[0] = d.getSocketAddress();
                    int len = d.getLength();
                    if (len < 10 || buf[2] != 0) continue;
                    int t = buf[3], off = 4;
                    InetAddress to;
                    if (t == 1) { to = InetAddress.getByAddress(Arrays.copyOfRange(buf, 4, 8)); off = 8; }
                    else if (t == 4) { to = InetAddress.getByAddress(Arrays.copyOfRange(buf, 4, 20)); off = 20; }
                    else if (t == 3) { int l = buf[4] & 255; to = InetAddress.getByName(new String(buf, 5, l)); off = 5 + l; }
                    else continue;
                    int port = (buf[off] & 255) << 8 | buf[off + 1] & 255;
                    off += 2;
                    DatagramPacket o = new DatagramPacket(Arrays.copyOfRange(buf, off, len), len - off, to, port);
                    upLane.send(remote, o, port == 53);
                }
            } catch (Exception e) { close(ctl); }
        });
        Future<?> b = pool.submit(() -> {
            byte[] buf = new byte[65535];
            try {
                while (true) {
                    DatagramPacket d = new DatagramPacket(buf, buf.length);
                    remote.receive(d);
                    if (client[0] == null) continue;
                    ByteArrayOutputStream o = new ByteArrayOutputStream(d.getLength() + 22);
                    byte[] ip = d.getAddress().getAddress();
                    o.write(0); o.write(0); o.write(0); o.write(ip.length == 16 ? 4 : 1);
                    o.write(ip); o.write(d.getPort() >> 8); o.write(d.getPort());
                    o.write(buf, 0, d.getLength());
                    byte[] m = o.toByteArray();
                    downLane.send(local, new DatagramPacket(m, m.length, client[0]), d.getPort() == 53);
                }
            } catch (Exception e) { close(ctl); }
        });
        try { while (ctlIn.read() >= 0) {} }
        catch (IOException ignored) {}
        finally {
            close(local); close(remote);
            a.cancel(true); b.cancel(true);
            upLane.stop(); downLane.stop();
        }
    }

    /** Per-association delay queue; drops when more than 64 packets are waiting. */
    private final class Lane {
        final Bucket b;
        final ThreadPoolExecutor q = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(64), new ThreadPoolExecutor.DiscardPolicy());
        Lane(Bucket b) { this.b = b; }
        void send(DatagramSocket s, DatagramPacket p, boolean free) throws IOException {
            if (free) { s.send(p); return; }
            q.execute(() -> {
                try { b.take(p.getLength()); s.send(p); } catch (Exception ignored) {}
            });
        }
        void stop() { q.shutdownNow(); }
    }
}
