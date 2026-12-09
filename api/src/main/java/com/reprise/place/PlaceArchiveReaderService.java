package com.reprise.place;

import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.reprise.place.dto.response.PlaceResponse;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
class PlaceArchiveReaderService implements PlaceArchiveReader {

  private final PlaceRepository repository;
  private final PlaceMapper mapper;

  @Override
  @Transactional(readOnly = true)
  public List<PlaceResponse> allLive(UUID userId) {
    return repository.findArchiveRoots(userId).stream().map(mapper::toResponse).toList();
  }
}
