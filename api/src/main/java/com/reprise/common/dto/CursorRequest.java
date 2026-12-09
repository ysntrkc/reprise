package com.reprise.common.dto;

import com.reprise.exception.InvalidRequestException;

/** Pagination parameters for a list endpoint. A limit of 0 means "unspecified". */
public record CursorRequest(String cursor, int limit) {

  public static final int DEFAULT_LIMIT = 50;
  public static final int MAX_LIMIT = 200;

  /** The paging parameters as the OpenAPI document publishes them on every cursor-paged route. */
  public static final String CURSOR_DESCRIPTION =
      "The nextCursor of the previous page; absent for the first page.";

  public static final String LIMIT_DESCRIPTION =
      "Page size. 0 or absent means "
          + DEFAULT_LIMIT
          + "; a negative value or one above "
          + MAX_LIMIT
          + " is refused with 400.";

  /** Text forms for annotation attributes, which take strings; derived so they cannot drift. */
  public static final String DEFAULT_LIMIT_TEXT = "" + DEFAULT_LIMIT;

  public static final String MAX_LIMIT_TEXT = "" + MAX_LIMIT;

  public CursorRequest {
    if (limit < 0) {
      throw new InvalidRequestException("limit must not be negative");
    }
    if (limit > MAX_LIMIT) {
      throw new InvalidRequestException("limit must not exceed " + MAX_LIMIT);
    }
    limit = limit == 0 ? DEFAULT_LIMIT : limit;
  }
}
