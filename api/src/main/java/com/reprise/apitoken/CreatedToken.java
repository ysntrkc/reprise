package com.reprise.apitoken;

/** Creation result; the raw credential is returned only once. */
record CreatedToken(ApiToken row, String raw) {}
