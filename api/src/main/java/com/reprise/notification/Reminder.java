package com.reprise.notification;

import java.time.Instant;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import com.reprise.common.entity.BaseEntity;

import lombok.Getter;
import lombok.Setter;

/** A weekly reminder: the days, the local time and the zone it is read in. */
@Entity
@Table(name = "reminders")
@Getter
@Setter
class Reminder extends BaseEntity {

  @Column(name = "user_id", nullable = false)
  private UUID userId;

  /** 1 = Monday to 7 = Sunday. */
  @JdbcTypeCode(SqlTypes.ARRAY)
  @Column(name = "days_of_week", nullable = false, columnDefinition = "smallint[]")
  private List<Short> daysOfWeek;

  @Convert(converter = TimeOfDayConverter.class)
  @Column(name = "time_of_day", nullable = false)
  private LocalTime timeOfDay;

  @Column(name = "timezone", nullable = false, length = 64)
  private String timezone;

  /** Replaces the notification body when set; the API does not write it. */
  @Column(name = "message", length = 160)
  private String message;

  @Column(name = "is_enabled", nullable = false)
  private boolean enabled = true;

  /** The occurrence last claimed for sending, not the moment the send happened. */
  @Column(name = "last_sent_at")
  private Instant lastSentAt;
}
