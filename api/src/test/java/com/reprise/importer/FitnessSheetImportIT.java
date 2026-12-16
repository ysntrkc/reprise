package com.reprise.importer;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import com.reprise.AbstractIntegrationTest;
import com.reprise.importer.dto.request.ImportConfirmRequest;
import com.reprise.importer.dto.request.NameAction;
import com.reprise.importer.dto.request.NameDecision;
import com.reprise.importer.dto.response.ImportPreviewResponse;

@Transactional
class FitnessSheetImportIT extends AbstractIntegrationTest {
  @Autowired private ImportService imports;
  @Autowired private JdbcTemplate jdbc;

  @Test
  void should_linkOnlyAnUnambiguousOwnedPlace_when_confirmingThePreview() throws Exception {
    // Given: Salon is unique for the uploader, Ev is ambiguous, and Park is not theirs.
    UUID owner = fixture.user().id();
    UUID other = fixture.user().id();
    UUID salon = fixture.place(owner, "Salon");
    fixture.place(other, "Salon");
    fixture.place(owner, "Ev");
    fixture.place(owner, "Ev");
    fixture.place(other, "Park");
    ImportPreviewResponse preview;
    try (var csv = getClass().getResourceAsStream("/import/fitness-sheet.csv")) {
      preview = imports.preview(owner, csv.readAllBytes());
    }
    assertThat(preview.problems()).isEmpty();
    List<NameDecision> decisions =
        preview.unresolvedNames().stream()
            .map(name -> new NameDecision(name.name(), NameAction.CREATE, null))
            .toList();

    // When
    var result = imports.confirm(owner, new ImportConfirmRequest(preview.rows(), decisions));

    // Then
    assertThat(result.created()).isEqualTo(3);
    assertThat(
            jdbc.queryForList(
                "SELECT place_id FROM workout_sessions WHERE user_id = ?", UUID.class, owner))
        .containsExactlyInAnyOrder(salon, null, null);
  }
}
