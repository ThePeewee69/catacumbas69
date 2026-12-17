package com.catacumbas69.catarr.controller;

import com.catacumbas69.catacommons.consumers.ConnectionMonitor;
import com.catacumbas69.catacommons.consumers.ConnectionProbe;
import com.catacumbas69.catarr.dto.MessageResponse;
import com.catacumbas69.catarr.dto.ValidationFailure;
import com.catacumbas69.catarr.metadata.MetadataUnavailableException;
import com.catacumbas69.catarr.service.BadRequestException;
import com.catacumbas69.catarr.service.NotFoundException;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.server.ResponseStatusException;

/**
 * Errors as Sonarr answers them (orch.md decision 112): {@code 400} with a list of validation failures,
 * {@code 404} with {@code {"message": …}}, {@code 503} when TVmaze or MongoDB do not answer. For the controllers of
 * catarr and of the application (all under {@code com.catacumbas69}, decision 180), not Actuator's or springdoc's.
 */
@RestControllerAdvice(basePackages = "com.catacumbas69")
public class ApiExceptionHandler {

    private static final Logger LOG = LoggerFactory.getLogger(ApiExceptionHandler.class);

    /** The app's connections, so a MongoDB failure shows at once in the Connections tab (orch.md decision 191). */
    private ConnectionMonitor connections;

    /**
     * Gives the app's connections, so a MongoDB failure seen here marks MongoDB down at once (orch.md decision 191).
     *
     * @param connections the connection monitor, if the app has one
     */
    @Autowired(required = false)
    public void setConnectionMonitor(ConnectionMonitor connections) {
        this.connections = connections;
    }

    /**
     * A refused request.
     *
     * @param e the reason
     * @return {@code 400}
     */
    @ExceptionHandler(BadRequestException.class)
    public ResponseEntity<List<ValidationFailure>> badRequest(BadRequestException e) {
        return ResponseEntity.badRequest().body(List.of(new ValidationFailure(e.propertyName(), e.getMessage(),
                "error")));
    }

    /**
     * Something asked for does not exist.
     *
     * @param e what
     * @return {@code 404}
     */
    @ExceptionHandler(NotFoundException.class)
    public ResponseEntity<MessageResponse> notFound(NotFoundException e) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(new MessageResponse("NotFound: " + e.getMessage()));
    }

    /**
     * Two requests added the same thing at once (a unique index refused the second).
     *
     * @param e the refusal
     * @return {@code 409}
     */
    @ExceptionHandler(DuplicateKeyException.class)
    public ResponseEntity<MessageResponse> duplicate(DuplicateKeyException e) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(new MessageResponse("Already exists"));
    }

    /**
     * TVmaze or TMDB did not answer.
     *
     * @param e the failure
     * @return {@code 503}
     */
    @ExceptionHandler(MetadataUnavailableException.class)
    public ResponseEntity<MessageResponse> metadata(MetadataUnavailableException e) {
        LOG.warn("Metadata unavailable: {}", e.getMessage());
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .body(new MessageResponse("Metadata source unavailable: " + e.getMessage()));
    }

    /**
     * MongoDB did not answer.
     *
     * @param e the failure
     * @return {@code 503}
     */
    @ExceptionHandler(DataAccessResourceFailureException.class)
    public ResponseEntity<MessageResponse> mongo(DataAccessResourceFailureException e) {
        LOG.warn("MongoDB unavailable: {}", e.getMessage());
        if (connections != null) {
            connections.failed(ConnectionProbe.MONGODB, e.getMessage());
        }
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(new MessageResponse("MongoDB unavailable"));
    }

    /**
     * A request refused with its own status and reason, e.g. a backup loaded while another one loads (decision 171).
     *
     * @param e the status and reason
     * @return its status, with {@code {"message": reason}}
     */
    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<MessageResponse> refused(ResponseStatusException e) {
        return ResponseEntity.status(e.getStatusCode()).body(new MessageResponse(e.getReason() == null
                ? e.getStatusCode().toString() : e.getReason()));
    }
}
