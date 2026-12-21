package com.catacumbas69.catarr.controller;

import com.catacumbas69.catarr.service.NoticeService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import java.security.Principal;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Which changes the page tells in a notice (orch.md decision 198), from Settings → General → Notices and from a
 * notice's <i>Don't show again</i>.
 */
@Tag(name = "Notices (own)")
@RestController
@RequestMapping("/api/v1/notices")
public class NoticesController {

    private final NoticeService notices;

    /**
     * Creates the controller.
     *
     * @param notices the rules
     */
    public NoticesController(NoticeService notices) {
        this.notices = notices;
    }

    /**
     * The kinds hidden and every kind seen.
     *
     * @return {@code hidden} ({@code <entity>.<action>@<who>}) and {@code kinds} ({@code <entity>.<action>})
     */
    @Operation(summary = "Which changes are told in a notice")
    @GetMapping
    public Map<String, List<String>> rules() {
        return notices.rules();
    }

    /**
     * Sets the kinds hidden. Audited ({@code notices.changed}).
     *
     * @param body {@code {"hidden": ["command.received@apiKey", ...]}}
     * @param principal who
     * @param request the request
     * @return the rules now
     */
    @Operation(summary = "Set which changes are not told in a notice")
    @PutMapping
    public Map<String, List<String>> hide(@RequestBody Map<String, List<String>> body, Principal principal,
                                          HttpServletRequest request) {
        notices.hide(body.getOrDefault("hidden", List.of()), RequestActor.of(principal, request));
        return notices.rules();
    }
}
