package com.anwesh.wifilogin;

import org.jsoup.Jsoup;
import org.jsoup.Connection.KeyVal;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.FormElement;
import org.jsoup.select.Elements;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

final class PortalClient {
    private static final URI PROBE = URI.create("http://connectivitycheck.gstatic.com/generate_204");
    private static final URI VERIFY = URI.create("https://connectivitycheck.gstatic.com/generate_204");

    enum Result {
        ONLINE("Wi‑Fi internet access confirmed."),
        WAITING("Waiting for Android to detect a sign-in portal."),
        DIFFERENT_PORTAL("The Wi‑Fi redirected to a different portal. Check the saved URL."),
        MANUAL("This portal needs manual sign-in. Open Wi‑Fi settings."),
        UNVERIFIED("Form submitted. Internet access is still unverified."),
        UNREACHABLE("Could not reach the portal securely. Check the URL or open Wi‑Fi settings.");

        final String message;
        Result(String message) { this.message = message; }
    }

    interface Opener {
        HttpURLConnection open(URI uri) throws IOException;
    }

    private final Opener opener;
    private final CookieManager cookies = new CookieManager(null, CookiePolicy.ACCEPT_ORIGINAL_SERVER);

    PortalClient(Opener opener) { this.opener = opener; }

    Result signIn(Profile profile, boolean captive) {
        boolean submitted = false;
        try {
            Reply probe;
            try {
                probe = get(PROBE, false);
            } catch (IOException unavailable) {
                probe = null;
            }
            if (probe != null && probe.code == 204) return Result.ONLINE;
            if (probe != null && redirect(probe.code) && probe.location != null) {
                URI target = PROBE.resolve(probe.location);
                if (!profile.portal().getHost().equalsIgnoreCase(target.getHost())) {
                    return Result.DIFFERENT_PORTAL;
                }
            } else if (!captive) {
                return Result.WAITING;
            }

            URI page = profile.portal();
            Reply reply = get(page, true);
            for (int i = 0; i < 3 && redirect(reply.code) && reply.location != null; i++) {
                URI next = page.resolve(reply.location);
                if (!sameOrigin(profile.portal(), next)) return Result.MANUAL;
                page = next;
                reply = get(page, true);
            }
            if (reply.code != 200 || reply.body == null) return Result.MANUAL;
            Form form = findForm(page, reply.body);
            if (form == null || Thread.currentThread().isInterrupted()) return Result.MANUAL;

            submitted = true;
            post(form, profile, page);
            for (int i = 0; i < 3; i++) {
                if (i > 0) Thread.sleep(1200);
                try {
                    if (get(VERIFY, false).code == 204) return Result.ONLINE;
                } catch (IOException ignored) {
                    // Android may still be validating this Wi-Fi network.
                }
            }
            return Result.UNVERIFIED;
        } catch (InterruptedException cancelled) {
            Thread.currentThread().interrupt();
            return Result.UNVERIFIED;
        } catch (IOException | IllegalArgumentException failure) {
            return submitted ? Result.UNVERIFIED : Result.UNREACHABLE;
        }
    }

    private Reply get(URI uri, boolean portalPage) throws IOException {
        HttpURLConnection connection = open(uri);
        try {
            if (portalPage) setCookies(connection, uri);
            int code = connection.getResponseCode();
            if (portalPage) cookies.put(uri, connection.getHeaderFields());
            return new Reply(code, connection.getHeaderField("Location"),
                    portalPage && code == 200 ? readPage(connection.getInputStream()) : null);
        } finally {
            connection.disconnect();
        }
    }

    private void post(Form form, Profile profile, URI page) throws IOException {
        HttpURLConnection connection = open(form.action);
        try {
            setCookies(connection, form.action);
            connection.setRequestMethod("POST");
            connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8");
            connection.setRequestProperty("Origin", page.getScheme() + "://" + page.getRawAuthority());
            connection.setRequestProperty("Referer", page.toString());
            connection.setDoOutput(true);
            byte[] payload = form.payload(profile).getBytes(StandardCharsets.UTF_8);
            connection.setFixedLengthStreamingMode(payload.length);
            if (Thread.currentThread().isInterrupted()) throw new IOException("Cancelled");
            try (var output = connection.getOutputStream()) {
                output.write(payload);
            }
            connection.getResponseCode();
        } finally {
            connection.disconnect();
        }
    }

    private HttpURLConnection open(URI uri) throws IOException {
        if (Thread.currentThread().isInterrupted()) throw new IOException("Cancelled");
        HttpURLConnection connection = opener.open(uri);
        connection.setInstanceFollowRedirects(false);
        connection.setUseCaches(false);
        connection.setConnectTimeout(7000);
        connection.setReadTimeout(7000);
        return connection;
    }

    private void setCookies(HttpURLConnection connection, URI uri) throws IOException {
        for (Map.Entry<String, List<String>> entry : cookies.get(uri, Map.of()).entrySet()) {
            connection.setRequestProperty(entry.getKey(), String.join("; ", entry.getValue()));
        }
    }

    private static boolean redirect(int code) {
        return code == 301 || code == 302 || code == 303 || code == 307 || code == 308;
    }

    private static byte[] readPage(InputStream stream) throws IOException {
        try (stream; ByteArrayOutputStream bytes = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[4096];
            int read;
            while ((read = stream.read(buffer)) != -1) {
                if (bytes.size() + read > 512 * 1024) throw new IOException("Portal page too large");
                bytes.write(buffer, 0, read);
            }
            return bytes.toByteArray();
        }
    }

    private static boolean sameOrigin(URI trusted, URI candidate) {
        return "https".equalsIgnoreCase(candidate.getScheme())
                && trusted.getHost().equalsIgnoreCase(candidate.getHost())
                && trustedPort(trusted) == trustedPort(candidate)
                && candidate.getUserInfo() == null && candidate.getFragment() == null;
    }

    private static int trustedPort(URI uri) {
        return uri.getPort() < 0 ? 443 : uri.getPort();
    }

    private static Form findForm(URI page, byte[] html) throws IOException {
        Form found = null;
        var document = Jsoup.parse(new java.io.ByteArrayInputStream(html), null, page.toString());
        for (Element element : document.select("form[method=post]")) {
            if (!(element instanceof FormElement form)) continue;
            String enctype = form.attr("enctype");
            if (!enctype.isEmpty() && !enctype.equalsIgnoreCase("application/x-www-form-urlencoded")) continue;
            // Jsoup checks the control's own disabled attribute when producing form data.
            form.elements().select("fieldset[disabled] input, fieldset[disabled] select, fieldset[disabled] textarea").attr("disabled", "");
            Elements inputs = form.elements().select("input[name]:not([disabled])");
            Elements passwords = inputs.select("[type=password]");
            Elements userCandidates = inputs.select(":not([type]), [type=text], [type=email], [type=tel]");
            Elements users = userCandidates.select("[autocomplete=username]");
            if (users.isEmpty()) users = userCandidates;
            if (passwords.size() != 1 || users.size() != 1 || users.first() == passwords.first()) continue;

            String username = users.first().attr("name");
            String password = passwords.first().attr("name");
            if (username.isEmpty() || password.isEmpty() || username.equals(password)) continue;
            URI action = form.attr("action").trim().isEmpty() ? page : URI.create(form.absUrl("action"));
            if (!sameOrigin(page, action) || found != null) return null;
            found = new Form(action, form.formData(), username, password);
        }
        return found;
    }

    private record Reply(int code, String location, byte[] body) {}

    private record Form(URI action, List<KeyVal> fields, String userField, String passwordField) {
        String payload(Profile profile) {
            List<String> pairs = new ArrayList<>();
            for (KeyVal field : fields) {
                String name = field.key();
                if (!name.equals(userField) && !name.equals(passwordField)) {
                    pairs.add(pair(name, field.value()));
                }
            }
            pairs.add(pair(userField, profile.username()));
            pairs.add(pair(passwordField, profile.password()));
            return String.join("&", pairs);
        }

        private static String pair(String name, String value) {
            try {
                return URLEncoder.encode(name, "UTF-8") + "=" + URLEncoder.encode(value, "UTF-8");
            } catch (java.io.UnsupportedEncodingException impossible) {
                throw new AssertionError(impossible);
            }
        }
    }
}
