package com.reprise.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.inOrder;

import java.lang.reflect.Method;
import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionAttribute;

import com.reprise.common.util.UuidV7;

@ExtendWith(MockitoExtension.class)
class DefaultRefreshTokenRevokerTest {

  private static final Instant NOW = Instant.parse("2026-08-11T09:00:00Z");

  @Mock private RefreshTokenRepository refreshTokenRepository;

  @Test
  void should_takeTheUserLockFirst_when_everySessionIsRevoked() {
    // given: revokeAllForUser sweeps across every family at once, so it cannot take the family
    // lock, and one statement on one snapshot cannot see a generation a rotation is about to
    // commit. The lock is what makes the sweep total; without it a session survives the password
    // change that was performed to end it. Callers outside this package cannot take it — the
    // repository is package-private — so the seam takes it for them.
    UUID userId = UuidV7.generate();

    // when
    new DefaultRefreshTokenRevoker(refreshTokenRepository).revokeAllForUser(userId, NOW);

    // then
    InOrder order = inOrder(refreshTokenRepository);
    order.verify(refreshTokenRepository).lockUser(userId);
    order.verify(refreshTokenRepository).revokeAllForUser(userId, NOW);
  }

  /**
   * The ordering above is only worth anything while the lock outlives this method, and the test
   * that proves the ordering cannot see that: it builds the subject with {@code new}, which no
   * proxy wraps, so the annotation could be deleted or switched to {@code REQUIRES_NEW} and it
   * would go on passing. {@code REQUIRES_NEW} is the dangerous one — the advisory lock is
   * transaction-scoped, so a transaction of this method's own would <em>release</em> it at this
   * method's return and the caller would finish its own writes unprotected, which is precisely the
   * deadlock-and-lost-revocation window the lock exists to close.
   *
   * <p>Read through {@link AnnotationTransactionAttributeSource} rather than by looking for the
   * annotation, because the annotation being present is not the same claim. That class is what
   * {@code TransactionInterceptor} consults, and it is constructed here the way Spring constructs
   * it — {@code publicMethodsOnly} on. So it answers null, and this test fails, for all three ways
   * the boundary can be lost: the annotation removed, the annotation weakened, or the method made
   * non-public, where {@code @Transactional} is a silent no-op (project constraint 20). The third
   * is unreachable while the method implements a public interface, and is guarded anyway rather
   * than argued about.
   */
  @Test
  void should_joinTheCallersTransaction_when_springReadsTheSeamsAttribute() throws Exception {
    // given
    Method sweep =
        DefaultRefreshTokenRevoker.class.getDeclaredMethod(
            "revokeAllForUser", UUID.class, Instant.class);

    // when
    TransactionAttribute attribute =
        new AnnotationTransactionAttributeSource()
            .getTransactionAttribute(sweep, DefaultRefreshTokenRevoker.class);

    // then
    assertThat(attribute)
        .as("Spring applies no transaction to %s, so the lock it takes protects nothing", sweep)
        .isNotNull();
    assertThat(attribute.getPropagationBehavior())
        .as("anything but REQUIRED releases the advisory lock before the caller has committed")
        .isEqualTo(TransactionDefinition.PROPAGATION_REQUIRED);
  }
}
