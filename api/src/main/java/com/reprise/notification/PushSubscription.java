package com.reprise.notification;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

import com.reprise.common.entity.BaseEntity;

import lombok.Getter;
import lombok.Setter;

/**
 * One browser's Web Push subscription. The endpoint is a capability URL: whoever holds it can push
 * to that browser, so it is never logged and the table keeps it unique across users.
 */
@Entity
@Table(name = "push_subscriptions")
@Getter
@Setter
class PushSubscription extends BaseEntity {

  @Column(name = "user_id", nullable = false)
  private UUID userId;

  @Column(name = "endpoint", nullable = false)
  private String endpoint;

  /** The browser's 65-byte public point, base64url. */
  @Column(name = "p256dh_key", nullable = false)
  private String p256dhKey;

  /** The browser's 16-byte authentication secret, base64url. */
  @Column(name = "auth_key", nullable = false)
  private String authKey;

  @Column(name = "user_agent", length = 255)
  private String userAgent;

  @Column(name = "last_success_at")
  private Instant lastSuccessAt;

  @Column(name = "last_failure_at")
  private Instant lastFailureAt;
}
