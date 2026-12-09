package com.reprise.oauth.dto;

/** Where the PWA sends the browser next: back to the assistant. */
public record ConsentRedirectResponse(String redirectTo) {}
