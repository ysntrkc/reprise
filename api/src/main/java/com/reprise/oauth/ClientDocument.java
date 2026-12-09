package com.reprise.oauth;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

/** The parts of an OAuth Client ID Metadata Document that Reprise reads. */
@JsonIgnoreProperties(ignoreUnknown = true)
record ClientDocument(
    @JsonProperty("client_id") String clientId,
    @JsonProperty("redirect_uris") List<String> redirectUris,
    @JsonProperty("token_endpoint_auth_method") String tokenEndpointAuthMethod,
    @JsonProperty("token_endpoint_auth_methods_supported")
        List<String> tokenEndpointAuthMethodsSupported,
    @JsonProperty("response_types") List<String> responseTypes) {}
