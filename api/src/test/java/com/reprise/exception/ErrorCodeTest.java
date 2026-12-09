package com.reprise.exception;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class ErrorCodeTest {

  static Stream<Arguments> documentedCodes() {
    return Stream.of(
        Arguments.of(ErrorCode.VALIDATION_FAILED, 400),
        Arguments.of(ErrorCode.UNAUTHENTICATED, 401),
        Arguments.of(ErrorCode.CURRENT_PASSWORD_INCORRECT, 403),
        Arguments.of(ErrorCode.INSUFFICIENT_SCOPE, 403),
        Arguments.of(ErrorCode.FEATURE_DISABLED, 403),
        Arguments.of(ErrorCode.RESOURCE_NOT_FOUND, 404),
        Arguments.of(ErrorCode.SHARE_NOT_AVAILABLE, 404),
        Arguments.of(ErrorCode.VERSION_CONFLICT, 409),
        Arguments.of(ErrorCode.DUPLICATE_RESOURCE, 409),
        Arguments.of(ErrorCode.BUSINESS_RULE_VIOLATION, 422),
        Arguments.of(ErrorCode.CANNOT_ACCEPT_OWN_SHARE, 422),
        Arguments.of(ErrorCode.PER_SET_TARGETS_UNSUPPORTED, 422),
        Arguments.of(ErrorCode.RATE_LIMITED, 429),
        Arguments.of(ErrorCode.INTERNAL_ERROR, 500),
        Arguments.of(ErrorCode.FIELD_DECRYPTION_FAILED, 500));
  }

  @ParameterizedTest
  @MethodSource("documentedCodes")
  void should_mapToDocumentedStatus_when_codeIsDefined(ErrorCode code, int expectedStatus) {
    // given / when / then
    assertThat(code.status()).isEqualTo(expectedStatus);
  }

  @Test
  void should_defineExactlyTheDocumentedCodes_when_enumIsRead() {
    // given / when / then
    assertThat(ErrorCode.values()).hasSize(15);
  }

  @Test
  void should_buildTypeUriFromKebabCaseName_when_codeIsDefined() {
    // given / when / then
    assertThat(ErrorCode.VERSION_CONFLICT.type())
        .isEqualTo("https://reprise.io/errors/version-conflict");
    assertThat(ErrorCode.VALIDATION_FAILED.type())
        .isEqualTo("https://reprise.io/errors/validation-failed");
    assertThat(ErrorCode.SHARE_NOT_AVAILABLE.type())
        .isEqualTo("https://reprise.io/errors/share-not-available");
    assertThat(ErrorCode.CANNOT_ACCEPT_OWN_SHARE.type())
        .isEqualTo("https://reprise.io/errors/cannot-accept-own-share");
  }

  @Test
  void should_carryItsErrorCode_when_exceptionIsThrown() {
    // given
    RepriseException exception = new ResourceNotFoundException("no such session");

    // when / then
    assertThat(exception.errorCode()).isEqualTo(ErrorCode.RESOURCE_NOT_FOUND);
    assertThat(exception.getMessage()).isEqualTo("no such session");
  }

  @Test
  void should_carryServerVersion_when_versionConflictIsThrown() {
    // given
    VersionConflictException exception = new VersionConflictException("stale", 4);

    // when / then
    assertThat(exception.errorCode()).isEqualTo(ErrorCode.VERSION_CONFLICT);
    assertThat(exception.serverVersion()).isEqualTo(4);
  }

  static Stream<Arguments> exceptionsAndCodes() {
    return Stream.of(
        Arguments.of(new ResourceNotFoundException("boom"), ErrorCode.RESOURCE_NOT_FOUND),
        Arguments.of(new BusinessRuleException("boom"), ErrorCode.BUSINESS_RULE_VIOLATION),
        Arguments.of(new DuplicateResourceException("boom"), ErrorCode.DUPLICATE_RESOURCE),
        Arguments.of(new ForbiddenOperationException("boom"), ErrorCode.INSUFFICIENT_SCOPE),
        Arguments.of(new InvalidRequestException("boom"), ErrorCode.VALIDATION_FAILED),
        Arguments.of(new UnauthenticatedException("boom"), ErrorCode.UNAUTHENTICATED),
        Arguments.of(
            new IncorrectCurrentPasswordException("boom"), ErrorCode.CURRENT_PASSWORD_INCORRECT),
        Arguments.of(new VersionConflictException("boom", 1), ErrorCode.VERSION_CONFLICT));
  }

  @ParameterizedTest
  @MethodSource("exceptionsAndCodes")
  void should_carryTheMappedErrorCode_when_subclassIsConstructed(
      RepriseException exception, ErrorCode expectedCode) {
    // given / when / then
    assertThat(exception.errorCode()).isEqualTo(expectedCode);
    assertThat(exception.getMessage()).isEqualTo("boom");
  }

  @Test
  void should_exposeAHumanReadableTitle_when_codeIsDefined() {
    // given / when / then
    assertThat(ErrorCode.VERSION_CONFLICT.title()).isEqualTo("Version conflict");
    assertThat(ErrorCode.RESOURCE_NOT_FOUND.title()).isEqualTo("Resource not found");
    assertThat(ErrorCode.SHARE_NOT_AVAILABLE.title()).isEqualTo("Share not available");
    assertThat(ErrorCode.CANNOT_ACCEPT_OWN_SHARE.title()).isEqualTo("Cannot accept own share");
  }

  @Test
  void should_carryErrorCodeAndFixedMessage_when_shareNotAvailableIsThrown() {
    // given / when
    ShareNotAvailableException exception = new ShareNotAvailableException();

    // then
    assertThat(exception.errorCode()).isEqualTo(ErrorCode.SHARE_NOT_AVAILABLE);
    assertThat(exception.getMessage()).isEqualTo("This share is no longer available.");
  }

  @Test
  void should_carryErrorCodeAndFixedMessage_when_ownShareAcceptanceIsThrown() {
    // given / when
    OwnShareAcceptanceException exception = new OwnShareAcceptanceException();

    // then
    assertThat(exception.errorCode()).isEqualTo(ErrorCode.CANNOT_ACCEPT_OWN_SHARE);
    assertThat(exception.getMessage()).isEqualTo("You cannot accept your own share.");
  }
}
