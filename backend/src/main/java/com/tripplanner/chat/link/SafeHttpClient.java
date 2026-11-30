package com.tripplanner.chat.link;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.function.Predicate;
import java.util.zip.GZIPInputStream;
import javax.net.ssl.SNIHostName;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/**
 * HTTP GET tối giản, an toàn cho link preview (docs/sdd-trip-chat.md 4.3). Mỗi bước (kể cả mỗi redirect) qua
 * {@link SafeUrl}, rồi mở socket THẲNG tới IP đã kiểm (Host và SNI giữ tên miền gốc, chứng chỉ vẫn được kiểm theo tên
 * miền) nên DNS đổi giữa chừng cũng không trỏ được vào mạng nội bộ. Không cookie, không gửi dữ liệu người dùng.
 * <p>Tự viết thay vì dùng HttpClient của JDK vì JDK không cho chọn IP kết nối mà vẫn giữ SNI / Host.
 */
public class SafeHttpClient {

    public record Response(int status, String contentType, byte[] body, URI finalUri) {
    }

    static final String USER_AGENT = "TripPlanner/1.0 (link preview)";
    private static final int CONNECT_TIMEOUT_MS = 2000;
    private static final int READ_TIMEOUT_MS = 3000;
    private static final long TOTAL_TIMEOUT_MS = 8000;
    private static final int MAX_REDIRECTS = 3;
    private static final int MAX_HEADER_BYTES = 32 * 1024;

    private final SafeUrl.Resolver resolver;

    public SafeHttpClient(SafeUrl.Resolver resolver) {
        this.resolver = resolver;
    }

    /**
     * @param maxBytes   giới hạn thân trả về
     * @param truncateOk true: quá giới hạn thì cắt (HTML: thẻ og nằm đầu trang); false: quá giới hạn là lỗi (ảnh)
     * @param accept     kiểm Content-Type (đã viết thường, bỏ tham số) trước khi đọc thân
     */
    public Response get(URI uri, int maxBytes, boolean truncateOk, Predicate<String> accept)
            throws IOException, SafeUrl.UnsafeUrlException {
        long deadline = System.currentTimeMillis() + TOTAL_TIMEOUT_MS;
        URI current = uri;
        for (int hop = 0; hop <= MAX_REDIRECTS; hop++) {
            SafeUrl.Target target = SafeUrl.check(current, resolver);
            Raw raw = exchange(target, maxBytes, truncateOk, accept, deadline);
            if (raw.location != null && raw.status >= 300 && raw.status < 400) {
                current = current.resolve(raw.location.trim().replace(" ", "%20"));
                continue;
            }
            return new Response(raw.status, raw.contentType, raw.body, current);
        }
        throw new IOException("Quá nhiều lần chuyển hướng");
    }

    private record Raw(int status, String contentType, String location, byte[] body) {
    }

    private Raw exchange(SafeUrl.Target t, int maxBytes, boolean truncateOk, Predicate<String> accept, long deadline)
            throws IOException {
        Socket plain = new Socket();
        try (plain) {
            plain.connect(new InetSocketAddress(t.address(), t.port()), CONNECT_TIMEOUT_MS);
            plain.setSoTimeout(READ_TIMEOUT_MS);
            Socket socket = plain;
            if (t.https()) {
                SSLSocket ssl = (SSLSocket) ((SSLSocketFactory) SSLSocketFactory.getDefault())
                        .createSocket(plain, t.host(), t.port(), true);
                SSLParameters params = ssl.getSSLParameters();
                params.setEndpointIdentificationAlgorithm("HTTPS");   // kiểm chứng chỉ theo tên miền gốc
                if (!t.host().contains(":") && !t.host().matches("[0-9.]+")) {
                    params.setServerNames(List.of(new SNIHostName(t.host())));   // SNI không nhận IP
                }
                ssl.setSSLParameters(params);
                ssl.startHandshake();
                socket = ssl;
            }
            final Socket conn = socket;
            try (conn) {
                writeRequest(conn.getOutputStream(), t);
                return readResponse(conn.getInputStream(), maxBytes, truncateOk, accept, deadline);
            }
        }
    }

    private static void writeRequest(OutputStream out, SafeUrl.Target t) throws IOException {
        URI u = t.uri();
        String path = u.getRawPath() == null || u.getRawPath().isEmpty() ? "/" : u.getRawPath();
        if (u.getRawQuery() != null) {
            path += "?" + u.getRawQuery();
        }
        // Ký tự ngoài ASCII trong đường dẫn: mã hóa theo URI chuẩn
        path = URI.create("http://x" + path).toASCIIString().substring("http://x".length());
        boolean defaultPort = t.port() == (t.https() ? 443 : 80);
        String host = t.host().contains(":") ? "[" + t.host() + "]" : t.host();
        String request = "GET " + path + " HTTP/1.1\r\n"
                + "Host: " + host + (defaultPort ? "" : ":" + t.port()) + "\r\n"
                + "User-Agent: " + USER_AGENT + "\r\n"
                + "Accept: text/html,application/xhtml+xml,application/json,image/*;q=0.8,*/*;q=0.5\r\n"
                + "Accept-Language: vi,en;q=0.8\r\n"
                + "Accept-Encoding: gzip\r\n"
                + "Connection: close\r\n\r\n";
        out.write(request.getBytes(StandardCharsets.US_ASCII));
        out.flush();
    }

    private static Raw readResponse(InputStream in, int maxBytes, boolean truncateOk, Predicate<String> accept,
                                    long deadline) throws IOException {
        String statusLine = readLine(in, MAX_HEADER_BYTES);
        String[] parts = statusLine.split(" ", 3);
        if (parts.length < 2 || !parts[0].startsWith("HTTP/1.")) {
            throw new IOException("Phản hồi không phải HTTP/1.x");
        }
        int status;
        try {
            status = Integer.parseInt(parts[1]);
        } catch (NumberFormatException e) {
            throw new IOException("Mã trạng thái lạ");
        }
        String contentType = "";
        String location = null;
        String encoding = null;
        long contentLength = -1;
        boolean chunked = false;
        int headerBytes = statusLine.length();
        while (true) {
            String line = readLine(in, MAX_HEADER_BYTES);
            headerBytes += line.length() + 2;
            if (headerBytes > MAX_HEADER_BYTES) {
                throw new IOException("Header quá dài");
            }
            if (line.isEmpty()) {
                break;
            }
            int colon = line.indexOf(':');
            if (colon <= 0) {
                continue;
            }
            String name = line.substring(0, colon).trim().toLowerCase(Locale.ROOT);
            String value = line.substring(colon + 1).trim();
            switch (name) {
                case "content-type" -> contentType = value.split(";")[0].trim().toLowerCase(Locale.ROOT);
                case "location" -> location = value;
                case "content-encoding" -> encoding = value.toLowerCase(Locale.ROOT);
                case "transfer-encoding" -> chunked = value.toLowerCase(Locale.ROOT).contains("chunked");
                case "content-length" -> {
                    try {
                        contentLength = Long.parseLong(value);
                    } catch (NumberFormatException ignored) {
                        // bỏ qua
                    }
                }
                default -> {
                }
            }
        }
        if (status >= 300 && status < 400 && location != null) {
            return new Raw(status, contentType, location, new byte[0]);
        }
        if (status != 200) {
            throw new IOException("HTTP " + status);
        }
        if (!accept.test(contentType)) {
            throw new IOException("Content-Type không phù hợp: " + contentType);
        }
        if (!truncateOk && contentLength > maxBytes) {
            throw new IOException("Quá lớn");
        }
        InputStream body = chunked ? new ChunkedInputStream(in) : in;
        if (!chunked && contentLength >= 0) {
            body = new BoundedInputStream(body, contentLength);
        }
        boolean gzip = encoding != null && encoding.contains("gzip");
        if (gzip) {
            body = new GZIPInputStream(body);
        } else if (encoding != null && !encoding.equals("identity")) {
            throw new IOException("Không hỗ trợ nén " + encoding);
        }
        return new Raw(status, contentType, null, readLimited(body, maxBytes, truncateOk, deadline));
    }

    private static byte[] readLimited(InputStream in, int maxBytes, boolean truncateOk, long deadline)
            throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream(Math.min(maxBytes, 64 * 1024));
        byte[] buf = new byte[8192];
        while (true) {
            if (System.currentTimeMillis() > deadline) {
                if (truncateOk) {
                    break;
                }
                throw new IOException("Quá thời gian");
            }
            int n;
            try {
                n = in.read(buf);
            } catch (java.io.EOFException e) {
                break;
            }
            if (n < 0) {
                break;
            }
            if (out.size() + n > maxBytes) {
                if (!truncateOk) {
                    throw new IOException("Quá lớn");
                }
                out.write(buf, 0, maxBytes - out.size());
                break;
            }
            out.write(buf, 0, n);
        }
        return out.toByteArray();
    }

    static String readLine(InputStream in, int max) throws IOException {
        ByteArrayOutputStream line = new ByteArrayOutputStream(128);
        while (true) {
            int c = in.read();
            if (c < 0) {
                if (line.size() == 0) {
                    throw new IOException("Kết nối đóng sớm");
                }
                break;
            }
            if (c == '\n') {
                break;
            }
            line.write(c);
            if (line.size() > max) {
                throw new IOException("Dòng quá dài");
            }
        }
        String s = line.toString(StandardCharsets.ISO_8859_1);
        return s.endsWith("\r") ? s.substring(0, s.length() - 1) : s;
    }

    /** Đọc thân "Transfer-Encoding: chunked". */
    static final class ChunkedInputStream extends InputStream {
        private final InputStream in;
        private long remaining;
        private boolean done;

        ChunkedInputStream(InputStream in) {
            this.in = in;
        }

        private boolean nextChunk() throws IOException {
            if (done) {
                return false;
            }
            String line = readLine(in, 1024);
            if (line.isEmpty()) {
                line = readLine(in, 1024);   // CRLF sau chunk trước
            }
            String size = line.split(";")[0].trim();
            try {
                remaining = Long.parseLong(size, 16);
            } catch (NumberFormatException e) {
                throw new IOException("Chunk lỗi");
            }
            if (remaining == 0) {
                done = true;
                return false;
            }
            return true;
        }

        @Override
        public int read() throws IOException {
            byte[] one = new byte[1];
            int n = read(one, 0, 1);
            return n < 0 ? -1 : one[0] & 0xFF;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            if (remaining == 0 && !nextChunk()) {
                return -1;
            }
            int n = in.read(b, off, (int) Math.min(len, remaining));
            if (n < 0) {
                return -1;
            }
            remaining -= n;
            return n;
        }
    }

    /** Dừng đúng Content-Length (kết nối có thể vẫn mở). */
    static final class BoundedInputStream extends InputStream {
        private final InputStream in;
        private long remaining;

        BoundedInputStream(InputStream in, long length) {
            this.in = in;
            this.remaining = length;
        }

        @Override
        public int read() throws IOException {
            if (remaining <= 0) {
                return -1;
            }
            int c = in.read();
            if (c >= 0) {
                remaining--;
            }
            return c;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            if (remaining <= 0) {
                return -1;
            }
            int n = in.read(b, off, (int) Math.min(len, remaining));
            if (n > 0) {
                remaining -= n;
            }
            return n;
        }
    }
}
