// SPDX-License-Identifier: Apache-2.0
// Copyright The PortalPilot Authors

package io.github.randallyanh.portalpilot;

import android.net.Network;
import android.os.SystemClock;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URL;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509TrustManager;

/**
 * Minimal HTTP client pinned to one network (the captive Wi-Fi), so nothing leaks over
 * mobile data. Keeps cookies for the duration of one sign-in only; nothing is stored.
 */
final class Http {

    static final class Response {
        final int code;
        final URL url;
        final String location;
        final String body;
        Response(int code, URL url, String location, String body) {
            this.code = code; this.url = url; this.location = location; this.body = body;
        }
        boolean isRedirect() { return code >= 300 && code < 400 && location != null; }
    }

    private static final String UA =
            "Mozilla/5.0 (Linux; Android 16; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/141.0 Mobile Safari/537.36";
    private static final int MAX_BODY = 1 << 20;

    private final Network network;
    private final long deadline;     // SystemClock.elapsedRealtime() after which nothing more is read
    private final Map<String, Map<String, String>> cookies = new HashMap<>();

    Http(Network network, long deadline) {
        this.network = network;
        this.deadline = deadline;
    }

    private int budget(int timeoutMs) throws IOException {
        long left = deadline - SystemClock.elapsedRealtime();
        if (left < 500) throw new IOException("time limit reached");
        return (int) Math.min(timeoutMs, left);
    }

    /** Strict request: normal certificate checks, used to test real internet access. */
    Response get(URL url, int timeoutMs) throws IOException {
        return request("GET", url, null, null, timeoutMs, false);
    }

    /**
     * Request to the login page itself. Login pages served from a private address (the
     * Wi-Fi gateway) often use self-signed certificates; for those hosts only, a bad
     * certificate is tolerated. That address comes from the Wi-Fi network's own DNS, which
     * already controls the unencrypted login flow, so this gives it nothing new; and nothing
     * secret is ever sent to a login page. Internet checks ({@link #get}) are always strict.
     */
    Response portal(String method, URL url, String body, URL referer) throws IOException {
        InetAddress[] addresses = resolve(url.getHost());
        for (InetAddress a : addresses) {
            // A login page may not send the app to services on the phone itself.
            if (a.isLoopbackAddress() || a.isAnyLocalAddress() || a.isMulticastAddress()) {
                throw new IOException("refused: " + url.getHost() + " is not a network address");
            }
        }
        return request(method, url, body, referer, 8000, allPrivate(addresses));
    }

    private Response request(String method, URL url, String body, URL referer, int timeoutMs, boolean relaxTls)
            throws IOException {
        HttpURLConnection c = (HttpURLConnection) network.openConnection(url);
        try {
            c.setInstanceFollowRedirects(false);
            c.setUseCaches(false);
            int t = budget(timeoutMs);
            c.setConnectTimeout(t);
            c.setReadTimeout(t);
            c.setRequestMethod(method);
            c.setRequestProperty("User-Agent", UA);
            c.setRequestProperty("Accept", "text/html,application/xhtml+xml,*/*;q=0.8");
            c.setRequestProperty("Accept-Language", Locale.getDefault().toLanguageTag() + ",en;q=0.8");
            if (referer != null) c.setRequestProperty("Referer", referer.toString());
            String jar = cookieHeader(url);
            if (!jar.isEmpty()) c.setRequestProperty("Cookie", jar);
            if (relaxTls && c instanceof HttpsURLConnection) {
                HttpsURLConnection h = (HttpsURLConnection) c;
                h.setSSLSocketFactory(LocalTls.FACTORY);
                h.setHostnameVerifier((host, session) -> true);
            }
            if (body != null) {
                byte[] data = body.getBytes(StandardCharsets.UTF_8);
                c.setDoOutput(true);
                c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
                c.setFixedLengthStreamingMode(data.length);
                try (OutputStream out = c.getOutputStream()) { out.write(data); }
            }
            int code = c.getResponseCode();
            saveCookies(url, c.getHeaderFields());
            String location = c.getHeaderField("Location");
            String text = read(c, code);
            return new Response(code, url, location, text);
        } finally {
            c.disconnect();
        }
    }

    private String read(HttpURLConnection c, int code) throws IOException {
        InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
        if (in == null) return "";
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        try (InputStream s = in) {
            byte[] b = new byte[8192];
            int n;
            while (buf.size() < MAX_BODY && (n = s.read(b)) > 0) {
                buf.write(b, 0, n);
                // A server sending a byte at a time never hits the read timeout; stop at the deadline.
                if (SystemClock.elapsedRealtime() > deadline) throw new IOException("time limit reached");
            }
        }
        byte[] bytes = buf.toByteArray();
        return new String(bytes, charset(c.getContentType(), bytes));
    }

    private static final Pattern CHARSET = Pattern.compile("charset\\s*=\\s*[\"']?([\\w.:-]{1,40})", Pattern.CASE_INSENSITIVE);

    /** The page's character set: from the HTTP header, else from a meta tag near the top, else UTF-8. */
    static Charset charset(String contentType, byte[] body) {
        Charset c = named(contentType);
        if (c != null) return c;
        String head = new String(body, 0, Math.min(body.length, 2048), StandardCharsets.ISO_8859_1);
        c = named(head);
        return c != null ? c : StandardCharsets.UTF_8;
    }

    private static Charset named(String text) {
        if (text == null) return null;
        Matcher m = CHARSET.matcher(text);
        if (!m.find()) return null;
        String name = m.group(1);
        if (name.equalsIgnoreCase("gb2312")) name = "GBK";   // pages labelled gb2312 are usually GBK
        try {
            return Charset.forName(name);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static String site(String host) {
        if (host.matches("[0-9.]+") || host.contains(":")) return host;
        String[] p = host.split("\\.");
        return p.length <= 2 ? host : p[p.length - 2] + "." + p[p.length - 1];
    }

    private String cookieHeader(URL url) {
        Map<String, String> jar = cookies.get(site(url.getHost()));
        if (jar == null || jar.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> e : jar.entrySet()) {
            if (sb.length() > 0) sb.append("; ");
            sb.append(e.getKey()).append('=').append(e.getValue());
        }
        return sb.toString();
    }

    private void saveCookies(URL url, Map<String, List<String>> headers) {
        for (Map.Entry<String, List<String>> h : headers.entrySet()) {
            if (h.getKey() == null || !h.getKey().equalsIgnoreCase("Set-Cookie")) continue;
            for (String v : h.getValue()) {
                String pair = v.split(";", 2)[0];
                int eq = pair.indexOf('=');
                if (eq <= 0) continue;
                Map<String, String> jar = cookies.get(site(url.getHost()));
                if (jar == null) { jar = new LinkedHashMap<>(); cookies.put(site(url.getHost()), jar); }
                jar.put(pair.substring(0, eq).trim(), pair.substring(eq + 1).trim());
            }
        }
    }

    private InetAddress[] resolve(String host) throws IOException {
        try {
            return network.getAllByName(host);
        } catch (RuntimeException e) {
            throw new IOException(e);
        }
    }

    /** True when every address is inside the local network: the places Wi-Fi gateways live. */
    static boolean allPrivate(InetAddress[] all) {
        if (all.length == 0) return false;
        for (InetAddress a : all) if (!isPrivate(a)) return false;
        return true;
    }

    static boolean isPrivate(InetAddress a) {
        if (a.isSiteLocalAddress() || a.isLinkLocalAddress()) return true;
        byte[] b = a.getAddress();
        if (a instanceof Inet4Address) {
            int x = b[0] & 0xff, y = b[1] & 0xff, z = b[2] & 0xff;
            return (x == 100 && y >= 64 && y < 128)        // carrier-grade NAT 100.64/10
                    || (x == 198 && (y == 18 || y == 19))  // benchmarking range used by some gateways
                    || (x == 192 && y == 0 && z == 2);     // 192.0.2.0/24, e.g. Cisco controllers' virtual address
        }
        return a instanceof Inet6Address && (b[0] & 0xfe) == 0xfc; // unique local fc00::/7
    }

    /**
     * TLS for gateway login pages: checks the certificate normally, but tolerates a bad one.
     * Used only by {@link #portal} for hosts on private addresses; see its comment.
     */
    @android.annotation.SuppressLint("CustomX509TrustManager")
    private static final class LocalTls {
        static final SSLSocketFactory FACTORY = create();

        private static SSLSocketFactory create() {
            try {
                TrustManagerFactory tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
                tmf.init((KeyStore) null);
                final X509TrustManager system = (X509TrustManager) tmf.getTrustManagers()[0];
                TrustManager tolerant = new X509TrustManager() {
                    @Override public void checkClientTrusted(X509Certificate[] chain, String authType) throws CertificateException {
                        system.checkClientTrusted(chain, authType);
                    }
                    @Override public void checkServerTrusted(X509Certificate[] chain, String authType) {
                        try {
                            system.checkServerTrusted(chain, authType);
                        } catch (CertificateException e) {
                            Log.i("Gateway login page has an untrusted certificate; continuing (local address only)");
                        }
                    }
                    @Override public X509Certificate[] getAcceptedIssuers() { return system.getAcceptedIssuers(); }
                };
                SSLContext ctx = SSLContext.getInstance("TLS");
                ctx.init(null, new TrustManager[]{tolerant}, null);
                return ctx.getSocketFactory();
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        }
    }
}
