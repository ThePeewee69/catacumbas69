package com.catacumbas69.catasonarr.controller;

import com.catacumbas69.catarr.controller.RequestActor;
import com.catacumbas69.catarr.download.TorrentHealth;
import com.catacumbas69.catasonarr.download.TrackedDownloadService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import java.security.Principal;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Activity's <i>Needs attention</i> and <i>Stalled</i> (orch.md decision 197): how many downloads need a look, why a
 * stalled torrent is stalled, and forcing it to start.
 */
@Tag(name = "Needs attention (Catasonarr)")
@RestController
public class AttentionController {

    private final TrackedDownloadService downloads;

    /**
     * Creates the controller.
     *
     * @param downloads the followed downloads
     */
    public AttentionController(TrackedDownloadService downloads) {
        this.downloads = downloads;
    }

    /**
     * How many downloads need a look, for the sidebar and the tabs.
     *
     * @return {@code needsAttention} and {@code stalled}
     */
    @Operation(summary = "How many downloads need attention, and how many are stalled")
    @GetMapping("/api/v1/queue/attention")
    public Map<String, Integer> attention() {
        return downloads.attention();
    }

    /**
     * Why a download's torrent is where it is, as its client tells it.
     *
     * @param downloadId the torrent's hash
     * @return its files and their progress, seeds, peers, trackers and last activity
     */
    @Operation(summary = "A torrent's files, seeds, peers and trackers")
    @GetMapping("/api/v1/queue/{downloadId}/health")
    public TorrentHealth health(@PathVariable String downloadId) {
        return downloads.health(downloadId);
    }

    /**
     * Starts a download's torrent at once, whatever its client's queue and limits say. Audited
     * ({@code download.forceResumed}).
     *
     * @param downloadId the torrent's hash
     * @param principal who
     * @param request the request
     * @return {@code 204}
     */
    @Operation(summary = "Force a stalled torrent to start")
    @PostMapping("/api/v1/queue/{downloadId}/force-resume")
    public ResponseEntity<Void> forceResume(@PathVariable String downloadId, Principal principal,
                                            HttpServletRequest request) {
        downloads.forceResume(downloadId, RequestActor.of(principal, request));
        return ResponseEntity.noContent().build();
    }
}
