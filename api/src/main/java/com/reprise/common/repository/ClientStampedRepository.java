package com.reprise.common.repository;

import java.util.UUID;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.NoRepositoryBean;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import com.reprise.common.entity.ClientStamped;
import com.reprise.common.entity.SyncableEntity;

@NoRepositoryBean
public interface ClientStampedRepository<T extends SyncableEntity & ClientStamped>
    extends Repository<T, UUID> {

  /**
   * Call after flushing a write that supplied a stamp, inside the same transaction. {@code
   * versionBefore} is the row's version before the write ({@code null} for an insert): a write that
   * did not advance it changed nothing, and recording it would make an older stamp look current.
   */
  default void recordClientStampVersion(T row, Integer versionBefore) {
    if (row.getClientUpdatedAt() != null
        && !row.getVersion().equals(versionBefore)
        && updateClientStampVersion(row.getId(), row.getVersion()) == 1) {
      row.setClientStampVersion(row.getVersion());
    }
  }

  // The version guard also protects a no-op flush that did not lock the row.
  @Modifying
  @Query(
      """
      UPDATE #{#entityName} r SET r.clientStampVersion = :writtenVersion
      WHERE r.id = :id AND r.version = :writtenVersion
      """)
  int updateClientStampVersion(
      @Param("id") UUID id, @Param("writtenVersion") Integer writtenVersion);
}
