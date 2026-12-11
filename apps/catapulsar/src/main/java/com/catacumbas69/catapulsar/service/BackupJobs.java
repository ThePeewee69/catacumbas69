package com.catacumbas69.catapulsar.service;

import com.catacumbas69.catapulsar.config.BackupProperties;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.cert.CertificateFactory;
import java.time.Clock;
import java.time.Duration;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/**
 * Makes a Job from the backup's CronJob, as {@code oc create job --from=cronjob/…} does (orch.md decision 170): the
 * CronJob's job template, marked as made by hand and with who asked. Through Kubernetes' API with Catapulsar's own
 * service account, which may only read that CronJob and make Jobs in its namespace (microshift/apps/backup).
 */
@Component
public class BackupJobs {

    /** The service account's token and the cluster's CA, as every pod has them. */
    static final Path ACCOUNT = Path.of("/var/run/secrets/kubernetes.io/serviceaccount");

    private static final DateTimeFormatter NAME_TIME = DateTimeFormatter.ofPattern("yyyyMMddHHmmss")
            .withZone(ZoneOffset.UTC);
    private static final Duration TIMEOUT = Duration.ofSeconds(10);

    private final BackupProperties properties;
    private final ObjectMapper json;
    private final Clock clock;
    private final Path account;

    /**
     * Creates the client.
     *
     * @param properties the CronJob and the API's address
     * @param json JSON
     * @param clock the time, for the Job's name
     */
    @Autowired
    public BackupJobs(BackupProperties properties, ObjectMapper json, Clock clock) {
        this(properties, json, clock, ACCOUNT);
    }

    BackupJobs(BackupProperties properties, ObjectMapper json, Clock clock, Path account) {
        this.properties = properties;
        this.json = json;
        this.clock = clock;
        this.account = account;
    }

    /**
     * Makes a backup now: a Job from the CronJob, unless one is running.
     *
     * @param user who asked
     * @return the Job's name
     * @throws ResponseStatusException 409 while a backup runs, 503 when Kubernetes' API cannot be used
     */
    public String create(String user) {
        HttpClient http = client();
        String ns = properties.namespace();
        JsonNode cronJob = call(http, get("/apis/batch/v1/namespaces/" + ns + "/cronjobs/" + properties.cronJob()));
        JsonNode jobs = call(http, get("/apis/batch/v1/namespaces/" + ns
                + "/jobs?labelSelector=app.kubernetes.io%2Fname%3D" + properties.cronJob()));
        if (cronJob.path("status").path("active").size() > 0 || running(jobs)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "A backup is running now; try again when it ends");
        }
        ObjectNode job = job(cronJob, properties.cronJob() + "-manual-" + NAME_TIME.format(clock.instant()), user);
        JsonNode made = call(http, post("/apis/batch/v1/namespaces/" + ns + "/jobs", job.toString()));
        return made.path("metadata").path("name").asText();
    }

    /**
     * The backup's Job running now, if one is: between Backup now and the run's first step, the progress says that it
     * starts (decision 172).
     *
     * @return the Job's name, or {@code null} when none runs
     * @throws ResponseStatusException 503 when Kubernetes' API cannot be used
     */
    public String active() {
        JsonNode jobs = call(client(), get("/apis/batch/v1/namespaces/" + properties.namespace()
                + "/jobs?labelSelector=app.kubernetes.io%2Fname%3D" + properties.cronJob()));
        return activeName(jobs);
    }

    /** The name of the running Job, the newest when more; {@code null} when none. */
    static String activeName(JsonNode jobs) {
        String name = null;
        String newest = "";
        for (JsonNode j : jobs.path("items")) {
            String created = j.path("metadata").path("creationTimestamp").asText("");
            if (j.path("status").path("active").asInt(0) > 0 && created.compareTo(newest) >= 0) {
                newest = created;
                name = j.path("metadata").path("name").asText();
            }
        }
        return name;
    }

    /** Whether one of the Jobs is running. */
    static boolean running(JsonNode jobs) {
        for (JsonNode j : jobs.path("items")) {
            if (j.path("status").path("active").asInt(0) > 0) {
                return true;
            }
        }
        return false;
    }

    /**
     * The Job, as {@code oc create job --from=cronjob/…} makes it: the template's spec and labels, owned by the
     * CronJob, with the annotations the backup's first step reads.
     */
    ObjectNode job(JsonNode cronJob, String name, String user) {
        JsonNode template = cronJob.path("spec").path("jobTemplate");
        ObjectNode job = json.createObjectNode();
        job.put("apiVersion", "batch/v1");
        job.put("kind", "Job");
        ObjectNode meta = job.putObject("metadata");
        meta.put("name", name);
        meta.put("namespace", properties.namespace());
        if (template.path("metadata").has("labels")) {
            meta.set("labels", template.path("metadata").path("labels").deepCopy());
        }
        ObjectNode annotations = meta.putObject("annotations");
        annotations.put("cronjob.kubernetes.io/instantiate", "manual");
        annotations.put("catacumbas69.com/requested-by", user);
        ObjectNode owner = meta.putArray("ownerReferences").addObject();
        owner.put("apiVersion", "batch/v1");
        owner.put("kind", "CronJob");
        owner.put("name", cronJob.path("metadata").path("name").asText());
        owner.put("uid", cronJob.path("metadata").path("uid").asText());
        job.set("spec", template.path("spec").deepCopy());
        return job;
    }

    private HttpRequest.Builder request(String path) {
        try {
            String token = Files.readString(account.resolve("token"), StandardCharsets.UTF_8).trim();
            return HttpRequest.newBuilder(URI.create(properties.apiServer() + path)).timeout(TIMEOUT)
                    .header("Authorization", "Bearer " + token).header("Accept", "application/json");
        } catch (IOException e) {
            throw unavailable("Not in the cluster (no service account token)");
        }
    }

    private HttpRequest get(String path) {
        return request(path).GET().build();
    }

    private HttpRequest post(String path, String body) {
        return request(path).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build();
    }

    private JsonNode call(HttpClient http, HttpRequest request) {
        HttpResponse<String> response;
        try {
            response = http.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (IOException e) {
            throw unavailable("Kubernetes' API did not answer: " + e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw unavailable("Interrupted");
        }
        if (response.statusCode() / 100 != 2) {
            String message;
            try {
                message = json.readTree(response.body()).path("message").asText(response.body());
            } catch (IOException e) {
                message = response.body();
            }
            throw unavailable("Kubernetes' API answered " + response.statusCode() + ": " + message);
        }
        try {
            return json.readTree(response.body());
        } catch (IOException e) {
            throw unavailable("Kubernetes' API answered what is not JSON");
        }
    }

    /** An HTTP client that trusts the cluster's CA. */
    private HttpClient client() {
        try (InputStream ca = Files.newInputStream(account.resolve("ca.crt"))) {
            KeyStore store = KeyStore.getInstance(KeyStore.getDefaultType());
            store.load(null, null);
            int i = 0;
            for (var cert : CertificateFactory.getInstance("X.509").generateCertificates(ca)) {
                store.setCertificateEntry("ca-" + i++, cert);
            }
            TrustManagerFactory trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
            trust.init(store);
            SSLContext ssl = SSLContext.getInstance("TLS");
            ssl.init(null, trust.getTrustManagers(), null);
            return HttpClient.newBuilder().sslContext(ssl).connectTimeout(TIMEOUT).build();
        } catch (IOException e) {
            throw unavailable("Not in the cluster (no service account CA)");
        } catch (GeneralSecurityException e) {
            throw unavailable("The cluster's CA was not read: " + e.getMessage());
        }
    }

    private static ResponseStatusException unavailable(String message) {
        return new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, message);
    }
}
