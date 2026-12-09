package com.reprise.place;

import java.util.List;
import java.util.UUID;

import com.reprise.place.dto.response.PlaceResponse;

public interface PlaceArchiveReader {

  List<PlaceResponse> allLive(UUID userId);
}
