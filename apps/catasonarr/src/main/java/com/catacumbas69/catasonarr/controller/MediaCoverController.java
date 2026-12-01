package com.catacumbas69.catasonarr.controller;

import com.catacumbas69.catasonarr.media.MediaCoverService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Locale;
import java.util.Optional;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/**
 * A series' poster and fanart kept by Catasonarr, at Sonarr's {@code /MediaCover/<id>/poster.jpg} (orch.md decision
 * 128), for the page (Dex session). Kept by the browser a year: the page adds {@code ?v=} with the picture's source,
 * so a new picture is a new address.
 */
@Tag(name = "Pictures (Sonarr's MediaCover)")
@RestController
public class MediaCoverController {

    private final MediaCoverService covers;

    /**
     * Creates the controller.
     *
     * @param covers the pictures kept
     */
    public MediaCoverController(MediaCoverService covers) {
        this.covers = covers;
    }

    /**
     * One picture of a series, downloaded first when it is not kept yet.
     *
     * @param seriesId the series
     * @param name {@code poster.jpg} or {@code fanart.jpg}
     * @return the JPEG, or {@code 404}
     */
    @Operation(summary = "A series' poster or fanart")
    @GetMapping("/MediaCover/{seriesId}/{name}")
    public ResponseEntity<Resource> picture(@PathVariable int seriesId, @PathVariable String name) {
        String type = name.toLowerCase(Locale.ROOT).replaceFirst("\\.jpe?g$", "");
        Optional<Path> file = covers.file(seriesId, type);
        if (file.isEmpty()) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.ok().contentType(MediaType.IMAGE_JPEG)
                .cacheControl(CacheControl.maxAge(Duration.ofDays(365)).cachePrivate().immutable())
                .body(new FileSystemResource(file.get()));
    }
}
