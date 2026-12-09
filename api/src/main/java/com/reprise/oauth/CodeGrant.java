package com.reprise.oauth;

import java.util.Set;
import java.util.UUID;

import com.reprise.apitoken.ApiScope;

/** What an authorization code stands for until the token endpoint redeems it. */
record CodeGrant(
    UUID userId,
    VerifiedClient client,
    String codeChallenge,
    String resource,
    Set<ApiScope> scopes) {}
