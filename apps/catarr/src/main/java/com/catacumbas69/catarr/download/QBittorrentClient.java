package com.catacumbas69.catarr.download;

import com.catacumbas69.catarr.config.CatarrApp;
import com.catacumbas69.catarr.model.DownloadClient;
import com.catacumbas69.catarr.model.TorrentFile;
import com.catacumbas69.catarr.service.RemotePathMappingService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/**
 * qBittorrent through its Web API v2, as Sonarr's {@code QBittorrentProxyV2} (GPL-3.0, orch.md decision 122): it
 * signs in with user and password (or an API key), adds torrents in Catasonarr's category, lists that category and
 * removes torrents. The torrent states map to the queue's as Sonarr maps them.
 */
@Component
public class QBittorrentClient implements TorrentClient {

    /** What a torrent that finds no one to download from says (qBittorrent's {@code stalledDL}). */
    public static final String STALLED = "The download is stalled with no connections";

    private final ObjectMapper json = new ObjectMapper();
    /** The session cookie (name=value) of each address and user: an unsaved client being tested has no id yet. */
    private final Map<String, String> cookies = new ConcurrentHashMap<>();
    private final RemotePathMappingService paths;
    private final CatarrApp app;

    /**
     * Creates the client.
     *
     * @param paths remote path mappings
     * @param app the application, whose name the requests carry
     */
    public QBittorrentClient(RemotePathMappingService paths, CatarrApp app) {
        this.paths = paths;
        this.app = app;
    }

    @Override
    public String implementation() {
        return "QBittorrent";
    }

    @Override
    public void test(DownloadClient client) {
        String version = call(client, "GET", "/api/v2/app/webapiVersion", null, null).body();
        if (version == null || version.isBlank() || version.compareTo("2.0") < 0) {
            throw new ClientException("qBittorrent's Web API is too old (" + version + "); " + app.name()
                    + " needs v2");
        }
        ensureCategory(client);
    }

    @Override
    public void add(DownloadClient client, AddRequest add) {
        ensureCategory(client);
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("category", ClientHttp.text(client, "tvCategory"));
        int initialState = ClientHttp.number(client, "initialState", 0);
        if (initialState == 2) {
            fields.put("paused", "true");
            fields.put("stopped", "true");
        }
        if (ClientHttp.bool(client, "sequentialOrder")) {
            fields.put("sequentialDownload", "true");
        }
        if (ClientHttp.bool(client, "firstAndLast")) {
            fields.put("firstLastPiecePrio", "true");
        }
        int layout = ClientHttp.number(client, "contentLayout", 0);
        if (layout == 1) {
            fields.put("contentLayout", "Original");
        } else if (layout == 2) {
            fields.put("contentLayout", "Subfolder");
        }
        if (add.seedRatio() != null) {
            fields.put("ratioLimit", String.valueOf(add.seedRatio()));
        }
        if (add.seedTimeMinutes() != null) {
            fields.put("seedingTimeLimit", String.valueOf(add.seedTimeMinutes()));
        }
        HttpResponse<String> response;
        if (add.magnet() != null) {
            fields.put("urls", add.magnet());
            response = call(client, "POST", "/api/v2/torrents/add", ClientHttp.form(fields),
                    "application/x-www-form-urlencoded");
        } else {
            String boundary = "----" + app.id() + UUID.randomUUID();
            response = call(client, "POST", "/api/v2/torrents/add", multipart(boundary, fields, add),
                    "multipart/form-data; boundary=" + boundary);
        }
        if (response.statusCode() >= 400 || "Fails.".equals(response.body().strip())) {
            throw new ClientException("qBittorrent refused the torrent: " + response.body());
        }
        if (initialState == 1) {
            call(client, "POST", "/api/v2/torrents/setForceStart", ClientHttp.form(Map.of("hashes",
                    add.hash().toLowerCase(), "value", "true")), "application/x-www-form-urlencoded");
        }
    }

    @Override
    public List<ClientItem> items(DownloadClient client) {
        String category = ClientHttp.text(client, "tvCategory");
        String body = call(client, "GET", "/api/v2/torrents/info?category="
                + java.net.URLEncoder.encode(category, StandardCharsets.UTF_8), null, null).body();
        List<ClientItem> items = new ArrayList<>();
        JsonNode torrents = read(body);
        for (JsonNode t : torrents) {
            long size = t.path("size").asLong();
            double progress = t.path("progress").asDouble();
            String state = t.path("state").asText();
            String status;
            String message = null;
            Long eta = t.path("eta").asLong() >= 8640000 ? null : t.path("eta").asLong();
            switch (state) {
                case "error":
                    status = "warning";
                    message = "qBittorrent is reporting an error";
                    break;
                case "stoppedDL", "pausedDL":
                    status = "paused";
                    break;
                case "queuedDL", "checkingDL", "checkingUP", "checkingResumeData", "metaDL", "forcedMetaDL":
                    status = "queued";
                    break;
                case "pausedUP", "stoppedUP", "uploading", "stalledUP", "queuedUP", "forcedUP":
                    status = "completed";
                    eta = 0L;
                    break;
                case "stalledDL":
                    status = "warning";
                    message = STALLED;
                    break;
                case "missingFiles":
                    status = "warning";
                    message = "The download is missing files";
                    break;
                default:
                    status = "downloading";
                    break;
            }
            String contentPath = t.path("content_path").asText(null);
            String savePath = t.path("save_path").asText(null);
            String output = null;
            if ("completed".equals(status)) {
                if (contentPath != null && !contentPath.equals(savePath)) {
                    output = paths.remoteToLocal(ClientHttp.text(client, "host"), contentPath);
                } else {
                    status = "warning";
                    message = "The download's content path is its save path; " + app.name()
                            + " cannot import from there";
                }
            }
            items.add(new ClientItem(client.id(), client.name(), t.path("hash").asText().toUpperCase(),
                    t.path("name").asText(), t.path("category").asText(), size, (long) (size * (1.0 - progress)), eta,
                    status, message, output, t.path("ratio").asDouble()));
        }
        return items;
    }

    @Override
    public List<TorrentFile> files(DownloadClient client, String hash) {
        HttpResponse<String> response;
        try {
            response = call(client, "GET", "/api/v2/torrents/files?hash=" + hash.toLowerCase(), null, null);
        } catch (ClientException e) {
            return List.of(); // qBittorrent answers 404 for a torrent it no longer has
        }
        List<TorrentFile> files = new ArrayList<>();
        for (JsonNode f : read(response.body())) {
            files.add(new TorrentFile(f.path("name").asText(), f.path("size").asLong()));
        }
        return files;
    }

    @Override
    public TorrentHealth health(DownloadClient client, String hash) {
        String h = hash.toLowerCase();
        List<TorrentHealth.FileProgress> files = new ArrayList<>();
        for (JsonNode f : read(call(client, "GET", "/api/v2/torrents/files?hash=" + h, null, null).body())) {
            files.add(new TorrentHealth.FileProgress(f.path("name").asText(), f.path("size").asLong(),
                    f.path("progress").asDouble(), f.path("priority").asInt(1) != 0));
        }
        JsonNode p = read(call(client, "GET", "/api/v2/torrents/properties?hash=" + h, null, null).body());
        JsonNode info = read(call(client, "GET", "/api/v2/torrents/info?hashes=" + h, null, null).body()).path(0);
        List<TorrentHealth.Tracker> trackers = new ArrayList<>();
        for (JsonNode t : read(call(client, "GET", "/api/v2/torrents/trackers?hash=" + h, null, null).body())) {
            trackers.add(new TorrentHealth.Tracker(t.path("url").asText(), trackerStatus(t.path("status").asInt()),
                    t.path("msg").asText(""), t.path("num_seeds").asInt(-1), t.path("num_leeches").asInt(-1)));
        }
        return new TorrentHealth(files, p.path("seeds").asInt(), p.path("seeds_total").asInt(-1),
                p.path("peers").asInt(), p.path("peers_total").asInt(-1), p.path("dl_speed").asLong(),
                epoch(info.path("last_activity").asLong(0)), epoch(info.path("seen_complete").asLong(0)), trackers);
    }

    @Override
    public void forceResume(DownloadClient client, String hash) {
        call(client, "POST", "/api/v2/torrents/setForceStart", ClientHttp.form(Map.of("hashes", hash.toLowerCase(),
                "value", "true")), "application/x-www-form-urlencoded");
    }

    /** qBittorrent's tracker statuses: 0 disabled (DHT, PeX, LSD), 1 not contacted, 2 working, 3 updating. */
    private static String trackerStatus(int status) {
        return switch (status) {
            case 0 -> "disabled";
            case 1 -> "notContacted";
            case 2 -> "working";
            case 3 -> "updating";
            default -> "notWorking";
        };
    }

    /** Seconds since 1970, or {@code null} for none (qBittorrent says 0 or -1). */
    private static Instant epoch(long seconds) {
        return seconds <= 0 ? null : Instant.ofEpochSecond(seconds);
    }

    @Override
    public void remove(DownloadClient client, String hash, boolean deleteData) {
        call(client, "POST", "/api/v2/torrents/delete", ClientHttp.form(Map.of("hashes", hash.toLowerCase(),
                "deleteFiles", String.valueOf(deleteData))), "application/x-www-form-urlencoded");
    }

    private void ensureCategory(DownloadClient client) {
        String category = ClientHttp.text(client, "tvCategory");
        JsonNode categories = read(call(client, "GET", "/api/v2/torrents/categories", null, null).body());
        if (!categories.has(category)) {
            call(client, "POST", "/api/v2/torrents/createCategory", ClientHttp.form(Map.of("category", category)),
                    "application/x-www-form-urlencoded");
        }
    }

    private HttpResponse<String> call(DownloadClient client, String method, String path, Object body,
                                      String contentType) {
        HttpResponse<String> response = once(client, method, path, body, contentType);
        // An expired session: log in again once (qBittorrent 4 answers 403, newer versions may answer 401)
        if ((response.statusCode() == 403 || response.statusCode() == 401)
                && ClientHttp.text(client, "apiKey").isBlank()) {
            cookies.remove(sessionKey(client));
            response = once(client, method, path, body, contentType);
        }
        if (response.statusCode() == 403 || response.statusCode() == 401) {
            throw new ClientException("qBittorrent refused the session (HTTP " + response.statusCode()
                    + shortly(response.body()) + ")");
        }
        if (response.statusCode() >= 400) {
            throw new ClientException("qBittorrent answered HTTP " + response.statusCode() + " to " + path);
        }
        return response;
    }

    private HttpResponse<String> once(DownloadClient client, String method, String path, Object body,
                                      String contentType) {
        String base = ClientHttp.base(client, "");
        HttpRequest.Builder b = ClientHttp.request(base + path, app.name()).header("Referer", base);
        String apiKey = ClientHttp.text(client, "apiKey");
        if (!apiKey.isBlank()) {
            b.header("Authorization", "Bearer " + apiKey);
        } else {
            b.header("Cookie", cookies.computeIfAbsent(sessionKey(client), key -> login(client, base)));
        }
        if ("POST".equals(method)) {
            b.header("Content-Type", contentType);
            b.POST(body instanceof byte[] bytes ? HttpRequest.BodyPublishers.ofByteArray(bytes)
                    : HttpRequest.BodyPublishers.ofString(body == null ? "" : body.toString()));
        } else {
            b.GET();
        }
        return ClientHttp.send(b.build());
    }

    private static String sessionKey(DownloadClient client) {
        return ClientHttp.base(client, "") + "|" + ClientHttp.text(client, "username");
    }

    /**
     * Logs in and gives the session cookie as {@code name=value} ({@code SID}, or {@code QBT_SID_<port>} from
     * qBittorrent 5). Accepted: {@code 200 Ok.} (qBittorrent 4) or {@code 204} without a body (qBittorrent 5). Each
     * refusal says why: the wrong user or password ({@code Fails.}, or 401 from qBittorrent 5), the address banned
     * after failed logins (403), or the request refused by host header validation or CSRF protection (401).
     */
    private String login(DownloadClient client, String base) {
        HttpRequest request = ClientHttp.request(base + "/api/v2/auth/login", app.name()).header("Referer", base)
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(ClientHttp.form(Map.of("username",
                        ClientHttp.text(client, "username"), "password", ClientHttp.text(client, "password")))))
                .build();
        HttpResponse<String> response = ClientHttp.send(request);
        String answer = shortly(response.body());
        String body = response.body() == null ? "" : response.body().strip();
        if (body.startsWith("Fails")) {
            throw new ClientException("qBittorrent refused the user and password");
        }
        if (response.statusCode() == 403) {
            throw new ClientException("qBittorrent refused to log in from " + app.name() + "'s address (HTTP 403"
                    + answer + "): after too many failed logins it bans the address for a while");
        }
        if (response.statusCode() == 401) {
            // qBittorrent 5 answers 401 to a wrong user or password too, as to host header validation and CSRF
            throw new ClientException("qBittorrent refused the login (HTTP 401" + answer + "): the user or password"
                    + " is wrong (check that the browser did not fill in another saved password), or Web UI →"
                    + " Security refused the request (host header validation, CSRF protection)");
        }
        if (response.statusCode() >= 400) {
            throw new ClientException("qBittorrent answered HTTP " + response.statusCode() + answer
                    + " to the login");
        }
        if (response.statusCode() != 204 && !body.startsWith("Ok")) {
            throw new ClientException("qBittorrent did not accept the login (HTTP " + response.statusCode() + answer
                    + ")");
        }
        for (String cookie : response.headers().allValues("Set-Cookie")) {
            String pair = (cookie.contains(";") ? cookie.substring(0, cookie.indexOf(';')) : cookie).strip();
            String name = pair.contains("=") ? pair.substring(0, pair.indexOf('=')) : "";
            if (sessionCookie(name)) {
                return pair;
            }
        }
        throw new ClientException("qBittorrent accepted the login but gave no session cookie");
    }

    /** Whether a cookie is qBittorrent's session: {@code SID} (qBittorrent 4) or {@code QBT_SID_<port>} (5). */
    static boolean sessionCookie(String name) {
        return name.equals("SID") || name.startsWith("QBT_SID");
    }

    /** A short piece of an answer, for an error: {@code : <text>}, or nothing. */
    static String shortly(String body) {
        String text = body == null ? "" : body.strip().replaceAll("\\s+", " ");
        if (text.isEmpty()) {
            return "";
        }
        return ": " + (text.length() > 160 ? text.substring(0, 160) + "…" : text);
    }

    private JsonNode read(String body) {
        try {
            return json.readTree(body);
        } catch (IOException e) {
            throw new ClientException("qBittorrent did not answer with JSON");
        }
    }

    private static byte[] multipart(String boundary, Map<String, String> fields, AddRequest add) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try {
            for (Map.Entry<String, String> f : fields.entrySet()) {
                out.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"" + f.getKey()
                        + "\"\r\n\r\n" + f.getValue() + "\r\n").getBytes(StandardCharsets.UTF_8));
            }
            out.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"torrents\"; filename=\""
                    + add.hash() + ".torrent\"\r\nContent-Type: application/x-bittorrent\r\n\r\n")
                    .getBytes(StandardCharsets.UTF_8));
            out.write(add.torrent());
            out.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new ClientException(e.getMessage());
        }
        return out.toByteArray();
    }
}
