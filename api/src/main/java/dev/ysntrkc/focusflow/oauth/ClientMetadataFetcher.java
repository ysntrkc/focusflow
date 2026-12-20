package dev.ysntrkc.focusflow.oauth;

interface ClientMetadataFetcher {
  ClientDocument fetch(String clientId);
}
