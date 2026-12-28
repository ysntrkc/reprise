package com.reprise.measurement;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.reprise.common.dto.CursorPage;
import com.reprise.common.dto.CursorRequest;
import com.reprise.common.util.CursorCodec;
import com.reprise.common.util.CursorCodec.Position;
import com.reprise.exception.DuplicateResourceException;
import com.reprise.exception.ResourceNotFoundException;
import com.reprise.exception.VersionConflictException;
import com.reprise.measurement.dto.request.SaveBodyMeasurementRequest;
import com.reprise.measurement.dto.response.BodyMeasurementResponse;
import com.reprise.measurement.dto.response.MeasurementExportRow;
import com.reprise.measurement.dto.response.MeasurementSeriesResponse;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class BodyMeasurementService {

  private static final String USER_DATE_INDEX = "idx_measurements_user_date";

  private final BodyMeasurementRepository repository;
  private final BodyMeasurementMapper mapper;
  private final Clock clock;

  @Transactional(readOnly = true)
  public CursorPage<BodyMeasurementResponse> list(
      UUID userId, LocalDate from, LocalDate to, String cursor, int requestedLimit) {
    int limit = new CursorRequest(cursor, requestedLimit).limit();
    Position position = cursor == null ? null : CursorCodec.decode(cursor);
    List<BodyMeasurement> fetched =
        repository.findPage(
            userId,
            from,
            to,
            position != null,
            position == null ? null : position.date(),
            position == null ? null : position.id(),
            PageRequest.of(0, limit + 1));
    CursorPage<BodyMeasurement> page =
        CursorPage.of(
            fetched,
            limit,
            measurement -> new Position(measurement.getMeasuredOn(), measurement.getId()));
    return page.map(mapper::toResponse);
  }

  @Transactional(readOnly = true)
  public BodyMeasurementResponse get(UUID userId, UUID id) {
    return mapper.toResponse(require(userId, id));
  }

  @Transactional(readOnly = true)
  public MeasurementSeriesResponse series(
      UUID userId, MeasurementField field, LocalDate from, LocalDate to) {
    List<MeasurementSeriesResponse.Point> points =
        repository.findSeries(userId, from, to).stream()
            .map(
                measurement ->
                    new MeasurementSeriesResponse.Point(
                        measurement.getMeasuredOn(), field.read(measurement)))
            .filter(point -> point.value() != null)
            .toList();
    return new MeasurementSeriesResponse(field.parameter(), field.unit(), points);
  }

  @Transactional(readOnly = true)
  public List<MeasurementExportRow> exportRows(UUID userId, LocalDate from, LocalDate to) {
    return repository.exportRows(userId, from, to);
  }

  @Transactional
  public BodyMeasurementResponse create(UUID userId, SaveBodyMeasurementRequest request) {
    return create(userId, request, null, null);
  }

  /**
   * The sync push's create. {@code clientUpdatedAt} and {@code mutationId} are recorded as the
   * client stamp; a REST write passes neither, which clears any earlier stamp ({@link #write}).
   */
  @Transactional
  BodyMeasurementResponse create(
      UUID userId, SaveBodyMeasurementRequest request, Instant clientUpdatedAt, UUID mutationId) {
    BodyMeasurement measurement = new BodyMeasurement();
    measurement.setId(request.id());
    measurement.setUserId(userId);
    mapper.update(request, measurement);
    return write(measurement, clientUpdatedAt, mutationId);
  }

  @Transactional
  public BodyMeasurementResponse update(
      UUID userId, UUID id, int ifMatch, SaveBodyMeasurementRequest request) {
    return update(userId, id, ifMatch, request, null, null);
  }

  @Transactional
  BodyMeasurementResponse update(
      UUID userId,
      UUID id,
      int ifMatch,
      SaveBodyMeasurementRequest request,
      Instant clientUpdatedAt,
      UUID mutationId) {
    BodyMeasurement measurement = require(userId, id);
    requireVersion(measurement, ifMatch);
    mapper.update(request, measurement);
    return write(measurement, clientUpdatedAt, mutationId);
  }

  @Transactional
  public void delete(UUID userId, UUID id, int ifMatch) {
    delete(userId, id, ifMatch, null, null);
  }

  @Transactional
  void delete(UUID userId, UUID id, int ifMatch, Instant clientUpdatedAt, UUID mutationId) {
    BodyMeasurement measurement = require(userId, id);
    requireVersion(measurement, ifMatch);
    measurement.setDeletedAt(clock.instant());
    write(measurement, clientUpdatedAt, mutationId);
  }

  private BodyMeasurement require(UUID userId, UUID id) {
    return repository
        .findByIdAndUserId(id, userId)
        .orElseThrow(() -> new ResourceNotFoundException("Body measurement not found"));
  }

  private static void requireVersion(BodyMeasurement measurement, int ifMatch) {
    if (!measurement.getVersion().equals(ifMatch)) {
      throw new VersionConflictException(
          "Body measurement changed while this write was in flight", measurement.getVersion());
    }
  }

  /**
   * Saves the row and keeps its client stamp honest. A stamped write records its version and
   * mutation id; an unstamped one (every REST write) is a full replacement and clears an earlier
   * stamp, as a direct session or routine {@code PUT} does, so a device's lost push can never be
   * mistaken for it.
   */
  private BodyMeasurementResponse write(
      BodyMeasurement measurement, Instant clientUpdatedAt, UUID mutationId) {
    Integer versionBefore = measurement.getVersion();
    measurement.setClientUpdatedAt(clientUpdatedAt);
    BodyMeasurement saved = saveAndFlush(measurement);
    if (clientUpdatedAt != null) {
      repository.recordClientStamp(saved, versionBefore, mutationId);
    } else if (saved.getClientStampVersion() != null) {
      repository.clearClientStamp(saved.getId());
    }
    return mapper.toResponse(saved);
  }

  private BodyMeasurement saveAndFlush(BodyMeasurement measurement) {
    try {
      return repository.saveAndFlush(measurement);
    } catch (DataIntegrityViolationException exception) {
      if (isUserDateCollision(exception)) {
        throw new DuplicateResourceException("A measurement already exists for that date");
      }
      throw exception;
    }
  }

  private static boolean isUserDateCollision(DataIntegrityViolationException exception) {
    return exception.getCause() instanceof ConstraintViolationException violation
        && USER_DATE_INDEX.equals(violation.getConstraintName());
  }
}
