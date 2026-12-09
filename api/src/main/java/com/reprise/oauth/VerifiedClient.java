package com.reprise.oauth;

/** A client whose document was fetched and whose requested return address it declared. */
record VerifiedClient(
    String clientId,
    String name,
    String clientHost,
    String redirectUri,
    String redirectHost,
    boolean loopback) {}
