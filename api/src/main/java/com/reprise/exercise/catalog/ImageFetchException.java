package com.reprise.exercise.catalog;

/** A remote failure that skips one file: the image mirror counts it and moves on to the next. */
final class ImageFetchException extends RuntimeException {

  ImageFetchException(String message) {
    super(message);
  }

  ImageFetchException(String message, Throwable cause) {
    super(message, cause);
  }
}
