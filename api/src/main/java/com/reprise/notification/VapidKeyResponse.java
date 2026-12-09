package com.reprise.notification;

/** The server's public VAPID key, base64url, which a browser needs to subscribe. */
record VapidKeyResponse(String publicKey) {}
