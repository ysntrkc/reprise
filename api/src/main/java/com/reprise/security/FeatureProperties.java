package com.reprise.security;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Switches token write access independently of JWT access. */
@ConfigurationProperties(prefix = "app.features")
public record FeatureProperties(boolean mcpWriteTools) {}
