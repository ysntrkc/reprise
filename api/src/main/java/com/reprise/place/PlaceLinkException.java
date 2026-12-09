package com.reprise.place;

/** An optional place link that does not resolve for the authenticated owner. */
public class PlaceLinkException extends RuntimeException {

  public PlaceLinkException() {
    super("placeId names no place you can use");
  }
}
