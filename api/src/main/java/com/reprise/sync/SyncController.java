package com.reprise.sync;

import jakarta.validation.Valid;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.reprise.common.dto.CursorRequest;
import com.reprise.security.CurrentUser;
import com.reprise.sync.dto.request.PushRequest;
import com.reprise.sync.dto.response.PullResponse;
import com.reprise.sync.dto.response.PushResponse;
import com.reprise.sync.dto.response.SyncStatusResponse;

import lombok.RequiredArgsConstructor;

/**
 * The three sync routes. Each one binds, takes the caller from the authenticated principal through
 * {@link CurrentUser#require} exactly as {@code WorkoutSessionController} does, and delegates. No
 * rule lives here: the batch bound is declared on {@link PushRequest}, the pushable rule on {@link
 * SyncEntityType}, the page size on {@link CursorRequest}, the cursor's shape in {@code
 * CursorCodec}, and the safety lag in {@link PullAssembler}. Every one of them would be a second,
 * driftable copy if it were restated here.
 *
 * <p>Package-private, in {@code com.reprise.sync} rather than a sub-package: {@link SyncService} is
 * itself package-private, and widening it to reach a sub-package controller would buy nothing.
 *
 * <p>Both failure paths a client meets on these routes are the advice's, not this class's. An
 * oversize batch fails {@code @Valid} and arrives as {@code MethodArgumentNotValidException}; a
 * malformed cursor reaches {@code CursorCodec.decodeInstant} inside the assembler and arrives as
 * {@code InvalidRequestException}. {@code GlobalExceptionHandler} renders both as 400 Problem
 * Details, so neither needs — or gets — a check of its own here.
 */
@RestController
@RequestMapping("/api/v1/sync")
@RequiredArgsConstructor
class SyncController {

  private final SyncService syncService;
  private final PullAssembler pullAssembler;

  /**
   * 200 rather than 201 or 207: a push is not the creation of one resource, and the response body
   * is the whole answer. A per-mutation refusal travels in {@code conflicts} inside this 200 — the
   * batch is not all-or-nothing, and one stale or unpushable mutation must not cost the other 499
   * their durability.
   */
  @PostMapping("/push")
  PushResponse push(
      @AuthenticationPrincipal CurrentUser currentUser, @Valid @RequestBody PushRequest request) {
    return syncService.push(CurrentUser.require(currentUser).userId(), request);
  }

  /**
   * {@code limit} defaults to 0, which {@link CursorRequest} reads as "unspecified" and replaces
   * with its own default — the feed is a list endpoint and does not get a second opinion about how
   * big a page may be. {@code full} is the reload a client past the tombstone horizon needs; {@link
   * PullAssembler#pull} records what it does to the cursor and why.
   *
   * <p>{@code types} is the caller saying which entity types it can mirror — absent means all of
   * them, and an unrecognised name is ignored rather than refused. {@link RequestedTypes} records
   * why that is not a hole in this codebase's fail-fast rule, and {@link PullAssembler#pull}
   * records what the filter does to the cursor and what the client owes because of it.
   *
   * <p>A full pull is paged like any other, with one difference the caller has to know: {@code
   * full} ignores {@code cursor} on every page, not only the first. The continuation of a {@code
   * full=true} page is therefore {@code full=false} with the {@code nextCursor} it returned.
   * Re-sending {@code full=true} alongside that cursor restarts the walk from the beginning, and a
   * client looping on {@code hasMore} that way never reaches the end of the feed.
   */
  @GetMapping("/pull")
  PullResponse pull(
      @AuthenticationPrincipal CurrentUser currentUser,
      @RequestParam(required = false) String cursor,
      @RequestParam(defaultValue = "0") int limit,
      @RequestParam(defaultValue = "false") boolean full,
      @RequestParam(required = false) String types) {
    return pullAssembler.pull(
        CurrentUser.require(currentUser).userId(),
        cursor,
        limit,
        full,
        RequestedTypes.parse(types));
  }

  /** Reads no user rows beyond three aggregates, and is safe to poll. */
  @GetMapping("/status")
  SyncStatusResponse status(@AuthenticationPrincipal CurrentUser currentUser) {
    return syncService.status(CurrentUser.require(currentUser).userId());
  }
}
