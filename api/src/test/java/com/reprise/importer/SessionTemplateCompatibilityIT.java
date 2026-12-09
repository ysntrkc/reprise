package com.reprise.importer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;

import com.reprise.AbstractIntegrationTest;
import com.reprise.export.ExportProfile;
import com.reprise.security.CurrentUser;
import com.reprise.user.Role;

@AutoConfigureMockMvc
class SessionTemplateCompatibilityIT extends AbstractIntegrationTest {

  @Autowired private MockMvc mockMvc;

  private final ProfileDetector detector = new ProfileDetector();

  @Test
  void should_detectTheGeneratedCsvTemplate_asOurSummaryProfile() throws Exception {
    // Given/When
    String csv =
        mockMvc
            .perform(
                get("/api/v1/export/sessions/template")
                    .param("format", "CSV")
                    .with(authentication(token())))
            .andExpect(status().isOk())
            .andExpect(
                header()
                    .string(
                        "Content-Disposition",
                        "attachment; filename=\"reprise-session-template.csv\""))
            .andReturn()
            .getResponse()
            .getContentAsString();
    List<CsvReader.CsvRecord> records = CsvReader.read(csv);

    // Then
    assertThat(records).hasSize(2);
    DetectedProfile detected = detector.detect(records.get(0).fields());
    assertThat(detected.foreign()).isFalse();
    assertThat(detected.profile()).isEqualTo(ExportProfile.SUMMARY);
  }

  private static UsernamePasswordAuthenticationToken token() {
    UUID userId = UUID.fromString("018f2c00-0000-7000-8000-0000000000cc");
    return new UsernamePasswordAuthenticationToken(
        new CurrentUser(userId, "template@example.com", Role.USER), null, List.of());
  }
}
