package com.reprise.migration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;

class SchemaMigrationIT extends AbstractIntegrationTest {

  @Autowired private JdbcTemplate jdbc;

  @AfterEach
  void clean() {
    jdbc.execute(
        "DELETE FROM exercises WHERE owner_id IS NULL AND external_id IN ('shared-key', 'dup-key')");
  }

  private List<String> tableNames() {
    return jdbc.queryForList(
        "SELECT table_name FROM information_schema.tables WHERE table_schema = 'public'",
        String.class);
  }

  /**
   * Schema-qualified like {@link #tableNames()}, and for the same reason: {@code
   * information_schema.columns} spans every schema the session can see, so a same-named table
   * anywhere on the search path — a leftover staging copy, an extension's own table — would satisfy
   * an unqualified lookup and hide a column this migration never created.
   */
  private List<String> columnNames(String table) {
    return jdbc.queryForList(
        "SELECT column_name FROM information_schema.columns "
            + "WHERE table_schema = 'public' AND table_name = ?",
        String.class,
        table);
  }

  private String columnType(String table, String column) {
    return jdbc.queryForObject(
        "SELECT data_type FROM information_schema.columns "
            + "WHERE table_schema = 'public' AND table_name = ? AND column_name = ?",
        String.class,
        table,
        column);
  }

  /**
   * {@code character_maximum_length}, which {@code data_type} does not carry: {@code char(32)} and
   * {@code char(64)} are both reported as {@code character}, so the width has to be asked for
   * separately or a digest column half the size of a SHA-256 hex string passes.
   */
  private Integer columnLength(String table, String column) {
    return jdbc.queryForObject(
        "SELECT character_maximum_length FROM information_schema.columns "
            + "WHERE table_schema = 'public' AND table_name = ? AND column_name = ?",
        Integer.class,
        table,
        column);
  }

  @Test
  void should_createCoreTables_when_migrationsV1ToV4Applied() {
    // given / when
    List<String> tables = tableNames();

    // then
    assertThat(tables)
        .contains(
            "users",
            "refresh_tokens",
            "exercises",
            "routines",
            "routine_exercises",
            "routine_shares",
            "workout_sessions",
            "session_exercises",
            "exercise_sets");
  }

  @Test
  void should_enableRequiredExtensions_when_migrationsApplied() {
    // given / when
    List<String> extensions = jdbc.queryForList("SELECT extname FROM pg_extension", String.class);

    // then: citext backs case-insensitive email, pgcrypto is used by later work, and pg_trgm is
    // what makes word_similarity() exist at all. This enumeration is the test that catches a
    // missing extension, so every extension the schema depends on has to be named in it.
    assertThat(extensions).contains("citext", "pgcrypto", "pg_trgm");
  }

  @Test
  void should_haveTrigramExtension_when_migrationsHaveRun() {
    // given / when
    Integer installed =
        jdbc.queryForObject(
            "SELECT count(*) FROM pg_extension WHERE extname = 'pg_trgm'", Integer.class);

    // then: word_similarity() does not exist without it, and every search would fail at runtime
    assertThat(installed).isEqualTo(1);
  }

  @Test
  void should_useCitextForEveryEmailColumn_when_migrationsApplied() {
    // given / when: every email column in the schema, not only users.email — invites.email
    // binds an invitation to one address and is compared the same way. Enumerating them means
    // a table added later cannot introduce a case-sensitive one unnoticed.
    List<String> emailColumns =
        jdbc.queryForList(
            "SELECT table_name || '.' || udt_name FROM information_schema.columns "
                + "WHERE table_schema = 'public' AND column_name = 'email' ORDER BY 1",
            String.class);

    // then: citext on both, and for different reasons. users.email is matched by the database, so
    // the type is what makes a login case-insensitive without LOWER() on either side. invites.email
    // is matched in Java, and InviteService folds case there *because* the column is citext — turn
    // it into varchar and the code goes on treating "Ada@x" and "ada@x" as one bound address while
    // the database treats them as two. Nothing else catches that: Hibernate's ddl-auto validation
    // accepts a varchar column against Invite's columnDefinition = "citext" and the context starts.
    assertThat(emailColumns).containsExactly("invites.citext", "users.citext");
  }

  @Test
  void should_useArrayAndJsonbTypes_when_exercisesTableCreated() {
    // given / when
    String muscles =
        jdbc.queryForObject(
            "SELECT udt_name FROM information_schema.columns "
                + "WHERE table_name = 'exercises' AND column_name = 'primary_muscles'",
            String.class);
    String instructions =
        jdbc.queryForObject(
            "SELECT udt_name FROM information_schema.columns "
                + "WHERE table_name = 'exercises' AND column_name = 'instructions'",
            String.class);

    // then: _text is PostgreSQL's internal name for text[]
    assertThat(muscles).isEqualTo("_text");
    assertThat(instructions).isEqualTo("jsonb");
  }

  @Test
  void should_createTheMuscleGinIndex_when_exercisesTableCreated() {
    // given / when
    List<String> indexes =
        jdbc.queryForList(
            "SELECT indexname FROM pg_indexes WHERE tablename = 'exercises'", String.class);

    // then: the other GIN index V2 created, idx_exercises_search, is gone as of V14 — the test
    // below owns that half now
    assertThat(indexes).contains("idx_exercises_muscles");
  }

  @Test
  void should_replaceTheFullTextIndexWithATrigramIndex_when_migrationsHaveRun() {
    // given / when
    List<String> indexes =
        jdbc.queryForList(
            "SELECT indexname FROM pg_indexes WHERE tablename = 'exercises'", String.class);

    // then
    assertThat(indexes)
        .contains("idx_exercises_name_trgm")
        .as("the tsvector index is unused once search moves to pg_trgm")
        .doesNotContain("idx_exercises_search");
  }

  @Test
  void should_forbidTwoLiveExercisesWithOneNameForOneOwner_when_migrationsHaveRun() {
    // given / when
    List<String> definition =
        jdbc.queryForList(
            "SELECT indexdef FROM pg_indexes WHERE indexname = 'idx_exercises_owner_name'",
            String.class);

    // then: partial on both columns — the catalogue may repeat a name, and a tombstone must not
    // block the owner from creating the name again
    assertThat(definition)
        .singleElement()
        .asString()
        .contains("UNIQUE")
        .contains("owner_id")
        .contains("name_normalized")
        .contains("owner_id IS NOT NULL")
        .contains("deleted_at IS NULL");
  }

  @Test
  void should_neverDefaultPrimaryKeys_when_tablesCreated() {
    // given / when: ids come from the client or the service, never the database
    List<String> defaulted =
        jdbc.queryForList(
            "SELECT table_name FROM information_schema.columns "
                + "WHERE table_schema = 'public' AND column_name = 'id' "
                + "AND column_default IS NOT NULL",
            String.class);

    // then
    assertThat(defaulted).isEmpty();
  }

  @Test
  void should_createAllTwentyThreeTables_when_everyMigrationApplied() {
    // given / when
    List<String> tables = tableNames();

    // then: V19 added symptom_issues and V20 dropped data_export_requests, leaving twenty tables,
    // including Flyway's history table; V26 added the three oauth tables.
    // (hence twenty-three)
    assertThat(tables)
        .contains(
            "body_measurements",
            "symptom_entries",
            "symptom_issues",
            "api_tokens",
            "api_token_scopes",
            "push_subscriptions",
            "reminders",
            "places",
            "oauth_grants",
            "oauth_grant_scopes",
            "oauth_tokens");
    // personal_records is gone (V18): PersonalRecordsTableGoneIT pins that fact directly.
    assertThat(tables).doesNotContain("data_export_requests").hasSize(23);
  }

  @Test
  void should_createAuthSupportTables_when_migrationsV11AndV12Applied() {
    // given / when
    List<String> tables = tableNames();

    // then
    assertThat(tables).contains("invites", "password_reset_tokens");
  }

  @Test
  void should_storeOnlyDigestsOfInviteAndResetTokens_when_authTablesCreated() {
    // given / when: raw codes are shown once and never persisted, so the only column
    // that could hold one is a fixed-width digest
    List<String> inviteColumns = columnNames("invites");
    List<String> resetColumns = columnNames("password_reset_tokens");
    String codeType = columnType("invites", "code_hash");
    String tokenType = columnType("password_reset_tokens", "token_hash");

    // then: fixed-width, and exactly 64 characters wide. The width is half the assertion.
    // TokenHasher renders a SHA-256 digest as 64 hex characters, and data_type reports char(32)
    // and char(64) alike as "character"; Hibernate's ddl-auto validation does not compare widths
    // either — a char(32) column starts the context perfectly happily — so nothing but this
    // stands between the migration and a column no digest fits in.
    assertThat(inviteColumns).contains("code_hash", "created_by", "accepted_by", "email");
    assertThat(inviteColumns).doesNotContain("code", "raw_code");
    assertThat(codeType).isEqualTo("character");
    assertThat(columnLength("invites", "code_hash")).isEqualTo(64);
    assertThat(resetColumns).contains("token_hash", "user_id", "expires_at", "used_at");
    assertThat(resetColumns).doesNotContain("token", "raw_token");
    assertThat(tokenType).isEqualTo("character");
    assertThat(columnLength("password_reset_tokens", "token_hash")).isEqualTo(64);
  }

  @Test
  void should_enforceUniqueTokenDigests_when_authIndexesCreated() {
    // given / when: both indexes exist to make a duplicate digest impossible, not to make a
    // lookup fast. InviteService and PasswordResetService each read a row by digest and act on
    // at most one; a non-unique replacement would serve those reads exactly as well and let two
    // rows share a code — so the index name alone proves nothing and indisunique has to be read.
    List<String> unique =
        jdbc.queryForList(
            "SELECT c.relname FROM pg_index i "
                + "JOIN pg_class c ON c.oid = i.indexrelid "
                + "JOIN pg_namespace n ON n.oid = c.relnamespace "
                + "WHERE n.nspname = 'public' AND i.indisunique AND i.indpred IS NULL "
                + "AND c.relname IN ('idx_invites_code', 'idx_password_reset_tokens_hash') "
                + "ORDER BY 1",
            String.class);

    // then: both present and both unique — a missing index fails this as loudly as a
    // non-unique one, and a partial index is excluded because it constrains only its predicate
    assertThat(unique).containsExactly("idx_invites_code", "idx_password_reset_tokens_hash");
  }

  @Test
  void should_storeSymptomDescriptionAsBytes_when_symptomTableCreated() {
    // given / when: BR-10 - free text is never written in plaintext
    String type =
        jdbc.queryForObject(
            "SELECT udt_name FROM information_schema.columns "
                + "WHERE table_name = 'symptom_entries' AND column_name = 'description_encrypted'",
            String.class);

    // then
    assertThat(type).isEqualTo("bytea");
  }

  @Test
  void should_createEncryptedSymptomColumnsAndIndexedReferences_when_v19Applied() {
    // Given/When
    List<String> issueColumns = columnNames("symptom_issues");
    List<String> entryColumns = columnNames("symptom_entries");
    List<String> indexes =
        jdbc.queryForList(
            "SELECT indexname FROM pg_indexes WHERE schemaname = 'public' "
                + "AND tablename IN ('symptom_entries', 'symptom_issues')",
            String.class);
    List<String> newForeignKeys =
        jdbc.queryForList(
            "SELECT conname FROM pg_constraint WHERE contype = 'f' AND conname IN "
                + "('fk_symptom_issues_user', 'fk_symptoms_exercise', 'fk_symptoms_issue')",
            String.class);
    List<String> checks =
        jdbc.queryForList(
            "SELECT conname FROM pg_constraint WHERE contype = 'c' "
                + "AND conrelid IN ('symptom_entries'::regclass, 'symptom_issues'::regclass)",
            String.class);

    // Then
    assertThat(issueColumns)
        .contains(
            "id",
            "user_id",
            "title_encrypted",
            "body_region",
            "opened_on",
            "resolved_on",
            "version",
            "deleted_at",
            "client_updated_at",
            "created_at",
            "updated_at")
        .doesNotContain("title");
    assertThat(entryColumns)
        .contains(
            "client_updated_at",
            "related_exercise_id",
            "custom_exercise_name_encrypted",
            "issue_id")
        .doesNotContain("custom_exercise_name");
    assertThat(columnType("symptom_issues", "title_encrypted")).isEqualTo("bytea");
    assertThat(columnType("symptom_entries", "custom_exercise_name_encrypted")).isEqualTo("bytea");
    assertThat(indexes)
        .contains("idx_symptom_issues_user", "idx_symptoms_exercise", "idx_symptoms_issue");
    assertThat(newForeignKeys)
        .containsExactlyInAnyOrder(
            "fk_symptom_issues_user", "fk_symptoms_exercise", "fk_symptoms_issue");
    assertThat(checks)
        .contains("chk_symptom_issues_resolved", "chk_symptoms_exercise_identity")
        .noneMatch(name -> name.contains("body_region"));
  }

  @Test
  void should_enforceOneMeasurementPerDay_when_rowIsNotDeleted() {
    // given: BR-04
    List<String> indexes =
        jdbc.queryForList(
            "SELECT indexdef FROM pg_indexes WHERE indexname = 'idx_measurements_user_date'",
            String.class);

    // then
    assertThat(indexes)
        .singleElement()
        .asString()
        .contains("UNIQUE")
        .contains("deleted_at IS NULL");
  }

  @Test
  void should_indexTheMeasurementChangeFeed_when_migrationV35Applied() {
    // given / when: V35 enrols body_measurements in the change feed, which walks
    // (user_id, updated_at) like idx_sessions_sync. Unfiltered, so tombstones are served too.
    List<String> indexes =
        jdbc.queryForList(
            "SELECT indexdef FROM pg_indexes WHERE indexname = 'idx_measurements_sync'",
            String.class);

    // then
    assertThat(indexes)
        .singleElement()
        .asString()
        .contains("body_measurements")
        .contains("(user_id, updated_at)")
        .doesNotContain("WHERE");
  }

  @Test
  void should_applyCleanly_when_migrationsRunAgainstAFreshDatabase() {
    // given / when: every migration succeeded, none pending or failed
    Integer failed =
        jdbc.queryForObject(
            "SELECT count(*) FROM flyway_schema_history WHERE success = false", Integer.class);
    Integer applied =
        jdbc.queryForObject("SELECT count(*) FROM flyway_schema_history", Integer.class);

    // then: the literal count catches a migration that did not run or ran twice.
    assertThat(failed).isZero();
    assertThat(applied).isEqualTo(35);
  }

  @Test
  void should_recordWhenTheCredentialWasSet_when_migrationV13Applied() {
    // given: an access token is a signed bearer credential that no table is consulted for, so
    // one issued before a password change kept working for the rest of its fifteen minutes.
    // The token now carries this column as a claim and the filter refuses a token that does not
    // match it — which only works if every row has a value, on every path that creates one.
    List<String> column =
        jdbc.queryForList(
            "SELECT data_type || '/' || is_nullable || '/' || coalesce(column_default, 'none') "
                + "FROM information_schema.columns "
                + "WHERE table_schema = 'public' AND table_name = 'users' "
                + "AND column_name = 'credentials_changed_at'",
            String.class);

    // then: NOT NULL, so "no value" can never be mistaken for "never changed"; and defaulted, so
    // a row inserted by hand or by a seed script gets the fail-safe answer — a credential as new
    // as the row, which no token predating the insert can match. Hibernate writes the column on
    // every insert, so the default can never mask an application that forgot to.
    assertThat(column).containsExactly("timestamp with time zone/NO/now()");
  }

  @Test
  void should_indexEveryForeignKeyColumn_when_schemaCreated() {
    // given: the purge pipeline deletes user data table by table through these foreign keys,
    // and without a covering index every parent delete is a sequential scan of the child.
    // A partial index does not count — it cannot serve rows outside its predicate.
    List<String> multiColumn =
        jdbc.queryForList(
            "SELECT conname FROM pg_constraint c "
                + "JOIN pg_namespace n ON n.oid = c.connamespace "
                + "WHERE n.nspname = 'public' AND c.contype = 'f' "
                + "AND cardinality(c.conkey) > 1",
            String.class);

    // when
    List<String> unindexed =
        jdbc.queryForList(
            "SELECT t.relname || '.' || a.attname FROM pg_constraint c "
                + "JOIN pg_class t ON t.oid = c.conrelid "
                + "JOIN pg_namespace n ON n.oid = t.relnamespace "
                + "JOIN pg_attribute a ON a.attrelid = c.conrelid AND a.attnum = c.conkey[1] "
                + "WHERE n.nspname = 'public' AND c.contype = 'f' "
                + "AND cardinality(c.conkey) = 1 "
                + "AND NOT EXISTS ("
                + "  SELECT 1 FROM pg_index i "
                + "  WHERE i.indrelid = c.conrelid AND i.indpred IS NULL "
                + "  AND i.indkey[0] = c.conkey[1]) "
                + "ORDER BY 1",
            String.class);

    // then: the leading-column check assumes single-column foreign keys, so a future
    // composite key must extend this test rather than silently bypass it
    assertThat(multiColumn).isEmpty();
    assertThat(unindexed).isEmpty();
  }

  @Test
  void should_defaultVersionToZero_when_rowIsInsertedOutsideHibernate() {
    // given / when: Hibernate seeds @Version at 0 and always writes the column explicitly,
    // so the SQL default only matters for seed scripts and manual inserts — if it said 1,
    // rows created outside the application would start one version ahead and hand every
    // client a spurious 409 on its first edit
    // data_type = 'integer' keeps flyway_schema_history's own varchar version column out
    List<String> defaults =
        jdbc.queryForList(
            "SELECT DISTINCT column_default FROM information_schema.columns "
                + "WHERE table_schema = 'public' AND column_name = 'version' "
                + "AND data_type = 'integer'",
            String.class);

    // then
    assertThat(defaults).containsExactly("0");
  }

  @Test
  void should_neverCascadeDeletes_when_foreignKeysCreated() {
    // given / when: user-data foreign keys have no ON DELETE CASCADE; the planned purge
    // pipeline must explicitly account for their rows. confdeltype 'c' denotes CASCADE.
    List<String> cascading =
        jdbc.queryForList(
            "SELECT c.conname FROM pg_constraint c "
                + "JOIN pg_class t ON t.oid = c.conrelid "
                + "JOIN pg_namespace n ON n.oid = t.relnamespace "
                + "WHERE n.nspname = 'public' AND c.contype = 'f' AND c.confdeltype = 'c'",
            String.class);
    Integer total =
        jdbc.queryForObject(
            "SELECT count(*) FROM pg_constraint c "
                + "JOIN pg_class t ON t.oid = c.conrelid "
                + "JOIN pg_namespace n ON n.oid = t.relnamespace "
                + "WHERE n.nspname = 'public' AND c.contype = 'f'",
            Integer.class);

    // then: the query really does see the foreign keys, and none of them cascades. The
    // bound is a floor, not an equality, so an additive migration does not fail it.
    assertThat(total).isGreaterThanOrEqualTo(28);
    assertThat(cascading).isEmpty();
  }

  @Test
  void should_carryClientUpdatedAtOnAggregateRootsOnly_when_schemaCreated() {
    // given / when: only roots the client mutates offline carry the client clock.
    List<String> tables =
        jdbc.queryForList(
            "SELECT table_name FROM information_schema.columns "
                + "WHERE table_schema = 'public' AND column_name = 'client_updated_at'",
            String.class);

    // then
    assertThat(tables)
        .containsExactlyInAnyOrder(
            "routines",
            "workout_sessions",
            "places",
            "symptom_entries",
            "symptom_issues",
            "body_measurements");
  }

  @Test
  void should_carryClientStampVersionBesideEveryClientStamp_when_migrationV33Applied() {
    // given / when: the version a stamp was written at lives beside each client stamp, nullable
    // because rows from before V33 have no known stamp version.
    List<String> tables =
        jdbc.queryForList(
            "SELECT table_name FROM information_schema.columns WHERE table_schema = 'public' "
                + "AND column_name = 'client_stamp_version' AND is_nullable = 'YES' "
                + "AND data_type = 'integer'",
            String.class);

    // then
    assertThat(tables)
        .containsExactlyInAnyOrder(
            "routines",
            "workout_sessions",
            "places",
            "symptom_entries",
            "symptom_issues",
            "body_measurements");
  }

  @Test
  void should_carryClientMutationIdBesideEveryClientStamp_when_migrationV34Applied() {
    // given / when: the id of the push that wrote a stamp lives beside the stamp version, nullable
    // because rows from before V34 and writes without an id have none.
    List<String> tables =
        jdbc.queryForList(
            "SELECT table_name FROM information_schema.columns WHERE table_schema = 'public' "
                + "AND column_name = 'client_mutation_id' AND is_nullable = 'YES' "
                + "AND data_type = 'uuid'",
            String.class);

    // then
    assertThat(tables)
        .containsExactlyInAnyOrder(
            "routines",
            "workout_sessions",
            "places",
            "symptom_entries",
            "symptom_issues",
            "body_measurements");
  }

  @Test
  void should_letTwoSourcesShareAnExternalId_when_migrationV22Applied() {
    // given: the same upstream key in two different feeds
    insertCatalogueRow("FREE_EXERCISE_DB", "shared-key");

    // when
    insertCatalogueRow("WGER", "shared-key");

    // then: both rows exist; uniqueness is per source
    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM exercises WHERE external_id = 'shared-key'", Integer.class))
        .isEqualTo(2);
  }

  @Test
  void should_refuseARepeatedExternalId_when_bothRowsShareASource() {
    // given
    insertCatalogueRow("WGER", "dup-key");

    // when / then
    assertThatThrownBy(() -> insertCatalogueRow("WGER", "dup-key"))
        .isInstanceOf(DataIntegrityViolationException.class)
        .hasMessageContaining("idx_exercises_source_external");
  }

  @Test
  void should_refuseAnUnknownLicenceCode_when_migrationV22Applied() {
    // when / then
    assertThatThrownBy(
            () ->
                jdbc.update(
                    "INSERT INTO exercises (id, name, name_normalized, source, license_code)"
                        + " VALUES (?, 'x', 'x', 'WGER', 'CC-BY-NC-4.0')",
                    UuidV7.generate()))
        .isInstanceOf(DataIntegrityViolationException.class)
        .hasMessageContaining("chk_exercises_license_code");
  }

  private void insertCatalogueRow(String source, String externalId) {
    jdbc.update(
        "INSERT INTO exercises (id, external_id, name, name_normalized, source)"
            + " VALUES (?, ?, 'Probe', 'probe', ?)",
        UuidV7.generate(),
        externalId,
        source);
  }
}
