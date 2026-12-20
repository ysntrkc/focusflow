package dev.ysntrkc.focusflow.session;

import java.io.Serializable;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;

@Embeddable
record SessionKey(@Column(name = "user_id") UUID userId, UUID id) implements Serializable {}
