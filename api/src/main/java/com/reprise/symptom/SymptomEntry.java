package com.reprise.symptom;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

import com.reprise.common.entity.ClientStamped;
import com.reprise.common.entity.SyncableEntity;
import com.reprise.security.crypto.EncryptedStringConverter;

import lombok.Getter;
import lombok.Setter;

@Entity
@Table(name = "symptom_entries")
@Getter
@Setter
public class SymptomEntry extends SyncableEntity implements ClientStamped {

  @Column(name = "user_id", nullable = false)
  private UUID userId;

  @Column(name = "occurred_on", nullable = false)
  private LocalDate occurredOn;

  @Column(name = "body_region", nullable = false, length = 40)
  private String bodyRegion;

  @Column(name = "severity", nullable = false)
  private short severity;

  @Convert(converter = EncryptedStringConverter.class)
  @Column(name = "description_encrypted", columnDefinition = "bytea")
  private String description;

  @Column(name = "related_session_id")
  private UUID relatedSessionId;

  @Column(name = "related_exercise_id")
  private UUID relatedExerciseId;

  @Convert(converter = EncryptedStringConverter.class)
  @Column(name = "custom_exercise_name_encrypted", columnDefinition = "bytea")
  private String customExerciseName;

  @Column(name = "issue_id")
  private UUID issueId;

  @Column(name = "client_updated_at")
  private Instant clientUpdatedAt;

  @Column(name = "client_stamp_version", insertable = false, updatable = false)
  private Integer clientStampVersion;

  @Column(name = "client_mutation_id", insertable = false, updatable = false)
  private UUID clientMutationId;
}
