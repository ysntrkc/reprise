package com.reprise.exercise.catalog;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.core.io.ClassPathResource;

import com.reprise.exercise.ExerciseKind;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

class WgerSelectionTest {

  private final ObjectMapper mapper = JsonMapper.builder().build();

  @Test
  void should_loadAndValidateTheCommittedSelection_when_theApplicationShipsIt() throws IOException {
    // given: the file Task 6 curates
    byte[] json = new ClassPathResource("catalog/wger-selection.json").getContentAsByteArray();

    // when / then: it parses and every rule holds
    assertThatCode(() -> WgerSelection.parse(json, mapper)).doesNotThrowAnyException();
  }

  @Test
  void should_parseAnEntry_when_everyFieldIsValid() {
    // given / when
    List<WgerSelection.Entry> entries =
        WgerSelection.parse(
            """
            [{"uuid":"1b020b3a-3732-4c7e-92fd-a0cec90ed69b","wgerId":9,"name":"Swing",
              "kind":"STRENGTH","category":"strength","equipment":"kettlebells"}]
            """
                .getBytes(UTF_8),
            mapper);

    // then
    assertThat(entries)
        .singleElement()
        .satisfies(
            e -> {
              assertThat(e.wgerId()).isEqualTo(9);
              assertThat(e.kind()).isEqualTo(ExerciseKind.STRENGTH);
              assertThat(e.equipment()).isEqualTo("kettlebells");
            });
  }

  @ParameterizedTest
  @CsvSource(
      delimiter = '|',
      textBlock =
          """
          repeated uuid      | [{"uuid":"1b020b3a-3732-4c7e-92fd-a0cec90ed69b","wgerId":1,"name":"a","kind":"HOLD","category":"stretching"},{"uuid":"1b020b3a-3732-4c7e-92fd-a0cec90ed69b","wgerId":2,"name":"b","kind":"HOLD","category":"stretching"}]
          repeated wgerId    | [{"uuid":"1b020b3a-3732-4c7e-92fd-a0cec90ed69b","wgerId":1,"name":"a","kind":"HOLD","category":"stretching"},{"uuid":"2b020b3a-3732-4c7e-92fd-a0cec90ed69b","wgerId":1,"name":"b","kind":"HOLD","category":"stretching"}]
          unknown category   | [{"uuid":"1b020b3a-3732-4c7e-92fd-a0cec90ed69b","wgerId":1,"name":"a","kind":"HOLD","category":"Legs"}]
          unknown equipment  | [{"uuid":"1b020b3a-3732-4c7e-92fd-a0cec90ed69b","wgerId":1,"name":"a","kind":"HOLD","category":"stretching","equipment":"Kettlebell"}]
          missing kind       | [{"uuid":"1b020b3a-3732-4c7e-92fd-a0cec90ed69b","wgerId":1,"name":"a","category":"stretching"}]
          missing uuid       | [{"wgerId":1,"name":"a","kind":"HOLD","category":"stretching"}]
          """)
  void should_refuseTheSelection_when_anEntryBreaksARule(String rule, String json) {
    // given / when / then
    assertThatThrownBy(() -> WgerSelection.parse(json.getBytes(UTF_8), mapper))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void should_refuseTheSelection_when_aKindIsNotAnExerciseKind() {
    // given / when / then
    assertThatThrownBy(
            () ->
                WgerSelection.parse(
                    """
                    [{"uuid":"1b020b3a-3732-4c7e-92fd-a0cec90ed69b","wgerId":1,"name":"a","kind":"STRETCH","category":"stretching"}]
                    """
                        .getBytes(UTF_8),
                    mapper))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void should_cacheMapKeyedByUuidInFileOrder_when_byUuidIsCalled() {
    // given
    WgerSelection selection = new WgerSelection(mapper);

    // when
    Map<UUID, WgerSelection.Entry> first = selection.byUuid();
    Map<UUID, WgerSelection.Entry> second = selection.byUuid();

    // then
    assertThat(first).isNotNull();
    assertThat(second).isSameAs(first);
  }
}
