package com.catacumbas69.catapulsar.service;

/**
 * Alertmanager or Grafana could not be reached, or did not answer in time. Mapped to {@code 503}.
 */
public class MonitoringUnavailableException extends RuntimeException {

    /**
     * Creates the exception.
     *
     * @param service {@code Alertmanager} or {@code Grafana}
     * @param cause the underlying failure
     */
    public MonitoringUnavailableException(String service, Throwable cause) {
        super(service + " is not reachable: " + cause.getMessage(), cause);
    }
}
