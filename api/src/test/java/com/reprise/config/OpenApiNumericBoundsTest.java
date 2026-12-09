package com.reprise.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.AnnotatedParameterizedType;
import java.lang.reflect.AnnotatedType;
import java.lang.reflect.RecordComponent;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

import jakarta.validation.constraints.Positive;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.AnnotatedBeanDefinition;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;

class OpenApiNumericBoundsTest {

  @Test
  void should_listEveryRecordWithPositiveItems_when_scanningTheApplication() throws Exception {
    // given every record under com.reprise, nested ones included
    ClassPathScanningCandidateComponentProvider scanner =
        new ClassPathScanningCandidateComponentProvider(false) {
          @Override
          protected boolean isCandidateComponent(AnnotatedBeanDefinition definition) {
            return true;
          }
        };
    scanner.addIncludeFilter(
        (reader, factory) ->
            Record.class.getName().equals(reader.getClassMetadata().getSuperClassName()));

    // when the ones carrying a List<@Positive ...> component are collected
    Set<Class<?>> roots = new HashSet<>();
    for (BeanDefinition candidate : scanner.findCandidateComponents("com.reprise")) {
      Class<?> type = Class.forName(candidate.getBeanClassName());
      for (RecordComponent component : type.getRecordComponents()) {
        if (hasPositiveItems(component.getAnnotatedType())) {
          roots.add(type);
        }
      }
    }

    // then the property hook cannot see those items, so the registry must name every one of them
    assertThat(OpenApiNumericBounds.ITEM_ROOTS).containsExactlyInAnyOrderElementsOf(roots);
  }

  private static boolean hasPositiveItems(AnnotatedType type) {
    return type instanceof AnnotatedParameterizedType parameterized
        && Arrays.stream(parameterized.getAnnotatedActualTypeArguments())
            .anyMatch(argument -> argument.isAnnotationPresent(Positive.class));
  }
}
