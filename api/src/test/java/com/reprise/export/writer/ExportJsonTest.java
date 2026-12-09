package com.reprise.export.writer;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.annotation.JsonInclude;

import tools.jackson.databind.ObjectWriter;
import tools.jackson.databind.json.JsonMapper;

class ExportJsonTest {

  /** The application's own mapper omits nulls; an export must not inherit that. */
  private final JsonMapper nonNullMapper =
      JsonMapper.builder()
          .changeDefaultPropertyInclusion(
              inclusion ->
                  inclusion
                      .withValueInclusion(JsonInclude.Include.NON_NULL)
                      .withContentInclusion(JsonInclude.Include.NON_NULL))
          .build();

  private record Holder(String present, String absent, List<String> values) {}

  @Test
  void should_writeEveryKeyIncludingNulls_when_theSourceMapperOmitsThem() throws Exception {
    // Given
    ObjectWriter writer = ExportJson.alwaysIncludeWriter(nonNullMapper);
    ByteArrayOutputStream out = new ByteArrayOutputStream();

    // When
    writer.writeValue(out, new Holder("x", null, Arrays.asList("a", null)));

    // Then
    assertThat(out.toString(StandardCharsets.UTF_8))
        .isEqualTo("{\"present\":\"x\",\"absent\":null,\"values\":[\"a\",null]}");
  }

  @Test
  void should_leaveTheTargetOpen_when_writingFinishes() {
    // Given: the stream belongs to the servlet response or the ZIP entry, never to the writer
    TrackedOutputStream out = new TrackedOutputStream();

    // When
    ExportJson.alwaysIncludeWriter(nonNullMapper).writeValue(out, new Holder("x", null, List.of()));

    // Then
    assertThat(out.isClosed()).isFalse();
  }

  private static final class TrackedOutputStream extends ByteArrayOutputStream {
    private boolean closed;

    @Override
    public void close() throws IOException {
      this.closed = true;
      super.close();
    }

    boolean isClosed() {
      return closed;
    }
  }
}
