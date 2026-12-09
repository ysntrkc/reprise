package com.reprise.analytics;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import com.reprise.AbstractIntegrationTest;

/**
 * The table V6 created and nothing ever wrote to. Personal records are derived on read, so a table
 * that could disagree with the derivation must not exist to be trusted by accident.
 */
class PersonalRecordsTableGoneIT extends AbstractIntegrationTest {

  @Autowired private JdbcTemplate jdbc;

  @Test
  void should_notExist_when_migrationsHaveRun() {
    // given / when
    Integer count =
        jdbc.queryForObject(
            "SELECT count(*) FROM information_schema.tables "
                + "WHERE table_schema = 'public' AND table_name = 'personal_records'",
            Integer.class);

    // then
    assertThat(count).isZero();
  }
}
