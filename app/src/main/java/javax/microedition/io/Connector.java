// @version 1.0.0
package javax.microedition.io;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URL;

public class Connector {
    public static final int READ = 1;
    public static final int WRITE = 2;
    public static final int READ_WRITE = READ | WRITE;

    private Connector() {}

    public static Connection open(String name) throws IOException {
        return open(name, READ_WRITE, false);
    }

    public static Connection open(String name, int mode) throws IOException {
        return open(name, mode, false);
    }

    public static Connection open(String name, int mode, boolean timeouts) throws IOException {
        if (name == null) throw new IllegalArgumentException("Null URI");
        if (name.startsWith("http://") || name.startsWith("https://")) {
            return new HttpConnImpl(name);
        }
        if (name.startsWith("socket://")) {
            return new SocketConnImpl(name, timeouts);
        }
        throw new ConnectionNotFoundException("Unsupported protocol: " + name);
    }

    public static DataInputStream openDataInputStream(String name) throws IOException {
        return new DataInputStream(openInputStream(name));
    }

    public static DataOutputStream openDataOutputStream(String name) throws IOException {
        return new DataOutputStream(openOutputStream(name));
    }

    public static InputStream openInputStream(String name) throws IOException {
        Connection c = open(name, READ);
        if (c instanceof InputConnection) return ((InputConnection) c).openInputStream();
        throw new IOException("Not an InputConnection");
    }

    public static OutputStream openOutputStream(String name) throws IOException {
        Connection c = open(name, WRITE);
        if (c instanceof OutputConnection) return ((OutputConnection) c).openOutputStream();
        throw new IOException("Not an OutputConnection");
    }

    private static final class HttpConnImpl implements HttpConnection {
        private final URL url;
        private final HttpURLConnection conn;

        HttpConnImpl(String raw) throws IOException {
            this.url = new URL(raw);
            this.conn = (HttpURLConnection) this.url.openConnection();
        }

        @Override public String getURL() { return url.toString(); }
        @Override public String getProtocol() { return url.getProtocol(); }
        @Override public String getHost() { return url.getHost(); }
        @Override public String getFile() { return url.getFile(); }
        @Override public String getRef() { return url.getRef(); }
        @Override public String getQuery() { return url.getQuery(); }
        @Override public int getPort() { return url.getPort(); }
        @Override public String getRequestMethod() { return conn.getRequestMethod(); }
        @Override public void setRequestMethod(String method) throws IOException { conn.setRequestMethod(method); }
        @Override public String getRequestProperty(String key) { return conn.getRequestProperty(key); }
        @Override public void setRequestProperty(String key, String value) { conn.setRequestProperty(key, value); }
        @Override public int getResponseCode() throws IOException { return conn.getResponseCode(); }
        @Override public String getResponseMessage() throws IOException { return conn.getResponseMessage(); }
        @Override public long getExpiration() { return conn.getExpiration(); }
        @Override public long getDate() { return conn.getDate(); }
        @Override public long getLastModified() { return conn.getLastModified(); }
        @Override public String getHeaderField(String name) { return conn.getHeaderField(name); }
        @Override public int getHeaderFieldInt(String name, int def) { return conn.getHeaderFieldInt(name, def); }
        @Override public long getHeaderFieldDate(String name, long def) { return conn.getHeaderFieldDate(name, def); }
        @Override public String getHeaderField(int n) { return conn.getHeaderField(n); }
        @Override public String getHeaderFieldKey(int n) { return conn.getHeaderFieldKey(n); }
        @Override public String getType() { return conn.getContentType(); }
        @Override public String getEncoding() { return conn.getContentEncoding(); }
        @Override public long getLength() { return conn.getContentLength(); }
        @Override public InputStream openInputStream() throws IOException { return conn.getInputStream(); }
        @Override public DataInputStream openDataInputStream() throws IOException { return new DataInputStream(openInputStream()); }
        @Override public OutputStream openOutputStream() throws IOException { conn.setDoOutput(true); return conn.getOutputStream(); }
        @Override public DataOutputStream openDataOutputStream() throws IOException { return new DataOutputStream(openOutputStream()); }
        @Override public void close() { conn.disconnect(); }
    }

    private static final class SocketConnImpl implements SocketConnection {
        private final Socket socket;

        SocketConnImpl(String raw, boolean timeouts) throws IOException {
            String hostPort = raw.substring("socket://".length());
            int slash = hostPort.indexOf('/');
            if (slash >= 0) hostPort = hostPort.substring(0, slash);
            int semi = hostPort.indexOf(';');
            if (semi >= 0) hostPort = hostPort.substring(0, semi);
            int colon = hostPort.lastIndexOf(':');
            if (colon <= 0 || colon >= hostPort.length() - 1) {
                throw new IllegalArgumentException("Invalid socket URI: " + raw);
            }
            String host = hostPort.substring(0, colon).trim();
            int port = Integer.parseInt(hostPort.substring(colon + 1).trim());
            this.socket = new Socket();
            this.socket.connect(new InetSocketAddress(host, port), 15000);
            if (timeouts) {
                this.socket.setSoTimeout(15000);
            }
        }

        @Override public InputStream openInputStream() throws IOException { return socket.getInputStream(); }
        @Override public DataInputStream openDataInputStream() throws IOException { return new DataInputStream(openInputStream()); }
        @Override public OutputStream openOutputStream() throws IOException { return socket.getOutputStream(); }
        @Override public DataOutputStream openDataOutputStream() throws IOException { return new DataOutputStream(openOutputStream()); }
        @Override public void close() throws IOException { socket.close(); }

        @Override
        public void setSocketOption(byte option, int value) throws IllegalArgumentException, IOException {
            switch (option) {
                case DELAY: socket.setTcpNoDelay(value != 0); break;
                case LINGER: socket.setSoLinger(value >= 0, Math.max(0, value)); break;
                case KEEPALIVE: socket.setKeepAlive(value != 0); break;
                case RCVBUF: socket.setReceiveBufferSize(value); break;
                case SNDBUF: socket.setSendBufferSize(value); break;
                default: throw new IllegalArgumentException("Unknown option: " + option);
            }
        }

        @Override
        public int getSocketOption(byte option) throws IllegalArgumentException, IOException {
            switch (option) {
                case DELAY: return socket.getTcpNoDelay() ? 1 : 0;
                case LINGER: return socket.getSoLinger();
                case KEEPALIVE: return socket.getKeepAlive() ? 1 : 0;
                case RCVBUF: return socket.getReceiveBufferSize();
                case SNDBUF: return socket.getSendBufferSize();
                default: throw new IllegalArgumentException("Unknown option: " + option);
            }
        }

        @Override public String getLocalAddress() { return socket.getLocalAddress() != null ? socket.getLocalAddress().getHostAddress() : "127.0.0.1"; }
        @Override public int getLocalPort() { return socket.getLocalPort(); }
        @Override public String getAddress() { return socket.getInetAddress() != null ? socket.getInetAddress().getHostAddress() : ""; }
        @Override public int getPort() { return socket.getPort(); }
    }
}
