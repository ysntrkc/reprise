package com.reprise.common.web;

import com.reprise.exception.InvalidRequestException;

/** The {@code If-Match} header every conditional write requires. */
public final class ConditionalRequests {

  private ConditionalRequests() {}

  /**
   * BR-07 makes {@code If-Match} mandatory on a conditional write, and this is where that is
   * enforced — specification §1 puts reading the header at the controller and comparing it at the
   * service, and the two halves stay there. This only guards against a caller who omitted the
   * header at all; the version comparison itself happens in the service, never here.
   *
   * <p>Bound optional by the controllers and checked here rather than declared {@code required =
   * true}. Both answer 400: {@code GlobalExceptionHandler} names {@code
   * MissingRequestHeaderException}, so the advice is the floor under any endpoint that binds one.
   * What this check buys is the refusal in the endpoint's own vocabulary: {@code
   * VALIDATION_FAILED}, the code its unknown query parameters already answer with, rather than the
   * status-derived document the transport handler builds. It also runs before the row is loaded, so
   * a client that forgets the header learns nothing about whether the id exists.
   */
  public static int requireIfMatch(Integer ifMatch) {
    if (ifMatch == null) {
      throw new InvalidRequestException("If-Match header is required");
    }
    return ifMatch;
  }
}
