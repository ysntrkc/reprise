package com.reprise.sync;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.reprise.sync.dto.response.ChangeResponse;

import tools.jackson.databind.ObjectMapper;

class ChangeResponseSerializationTest {

  private final ObjectMapper mapper = new ObjectMapper();

  @Test
  void should_writePayloadFieldsAtTheTopLevel_when_serialisingAChange() {
    // given: a change carrying a routine's own fields
    Map<String, Object> fields = new LinkedHashMap<>();
    fields.put("id", "0199aa00-0000-7000-8000-000000000001");
    fields.put("name", "Push A");
    fields.put("exercises", java.util.List.of());
    ChangeResponse change = new ChangeResponse(SyncEntityType.ROUTINE, fields);

    // when
    String json = mapper.writeValueAsString(change);

    // then: siblings, not a wrapper. An older bundle's shape rules look for `exercises` and
    // `name` at the top level; nesting them under `payload` would leave it unable to classify
    // the row, and `runSync` advances its cursor past anything it cannot classify.
    assertThat(json).contains("\"entityType\":\"ROUTINE\"");
    assertThat(json).contains("\"name\":\"Push A\"");
    assertThat(json).doesNotContain("\"payload\"");
    assertThat(json).doesNotContain("\"fields\"");
  }
}
