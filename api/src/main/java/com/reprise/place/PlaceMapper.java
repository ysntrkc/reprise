package com.reprise.place;

import org.mapstruct.Mapper;

import com.reprise.place.dto.response.PlaceResponse;

@Mapper(componentModel = "spring")
interface PlaceMapper {
  PlaceResponse toResponse(Place place);
}
