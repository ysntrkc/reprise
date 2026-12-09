package com.reprise.config;

import java.beans.PropertyDescriptor;
import java.lang.annotation.Annotation;
import java.lang.reflect.AnnotatedParameterizedType;
import java.lang.reflect.AnnotatedType;
import java.lang.reflect.RecordComponent;
import java.math.BigDecimal;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import jakarta.validation.constraints.Positive;

import org.springframework.beans.BeanWrapperImpl;

import com.reprise.place.dto.RackEntryDto;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.media.Schema;

/**
 * Makes the served OpenAPI 3.1 document say that a strictly positive value excludes zero.
 *
 * <p>springdoc 3.1 publishes a {@code @Positive} body property as {@code minimum: 0}, which claims
 * zero is legal where the API refuses it. {@link #positive} rewrites every property springdoc
 * resolves with {@code @Positive} in its context annotations, so a new {@code @Positive} record
 * component needs no edit here. The one thing that hook cannot see is a type-use annotation on a
 * collection item ({@code List<@Positive BigDecimal>}): springdoc resolves the element with no
 * context annotations at all. {@link #ITEM_ROOTS} lists the record types carrying such items; a new
 * one must be added there, with a served-schema assertion; {@code OpenApiNumericBoundsTest} scans
 * the application's records and fails until it is.
 */
final class OpenApiNumericBounds {

  /** Record types with {@code List<@Positive ...>} components. */
  static final List<Class<?>> ITEM_ROOTS = List.of(RackEntryDto.class);

  private OpenApiNumericBounds() {}

  /**
   * Property hook: {@code @Positive} becomes {@code exclusiveMinimum: 0} with no inclusive bound.
   */
  static Schema<?> positive(Schema<?> schema, io.swagger.v3.core.converter.AnnotatedType type) {
    Annotation[] context = type.getCtxAnnotations();
    if (context != null) {
      for (Annotation annotation : context) {
        if (annotation instanceof Positive) {
          exclusiveZero(schema);
        }
      }
    }
    return schema;
  }

  /** Document hook: the collection items the property hook cannot see. */
  static void apply(OpenAPI document) {
    walk(document, Collections.newSetFromMap(new IdentityHashMap<>()));
    if (document.getComponents() == null || document.getComponents().getSchemas() == null) {
      return;
    }
    @SuppressWarnings("rawtypes")
    Map<String, Schema> schemas = document.getComponents().getSchemas();
    for (Class<?> root : ITEM_ROOTS) {
      Schema<?> schema = schemas.get(root.getSimpleName());
      if (schema != null && schema.getProperties() != null) {
        for (RecordComponent component : root.getRecordComponents()) {
          seedItems(component.getAnnotatedType(), schema.getProperties().get(component.getName()));
        }
      }
    }
  }

  private static void seedItems(AnnotatedType type, Schema<?> property) {
    if (property == null
        || property.getItems() == null
        || !(type instanceof AnnotatedParameterizedType parameterized)) {
      return;
    }
    AnnotatedType[] arguments = parameterized.getAnnotatedActualTypeArguments();
    if (arguments.length == 1 && arguments[0].isAnnotationPresent(Positive.class)) {
      exclusiveZero(property.getItems());
    }
  }

  /**
   * springdoc applies the validation annotations again after the property hook, which restores
   * {@code minimum: 0} beside the exclusive bound. An inclusive bound equal to the exclusive one is
   * redundant and contradicts it, so it is dropped wherever the graph carries both.
   */
  private static void walk(Object node, Set<Object> seen) {
    if (node == null || !seen.add(node)) {
      return;
    }
    if (node instanceof Map<?, ?> map) {
      map.values().forEach(value -> walk(value, seen));
    } else if (node instanceof Iterable<?> iterable) {
      iterable.forEach(value -> walk(value, seen));
    } else if (node.getClass().getPackageName().startsWith("io.swagger.v3.oas.models")) {
      if (node instanceof Schema<?> schema) {
        dropShadowedMinimum(schema);
      }
      walkProperties(node, seen);
    }
  }

  private static void dropShadowedMinimum(Schema<?> schema) {
    BigDecimal exclusive = schema.getExclusiveMinimumValue();
    if (exclusive != null
        && schema.getMinimum() != null
        && schema.getMinimum().compareTo(exclusive) == 0) {
      schema.setMinimum(null);
    }
  }

  private static void walkProperties(Object node, Set<Object> seen) {
    BeanWrapperImpl bean = new BeanWrapperImpl(node);
    for (PropertyDescriptor property : bean.getPropertyDescriptors()) {
      if (!"class".equals(property.getName()) && property.getReadMethod() != null) {
        walk(bean.getPropertyValue(property.getName()), seen);
      }
    }
  }

  private static void exclusiveZero(Schema<?> schema) {
    schema.setMinimum(null);
    schema.setExclusiveMinimum(null);
    schema.setExclusiveMinimumValue(BigDecimal.ZERO);
  }
}
