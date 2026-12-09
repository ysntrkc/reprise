package com.reprise.place.dto.request;

import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.ValueDeserializer;

/** Rejects Jackson's fractional/string-to-integer coercion for the protocol marker. */
class NativeEquipmentVersionDeserializer extends ValueDeserializer<Integer> {

  @Override
  public Integer deserialize(JsonParser parser, DeserializationContext context) {
    if (!parser.hasToken(JsonToken.VALUE_NUMBER_INT)) {
      return context.reportInputMismatch(
          Integer.class, "nativeEquipmentVersion must be an integer");
    }
    return parser.getIntValue();
  }
}
