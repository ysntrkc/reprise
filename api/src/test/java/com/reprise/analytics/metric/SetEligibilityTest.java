package com.reprise.analytics.metric;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.reprise.session.dto.response.SetEntry;

class SetEligibilityTest {

  private SetEntry ofType(String setType) {
    return new SetEntry(
        UUID.randomUUID(),
        UUID.randomUUID(),
        LocalDate.of(2026, 8, 1),
        setType,
        (short) 8,
        new BigDecimal("60.00"),
        false,
        null,
        null,
        (short) 0);
  }

  @Test
  void should_rejectTheSet_when_itIsAWarmUp() {
    // given / when / then
    assertThat(SetEligibility.isWorking(ofType("WARMUP"))).isFalse();
  }

  @Test
  void should_acceptTheSet_when_itIsWorkingDropOrFailure() {
    // given — DROP and FAILURE are real working sets, the rule LastValuesReader established
    // when / then
    assertThat(SetEligibility.isWorking(ofType("WORKING"))).isTrue();
    assertThat(SetEligibility.isWorking(ofType("DROP"))).isTrue();
    assertThat(SetEligibility.isWorking(ofType("FAILURE"))).isTrue();
  }
}
