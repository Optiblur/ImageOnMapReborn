package pl.iomreborn.image;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Asks a website for one file. The client that comes with Java cannot be held to any limit: it reads the lines between
 * and after the pieces of a file for as long as they come, and when a website hangs up it silently connects again, to
 * an address nobody checked. Here every byte is counted, nothing is read that is not needed, and closing the socket
 * ends any wait, so the time limit is up to the caller.
 */
final class WebConnection {

    /** Most characters of one answer before the file itself. Ordinary websites send a few thousand. */
    private static final int MAX_HEADERS = 256 * 1024;
    /** The number and the reason after it; players get to see the reason, so only its beginning is used. */
    private static final Pattern STATUS = Pattern.compile("HTTP/\\d(?:\\.\\d)? +(\\d{3})(?: (.{0,100}).*)?");

    /** More was sent than the download may take. */
    static final class TooLargeException extends IOException {
    }

    /** How much all the answers of a download may take together, whatever is in them. */
    static final class Allowance {
        private long bytes;

        Allowance(long bytes) {
            this.bytes = bytes;
        }

        private void use(int count) throws IOException {
            bytes -= count;
            if (bytes < 0) {
                throw new TooLargeException();
            }
        }
    }

    private final InputStream in;
    /** One for all pieces of a file: a website may cut it into millions of them. */
    private final byte[] copyBuffer = new byte[16 * 1024];
    private final Map<String, String> headers = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
    private int status;
    private String reason;

    /** Sends the request and reads the answer up to the file itself. The socket belongs to the caller. */
    WebConnection(Socket plain, URL url, InetAddress address, int timeoutMillis, String userAgent, String accept,
                  Allowance allowance) throws IOException {
        int port = url.getPort() < 0 ? url.getDefaultPort() : url.getPort();
        plain.connect(new InetSocketAddress(address, port), timeoutMillis);
        plain.setSoTimeout(timeoutMillis);
        Socket socket = url.getProtocol().equalsIgnoreCase("https") ? secure(plain, url.getHost(), port) : plain;

        String file = url.getFile().startsWith("/") ? url.getFile() : "/" + url.getFile();
        String request = "GET " + encode(file) + " HTTP/1.1\r\n"
                + "Host: " + url.getHost() + (port == url.getDefaultPort() ? "" : ":" + port) + "\r\n"
                + "User-Agent: " + userAgent.replaceAll("\\p{Cntrl}", "") + "\r\n"
                + "Accept: " + accept + "\r\n"
                + "Connection: close\r\n\r\n";
        socket.getOutputStream().write(request.getBytes(StandardCharsets.UTF_8));
        in = new BufferedInputStream(new FilterInputStream(socket.getInputStream()) {
            @Override
            public int read(byte[] buffer, int offset, int length) throws IOException {
                int count = super.read(buffer, offset, length);
                allowance.use(Math.max(0, count));
                return count;
            }
        });
        readHeaders();
    }

    /** Checks the certificate and that it belongs to the website, like a browser. */
    private static Socket secure(Socket plain, String host, int port) throws IOException {
        SSLSocket socket = (SSLSocket) HttpsURLConnection.getDefaultSSLSocketFactory()
                .createSocket(plain, host, port, true);
        SSLParameters parameters = socket.getSSLParameters();
        parameters.setEndpointIdentificationAlgorithm("HTTPS");
        socket.setSSLParameters(parameters);
        return socket;
    }

    /** Spaces and letters outside of ASCII are not allowed in a request. */
    private static String encode(String file) {
        StringBuilder out = new StringBuilder(file.length());
        for (byte b : file.getBytes(StandardCharsets.UTF_8)) {
            out.append(b > ' ' && b < 127 ? String.valueOf((char) b) : String.format("%%%02X", b));
        }
        return out.toString();
    }

    private void readHeaders() throws IOException {
        int left = MAX_HEADERS;
        do { // an answer below 200 only announces the real one
            String line = readLine(left);
            left -= line.length();
            Matcher matcher = STATUS.matcher(line);
            if (!matcher.matches()) {
                throw new IOException("Not an HTTP answer");
            }
            status = Integer.parseInt(matcher.group(1));
            reason = matcher.group(2) == null ? "" : matcher.group(2);
            headers.clear();
            while (!(line = readLine(left)).isEmpty()) {
                left -= line.length();
                int colon = line.indexOf(':');
                if (colon > 0) {
                    headers.put(line.substring(0, colon).trim(), withoutBlanks(line.substring(colon + 1)));
                }
            }
        } while (status < 200);
    }

    /** Only spaces and tabs may surround a value; anything else at its ends is a part of it. */
    private static String withoutBlanks(String value) {
        int from = 0;
        int to = value.length();
        while (from < to && " \t".indexOf(value.charAt(from)) >= 0) {
            from++;
        }
        while (to > from && " \t".indexOf(value.charAt(to - 1)) >= 0) {
            to--;
        }
        return value.substring(from, to);
    }

    private String readLine(int maxLength) throws IOException {
        ByteArrayOutputStream line = new ByteArrayOutputStream(128);
        for (int c; (c = in.read()) != '\n'; ) {
            if (c == -1) {
                throw new EOFException("Connection closed too early");
            }
            if (line.size() >= maxLength) {
                throw new TooLargeException();
            }
            line.write(c);
        }
        String text = line.toString(StandardCharsets.UTF_8);
        return text.endsWith("\r") ? text.substring(0, text.length() - 1) : text;
    }

    int status() {
        return status;
    }

    String reason() {
        return reason;
    }

    String header(String name) {
        return headers.get(name);
    }

    /** The file, which may have up to {@code maxBytes}. Whatever comes after it is never read. */
    byte[] file(long maxBytes) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream(64 * 1024);
        if ("chunked".equalsIgnoreCase(header("Transfer-Encoding"))) {
            for (long size; (size = number(readLine(MAX_HEADERS).split(";", 2)[0], 16)) > 0; ) {
                copy(size, out, maxBytes);
                readLine(MAX_HEADERS);
            }
        } else if (header("Content-Length") != null) {
            copy(number(header("Content-Length"), 10), out, maxBytes);
        } else {
            copy(-1, out, maxBytes);
        }
        return out.toByteArray();
    }

    private static long number(String text, int radix) throws IOException {
        try {
            return Math.max(0, Long.parseLong(text.trim(), radix));
        } catch (NumberFormatException ex) {
            throw new IOException("Not an HTTP answer");
        }
    }

    /** Reads {@code count} bytes, or all until the website closes the connection if it is -1. */
    private void copy(long count, ByteArrayOutputStream out, long maxBytes) throws IOException {
        long left = count < 0 ? Long.MAX_VALUE : count;
        if (count > maxBytes - out.size()) {
            throw new TooLargeException();
        }
        while (left > 0) {
            int read = in.read(copyBuffer, 0, (int) Math.min(copyBuffer.length, left));
            if (read == -1) {
                if (count < 0) {
                    return;
                }
                throw new EOFException("Connection closed too early");
            }
            if (read > maxBytes - out.size()) {
                throw new TooLargeException();
            }
            out.write(copyBuffer, 0, read);
            left -= read;
        }
    }
}
