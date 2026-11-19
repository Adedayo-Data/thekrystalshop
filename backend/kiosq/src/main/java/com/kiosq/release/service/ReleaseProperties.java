package com.kiosq.release.service;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/** Settings from {@code kiosq.release.*}. Defaults: 3 confirmation requests, 6 hours apart. */
@Component
@ConfigurationProperties(prefix = "kiosq.release")
public class ReleaseProperties {

    private int maxConfirmationRequests = ReleaseConfig.DEFAULT_MAX_REQUESTS;
    private Duration confirmationInterval = ReleaseConfig.DEFAULT_INTERVAL;

    /** Validated view used by {@link ReleasePolicy}. Throws if a value is invalid. */
    public ReleaseConfig toConfig() {
        return new ReleaseConfig(maxConfirmationRequests, confirmationInterval);
    }

    public int getMaxConfirmationRequests() {
        return maxConfirmationRequests;
    }

    public void setMaxConfirmationRequests(int maxConfirmationRequests) {
        this.maxConfirmationRequests = maxConfirmationRequests;
    }

    public Duration getConfirmationInterval() {
        return confirmationInterval;
    }

    public void setConfirmationInterval(Duration confirmationInterval) {
        this.confirmationInterval = confirmationInterval;
    }
}
