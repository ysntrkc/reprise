package com.reprise.oauth;

/** Reads a client's metadata document from its URL. */
interface ClientMetadataFetcher {

  /**
   * @throws UntrustedClientException on any failure to obtain a valid document
   */
  ClientDocument fetch(String clientIdUrl);
}
