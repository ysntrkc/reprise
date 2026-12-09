package com.reprise.importer.dto.response;

import java.time.LocalDate;

public record ImportNotice(LocalDate performedOn, String message) {}
