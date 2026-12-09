package com.reprise.auth.dto.response;

import com.reprise.user.dto.response.UserResponse;

/** {@code expiresIn} is the access token's remaining life in seconds. */
public record TokenPairResponse(
    String accessToken, String refreshToken, long expiresIn, UserResponse user) {}
