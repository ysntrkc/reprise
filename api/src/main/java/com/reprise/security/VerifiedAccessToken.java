package com.reprise.security;

/** Principal and credential stamp verified against the account during JWT authentication. */
public record VerifiedAccessToken(CurrentUser user, long credentialsStamp) {}
