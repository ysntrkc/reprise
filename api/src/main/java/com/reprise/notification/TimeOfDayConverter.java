package com.reprise.notification;

import java.sql.Time;
import java.time.LocalTime;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

/**
 * Writes a wall-clock time to a {@code time} column as itself. Hibernate would turn a {@link
 * LocalTime} into a {@link Time} in the JVM's own zone and then render it in {@code
 * hibernate.jdbc.time_zone} (UTC), so 07:45 reached the table as 05:45 on a host in Istanbul and
 * every read-back through the same mapping hid it. Here the {@code Time} is the time of day as
 * milliseconds since the epoch, which UTC renders unchanged, whatever zone the JVM runs in.
 */
@Converter
class TimeOfDayConverter implements AttributeConverter<LocalTime, Time> {

  @Override
  public Time convertToDatabaseColumn(LocalTime timeOfDay) {
    return timeOfDay == null ? null : new Time(timeOfDay.toNanoOfDay() / 1_000_000);
  }

  @Override
  public LocalTime convertToEntityAttribute(Time column) {
    return column == null ? null : LocalTime.ofNanoOfDay(column.getTime() * 1_000_000);
  }
}
