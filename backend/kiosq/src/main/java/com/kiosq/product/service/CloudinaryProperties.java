package com.kiosq.product.service;

import jakarta.annotation.PostConstruct;
import java.util.regex.Pattern;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * Settings from {@code kiosq.cloudinary.*}. The cloud name is checked in every profile.
 * It must be a plain token, so it can never contain a {@code /} that would change the URL path check.
 */
@Component
@ConfigurationProperties(prefix = "kiosq.cloudinary")
public class CloudinaryProperties {

    private static final Pattern CLOUD_NAME = Pattern.compile("^[A-Za-z0-9_-]+$");

    private String cloudName = "";

    @PostConstruct
    void validate() {
        // The message names the variable and never echoes the configured value.
        if (cloudName == null || cloudName.isBlank() || !CLOUD_NAME.matcher(cloudName).matches()) {
            throw new IllegalStateException("CLOUDINARY_CLOUD_NAME is missing or invalid");
        }
    }

    public String getCloudName() {
        return cloudName;
    }

    public void setCloudName(String cloudName) {
        this.cloudName = cloudName;
    }
}
