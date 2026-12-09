package com.reprise.security;

/** Verified credential stamp carried from the JWT filter to a request handler. */
public record JwtCredentialStamp(long epochMicros) {}
