package com.reprise.place;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import com.reprise.common.entity.ClientStamped;
import com.reprise.common.entity.SyncableEntity;
import com.reprise.place.dto.RackEntryDto;

import lombok.Getter;
import lombok.Setter;

/**
 * Somewhere training happens. Three are seeded per user at registration and every one of them is
 * renameable, so this is a row rather than an enum constant.
 *
 * <p>{@code clientUpdatedAt} is declared here rather than on {@link SyncableEntity} for the reason
 * that class's javadoc gives: only tables the client mutates offline carry the column, and mapping
 * it in the superclass fails schema validation on every table that does not.
 *
 * <p>Removal is archiving, never deletion — a session logged two years ago still has to be able to
 * say where it happened. {@code deletedAt} exists because the change feed needs somewhere to carry
 * a tombstone, but no path in the application sets it.
 */
@Entity
@Table(name = "places")
@Getter
@Setter
public class Place extends SyncableEntity implements ClientStamped {

  @Column(name = "owner_id", nullable = false)
  private UUID ownerId;

  @Column(name = "name", nullable = false, length = 60)
  private String name;

  @Column(name = "is_archived", nullable = false)
  private boolean archived;

  @Column(name = "client_updated_at")
  private Instant clientUpdatedAt;

  @Column(name = "client_stamp_version", insertable = false, updatable = false)
  private Integer clientStampVersion;

  @Column(name = "client_mutation_id", insertable = false, updatable = false)
  private UUID clientMutationId;

  @Enumerated(EnumType.STRING)
  @Column(name = "mode", nullable = false, length = 10)
  private PlaceMode mode = PlaceMode.INFERRED;

  /**
   * The optional rack description. Null for a place nobody has described — which arrives at the
   * client as an ABSENT key, not a null one, because `default-property-inclusion: non_null` omits
   * it. Every client-side absence check on this field therefore reads `== null`.
   */
  @JdbcTypeCode(SqlTypes.JSON)
  @Column(name = "equipment")
  private List<RackEntryDto> equipment;
}
