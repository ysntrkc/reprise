package com.reprise.oauth.dto;

import java.util.List;

import jakarta.validation.constraints.NotNull;

/** The scopes the user chose to grant, as wire names. */
public record ApproveRequest(@NotNull List<String> scopes) {}
