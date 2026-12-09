package com.reprise.export.writer;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.function.Function;

import org.junit.jupiter.api.Test;

import com.reprise.export.ColumnDefinition;

class CsvEncoderTest {

  private final CsvEncoder encoder = new CsvEncoder();

  @Test
  void should_writeHeadersAndRows_forAnArbitraryRowType() {
    // Given
    List<CellColumn> columns =
        List.of(new CellColumn("name", Cell::name), new CellColumn("value", Cell::value));

    // When
    String csv = write(List.of(new Cell("Squat", "100.0")), columns);

    // Then
    assertThat(csv).isEqualTo("name,value\r\nSquat,100.0\r\n");
  }

  @Test
  void should_quoteCommaQuoteAndNewline_accordingToRfc4180() {
    // Given
    List<Cell> rows =
        List.of(
            new Cell("comma", "felt strong, back tight"),
            new Cell("quote", "called it a \"deload\""),
            new Cell("newline", "line one\nline two"));

    // When
    String csv = write(rows, List.of(new CellColumn("value", Cell::value)));

    // Then
    assertThat(csv)
        .isEqualTo(
            "value\r\n"
                + "\"felt strong, back tight\"\r\n"
                + "\"called it a \"\"deload\"\"\"\r\n"
                + "\"line one\nline two\"\r\n");
  }

  @Test
  void should_endEveryRecordWithCrLf() {
    // Given/When
    byte[] bytes =
        writeBytes(List.of(new Cell("one", "1")), List.of(new CellColumn("value", Cell::value)));

    // Then
    assertThat(bytes).endsWith("\r\n".getBytes(StandardCharsets.UTF_8));
  }

  @Test
  void should_writeTurkishCharacters_asUtf8Bytes() {
    // Given
    String value = "göğüs günü: sırt ağrısı yok, İyi geçti, çalışıldı";

    // When
    byte[] bytes =
        writeBytes(List.of(new Cell("note", value)), List.of(new CellColumn("value", Cell::value)));

    // Then
    assertThat(indexOf(bytes, value.getBytes(StandardCharsets.UTF_8))).isNotEqualTo(-1);
  }

  @Test
  void should_flushWithoutClosing_theCallersStream() {
    // Given
    NonClosingProbeStream out = new NonClosingProbeStream();

    // When
    encoder.write(
        List.of(new Cell("one", "1")), List.of(new CellColumn("value", Cell::value)), out);

    // Then
    assertThat(out.closed).isFalse();
    assertThat(out.toByteArray()).isNotEmpty();
  }

  private String write(List<Cell> rows, List<CellColumn> columns) {
    return new String(writeBytes(rows, columns), StandardCharsets.UTF_8);
  }

  private byte[] writeBytes(List<Cell> rows, List<CellColumn> columns) {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    encoder.write(rows, columns, out);
    return out.toByteArray();
  }

  private static int indexOf(byte[] haystack, byte[] needle) {
    outer:
    for (int i = 0; i <= haystack.length - needle.length; i++) {
      for (int j = 0; j < needle.length; j++) {
        if (haystack[i + j] != needle[j]) {
          continue outer;
        }
      }
      return i;
    }
    return -1;
  }

  private record Cell(String name, String value) {}

  private record CellColumn(String header, Function<Cell, String> extractor)
      implements ColumnDefinition<Cell> {

    @Override
    public String read(Cell row) {
      return extractor.apply(row);
    }
  }

  private static final class NonClosingProbeStream extends ByteArrayOutputStream {
    private boolean closed;

    @Override
    public void close() throws IOException {
      closed = true;
    }
  }
}
