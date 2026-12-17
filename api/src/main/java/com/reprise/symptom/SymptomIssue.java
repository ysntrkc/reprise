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
@Table(name = "symptom_issues")
@Getter
@Setter
public class SymptomIssue extends SyncableEntity implements ClientStamped {

  @Column(name = "user_id", nullable = false)
  private UUID userId;

  @Convert(converter = EncryptedStringConverter.class)
  @Column(name = "title_encrypted", nullable = false, columnDefinition = "bytea")
  private String title;

  @Column(name = "body_region", length = 40)
  private String bodyRegion;

  @Column(name = "opened_on", nullable = false)
  private LocalDate openedOn;

  @Column(name = "resolved_on")
  private LocalDate resolvedOn;

  @Column(name = "client_updated_at")
  private Instant clientUpdatedAt;

  @Column(name = "client_stamp_version", insertable = false, updatable = false)
  private Integer clientStampVersion;

  @Column(name = "client_mutation_id", insertable = false, updatable = false)
  private UUID clientMutationId;
}
