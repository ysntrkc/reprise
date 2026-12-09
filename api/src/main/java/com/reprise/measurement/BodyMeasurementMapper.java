package com.reprise.measurement;

import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.MappingTarget;
import org.mapstruct.NullValuePropertyMappingStrategy;

import com.reprise.measurement.dto.request.SaveBodyMeasurementRequest;
import com.reprise.measurement.dto.response.BodyMeasurementResponse;

@Mapper(
    componentModel = "spring",
    nullValuePropertyMappingStrategy = NullValuePropertyMappingStrategy.SET_TO_NULL)
interface BodyMeasurementMapper {

  BodyMeasurementResponse toResponse(BodyMeasurement measurement);

  /**
   * Copies the request's measured values onto the row. A PUT replaces: a null in the request clears
   * the column ({@code SET_TO_NULL}, stated rather than left to the default). Identity, ownership
   * and the tombstone are never the request's to write.
   */
  @Mapping(target = "id", ignore = true)
  @Mapping(target = "userId", ignore = true)
  @Mapping(target = "updatedAt", ignore = true)
  @Mapping(target = "deletedAt", ignore = true)
  void update(SaveBodyMeasurementRequest request, @MappingTarget BodyMeasurement measurement);
}
