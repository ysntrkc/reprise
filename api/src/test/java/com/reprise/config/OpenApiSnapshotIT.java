package com.reprise.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;

import com.reprise.AbstractIntegrationTest;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.PathItem;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.parameters.Parameter;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * The committed OpenAPI document is the contract {@code web} generates its types from, so it has to
 * be the document this build actually serves. This test regenerates it and fails when the committed
 * copy differs — the same shape as the by-name jdbc mapping guards: a test that reds when two
 * representations of one truth diverge.
 *
 * <p><b>{@code addFilters = false} is deliberate.</b> {@code /v3/api-docs} is {@code permitAll}
 * only under the dev profile ({@code SecurityConfig}), so under {@code test} the request answers
 * 401 with a Problem Details body. A guard that merely checked "something came back" would pass on
 * that body forever. The generated document does not depend on the caller, so bypassing the chain
 * is honest rather than a workaround — and it keeps the route from being granted an exposure it
 * does not have in production.
 */
@AutoConfigureMockMvc(addFilters = false)
class OpenApiSnapshotIT extends AbstractIntegrationTest {

  private static final Path SNAPSHOT = Path.of("..", "docs", "openapi.json");

  @Autowired private MockMvc mockMvc;

  @Test
  void should_publishFrozenSessionPerSetPlan() throws Exception {
    JsonNode schemas =
        new ObjectMapper()
            .readTree(
                mockMvc.perform(get("/v3/api-docs")).andReturn().getResponse().getContentAsString())
            .path("components")
            .path("schemas");
    for (String name :
        List.of("SessionExerciseFields", "SessionExerciseResponse", "SessionExportRow")) {
      JsonNode plan = schemas.path(name).path("properties").path("targetSetReps");
      assertThat(plan.path("type").asString()).as(name).isEqualTo("array");
      assertThat(plan.path("items").path("type").asString()).as(name).isEqualTo("string");
    }
    JsonNode requestPlan =
        schemas.path("SessionExerciseFields").path("properties").path("targetSetReps");
    assertThat(requestPlan.path("minItems").asInt()).isEqualTo(1);
    assertThat(requestPlan.path("maxItems").asInt()).isEqualTo(100);
  }

  @Test
  void should_publishNativeRemovalProtocolWithoutPerRemovalVersion() throws Exception {
    JsonNode schemas =
        new ObjectMapper()
            .readTree(
                mockMvc.perform(get("/v3/api-docs")).andReturn().getResponse().getContentAsString())
            .path("components")
            .path("schemas");
    for (String request : List.of("CreatePlaceRequest", "UpdatePlaceRequest")) {
      JsonNode props = schemas.path(request).path("properties");
      assertThat(props.has("nativeEquipmentVersion")).isTrue();
      assertThat(props.path("nativeEquipmentVersion").path("minimum").asInt()).isEqualTo(1);
      assertThat(props.path("nativeEquipmentVersion").path("maximum").asInt()).isEqualTo(1);
      assertThat(props.path("nativeEquipmentVersion").path("writeOnly").asBoolean()).isTrue();
      assertThat(props.path("removeNativeEquipment").path("writeOnly").asBoolean()).isTrue();
      assertThat(props.path("removeNativeEquipment").path("description").asString())
          .contains("equipment", "create");
    }
    assertThat(
            schemas
                .path("CreatePlaceRequest")
                .path("properties")
                .path("removeNativeEquipment")
                .path("maxItems")
                .asInt(-1))
        .isZero();
    JsonNode key = schemas.path("NativeEquipmentRemoval");
    assertThat(key.path("properties").properties())
        .extracting(java.util.Map.Entry::getKey)
        .containsExactlyInAnyOrder("kind", "unit");
    assertThat(key.path("required")).hasSize(2);
    assertThat(key.path("properties").path("unit").path("pattern").asString()).isEqualTo("kg|lb");
    assertThat(schemas.path("PlaceResponse").path("properties").has("removeNativeEquipment"))
        .isFalse();
    assertThat(schemas.path("PlaceResponse").path("properties").has("nativeEquipmentVersion"))
        .isFalse();
    assertThat(schemas.path("RackEntryDto").path("description").asString())
        .contains("12", "100", "kind");
    assertThat(
            schemas.path("CreatePlaceRequest").path("properties").path("equipment").has("maxItems"))
        .isFalse();
  }

  @Test
  void should_matchTheCommittedDocument_when_theApiIsUnchanged() throws Exception {
    // given
    ObjectMapper mapper = new ObjectMapper();

    // when
    String served =
        mockMvc.perform(get("/v3/api-docs")).andReturn().getResponse().getContentAsString();
    JsonNode servedTree = mapper.readTree(served);

    // then: the document is real before it is compared, so a 401 or an empty body fails here
    // rather than being written over the committed copy as though it were the new truth.
    assertThat(servedTree.path("openapi").asString()).startsWith("3.1");
    assertThat(servedTree.path("paths").properties()).isNotEmpty();

    String pretty = mapper.writerWithDefaultPrettyPrinter().writeValueAsString(servedTree) + "\n";

    if (!Files.exists(SNAPSHOT)
        || !Files.readString(SNAPSHOT, StandardCharsets.UTF_8).equals(pretty)) {
      Files.createDirectories(SNAPSHOT.getParent());
      Files.writeString(SNAPSHOT, pretty, StandardCharsets.UTF_8);
      throw new AssertionError(
          """
          docs/openapi.json was stale and has been rewritten. Review the diff and commit it, \
          then re-run. If the change was not intended, the API contract moved by accident.\
          """);
    }
  }

  @Test
  void should_publishDryRun_when_servingThePreviewRoutes() throws Exception {
    // given: both routes bind dryRun from the raw parameter map, which springdoc cannot see
    ObjectMapper mapper = new ObjectMapper();

    // when
    JsonNode paths =
        mapper
            .readTree(
                mockMvc.perform(get("/v3/api-docs")).andReturn().getResponse().getContentAsString())
            .path("paths");

    // then: published as an optional boolean whose absence writes, never previews
    for (String path :
        List.of(
            "/api/v1/routines/from-session/{sessionId}",
            "/api/v1/workout-sessions/from-routine/{routineId}")) {
      JsonNode dryRun = null;
      for (JsonNode parameter : paths.path(path).path("post").path("parameters")) {
        if ("dryRun".equals(parameter.path("name").asString())) {
          dryRun = parameter;
        }
      }
      assertThat(dryRun).as(path + " publishes dryRun").isNotNull();
      assertThat(dryRun.path("in").asString()).isEqualTo("query");
      assertThat(dryRun.path("required").asBoolean(false)).isFalse();
      assertThat(dryRun.path("schema").path("type").asString()).isEqualTo("boolean");
      assertThat(dryRun.path("schema").path("default").isBoolean()).isTrue();
      assertThat(dryRun.path("schema").path("default").asBoolean()).isFalse();
    }
  }

  @Test
  void should_publishEveryQueryParameter_when_aRouteBindsFromTheRawParameterMap() throws Exception {
    // given: each route's names are its Criteria class's KNOWN_PARAMETERS, which springdoc cannot
    // see because they are read from request.getParameterMap()
    List<String> page = List.of("cursor", "limit");
    List<String> range = List.of("from", "to");
    Map<String, List<String>> expected = new LinkedHashMap<>();
    expected.put(
        "/api/v1/symptoms", List.of("from", "to", "cursor", "limit", "bodyRegion", "minSeverity"));
    expected.put("/api/v1/symptom-issues", page);
    expected.put("/api/v1/body-measurements", List.of("from", "to", "cursor", "limit"));
    expected.put("/api/v1/body-measurements/series", List.of("field", "from", "to"));
    expected.put("/api/v1/routines", List.of("includeArchived", "cursor", "limit"));
    expected.put(
        "/api/v1/exercises",
        List.of("q", "equipment", "muscle", "category", "level", "ownedOnly", "cursor", "limit"));
    expected.put("/api/v1/export/sessions", List.of("format", "profile", "from", "to"));
    expected.put("/api/v1/export/measurements", List.of("format", "from", "to"));
    expected.put("/api/v1/export/symptoms", List.of("format", "from", "to"));
    expected.put("/api/v1/export/sessions/template", List.of("format"));
    expected.put("/api/v1/export/archive", List.of());
    expected.put(
        "/api/v1/workout-sessions",
        List.of("from", "to", "placeId", "routineId", "exerciseId", "status", "cursor", "limit"));
    expected.put("/api/v1/workout-sessions/last-values", List.of("exerciseIds"));
    expected.put("/api/v1/analytics/summary", range);
    expected.put("/api/v1/analytics/progression", List.of("exerciseId", "metric", "from", "to"));
    expected.put("/api/v1/analytics/personal-records", List.of("exerciseId"));

    // when
    JsonNode paths =
        new ObjectMapper()
            .readTree(
                mockMvc.perform(get("/v3/api-docs")).andReturn().getResponse().getContentAsString())
            .path("paths");

    // then: exactly the accepted names, each described, none declared twice
    expected.forEach(
        (path, names) -> {
          List<String> published = new ArrayList<>();
          for (JsonNode parameter : paths.path(path).path("get").path("parameters")) {
            if ("query".equals(parameter.path("in").asString())) {
              published.add(parameter.path("name").asString());
              assertThat(parameter.path("description").asString())
                  .as(path + " " + parameter.path("name").asString() + " is described")
                  .isNotBlank();
            }
          }
          assertThat(published).as(path).containsExactlyInAnyOrderElementsOf(names);
        });

    // and the closed sets are the code's own: the enums by name, the measurement field by its
    // parameter() strings (MeasurementField is package-private, hence reflection)
    assertThat(allowed(paths, "/api/v1/symptoms", "bodyRegion"))
        .containsExactlyElementsOf(names("com.reprise.symptom.BodyRegion", "name"));
    assertThat(allowed(paths, "/api/v1/analytics/progression", "metric"))
        .containsExactlyElementsOf(names("com.reprise.analytics.MetricType", "name"));
    assertThat(allowed(paths, "/api/v1/workout-sessions", "status"))
        .containsExactlyElementsOf(names("com.reprise.session.SessionStatus", "name"));
    assertThat(allowed(paths, "/api/v1/body-measurements/series", "field"))
        .containsExactlyElementsOf(names("com.reprise.measurement.MeasurementField", "parameter"));
  }

  private static List<String> allowed(JsonNode paths, String path, String name) {
    List<String> values = new ArrayList<>();
    for (JsonNode parameter : paths.path(path).path("get").path("parameters")) {
      if (name.equals(parameter.path("name").asString())) {
        parameter.path("schema").path("enum").forEach(v -> values.add(v.asString()));
      }
    }
    return values;
  }

  private static List<String> names(String enumClass, String method) throws Exception {
    List<String> values = new ArrayList<>();
    Object[] constants = Class.forName(enumClass).getEnumConstants();
    java.lang.reflect.Method accessor = null;
    if (!method.equals("name")) {
      accessor = Class.forName(enumClass).getDeclaredMethod(method);
      accessor.setAccessible(true);
    }
    for (Object constant : constants) {
      values.add(
          accessor == null ? ((Enum<?>) constant).name() : (String) accessor.invoke(constant));
    }
    return values;
  }

  @Test
  void should_publishStrictPositiveBounds_when_servingOpenApi31() throws Exception {
    // Given / When
    String served =
        mockMvc.perform(get("/v3/api-docs")).andReturn().getResponse().getContentAsString();
    JsonNode document = new ObjectMapper().readTree(served);
    JsonNode schemas = document.path("components").path("schemas");

    // Then
    Map<String, List<String>> positive =
        Map.of(
            "RoutineExerciseFields", List.of("targetDurationSeconds"),
            "RackEntryDto", List.of("implementCount", "stepKg", "maxKg", "additions", "exclusions"),
            "Plate", List.of("sizeKg"));
    positive.forEach(
        (name, properties) ->
            properties.forEach(
                property -> {
                  JsonNode node = schemas.path(name).path("properties").path(property);
                  if (property.equals("additions") || property.equals("exclusions")) {
                    node = node.path("items");
                  }
                  assertExclusiveZero(node, name + "." + property);
                }));
    JsonNode parameter = null;
    for (JsonNode candidate :
        document
            .path("paths")
            .path("/test-errors/validated-param")
            .path("get")
            .path("parameters")) {
      if ("reps".equals(candidate.path("name").asString())) {
        parameter = candidate.path("schema");
      }
    }
    assertThat(parameter).as("validated-param reps parameter").isNotNull();
    assertExclusiveZero(parameter, "validated-param.reps");
    for (String field : List.of("baseKg", "minKg")) {
      JsonNode node = schemas.path("RackEntryDto").path("properties").path(field);
      assertThat(node.path("minimum").isNumber()).as(field + " " + node).isTrue();
      assertThat(node.path("minimum").decimalValue()).isEqualByComparingTo(BigDecimal.ZERO);
      assertThat(node.has("exclusiveMinimum")).isFalse();
    }
    JsonNode count = schemas.path("Plate").path("properties").path("count");
    assertThat(count.path("minimum").isNumber()).isTrue();
    assertThat(count.path("minimum").decimalValue()).isEqualByComparingTo(BigDecimal.ZERO);
    assertThat(count.has("exclusiveMinimum")).isFalse();
  }

  private static void assertExclusiveZero(JsonNode node, String name) {
    assertThat(node.path("exclusiveMinimum").isNumber()).as(name + " emitted " + node).isTrue();
    assertThat(node.path("exclusiveMinimum").decimalValue()).isEqualByComparingTo(BigDecimal.ZERO);
    assertThat(node.has("minimum")).as(name + " emitted " + node).isFalse();
  }

  private record Probe(@Positive Integer strict, @PositiveOrZero Integer floor) {}

  @Test
  void should_dropShadowedMinimum_when_nestedAndParameterSchemasCarryBoth() {
    // Given
    Schema<Object> strict = new Schema<>();
    strict.setMinimum(BigDecimal.ZERO);
    strict.setExclusiveMinimumValue(BigDecimal.ZERO);
    Schema<Object> zero = new Schema<>();
    zero.setMinimum(BigDecimal.ZERO);
    Schema<Object> root = new Schema<>();
    root.addProperties("nested", new Schema<>().items(strict));
    root.addAllOfItem(new Schema<>().addProperties("zero", zero));
    root.addAnyOfItem(strict);
    root.addOneOfItem(strict);
    Parameter parameter = new Parameter().name("strict").in("query").schema(strict);
    OpenAPI document =
        new OpenAPI()
            .components(new Components().addSchemas("Probe", root))
            .path("/probe", new PathItem().get(new Operation().addParametersItem(parameter)));

    // When
    OpenApiNumericBounds.apply(document);
    OpenApiNumericBounds.apply(document);

    // Then
    assertThat(strict.getExclusiveMinimumValue()).isEqualByComparingTo(BigDecimal.ZERO);
    assertThat(strict.getMinimum()).isNull();
    assertThat(zero.getMinimum()).isEqualByComparingTo(BigDecimal.ZERO);
    assertThat(zero.getExclusiveMinimumValue()).isNull();
  }

  @Test
  void should_excludeZeroOnlyForPositive_when_propertyContextCarriesTheAnnotation()
      throws Exception {
    // Given
    Schema<Object> strict = new Schema<>();
    strict.setMinimum(BigDecimal.ZERO);
    Schema<Object> floor = new Schema<>();
    floor.setMinimum(BigDecimal.ZERO);
    io.swagger.v3.core.converter.AnnotatedType strictType =
        new io.swagger.v3.core.converter.AnnotatedType()
            .ctxAnnotations(Probe.class.getDeclaredField("strict").getAnnotations());
    io.swagger.v3.core.converter.AnnotatedType floorType =
        new io.swagger.v3.core.converter.AnnotatedType()
            .ctxAnnotations(Probe.class.getDeclaredField("floor").getAnnotations());

    // When
    OpenApiNumericBounds.positive(strict, strictType);
    OpenApiNumericBounds.positive(floor, floorType);

    // Then
    assertThat(strict.getExclusiveMinimumValue()).isEqualByComparingTo(BigDecimal.ZERO);
    assertThat(strict.getMinimum()).isNull();
    assertThat(strict.getExclusiveMinimum()).isNull();
    assertThat(floor.getMinimum()).isEqualByComparingTo(BigDecimal.ZERO);
    assertThat(floor.getExclusiveMinimumValue()).isNull();
  }

  @Test
  void should_publishZeroFloors_when_generatingTrainingRequestSchemas() throws Exception {
    // Given
    Map<String, List<String>> floored = new LinkedHashMap<>();
    floored.put("CreateSessionRequest", List.of("durationSeconds"));
    floored.put("ReplaceSessionRequest", List.of("durationSeconds"));
    floored.put("PatchSessionRequest", List.of("durationSeconds"));
    floored.put(
        "ExerciseSetFields",
        List.of("reps", "durationSeconds", "distanceKm", "rpm", "restSeconds"));
    floored.put(
        "SessionExerciseFields",
        List.of("targetSets", "targetReps", "targetDurationSeconds", "targetRestSeconds"));
    floored.put("RoutineExerciseFields", List.of("targetSets", "targetRestSeconds"));

    // When
    String served =
        mockMvc.perform(get("/v3/api-docs")).andReturn().getResponse().getContentAsString();
    JsonNode schemas = new ObjectMapper().readTree(served).path("components").path("schemas");

    // Then: the node must exist and be numeric before it is compared, so a missing node's
    // default of zero cannot pass
    floored.forEach(
        (schema, properties) ->
            properties.forEach(
                property -> {
                  JsonNode minimum =
                      schemas.path(schema).path("properties").path(property).path("minimum");
                  assertThat(minimum.isNumber()).as(schema + "." + property).isTrue();
                  assertThat(minimum.decimalValue())
                      .as(schema + "." + property)
                      .isEqualByComparingTo(BigDecimal.ZERO);
                }));
    assertThat(schemas.path("ExerciseSetFields").path("properties").path("weightKg").has("minimum"))
        .isFalse();
    assertThat(
            schemas
                .path("SessionExerciseFields")
                .path("properties")
                .path("targetWeightKg")
                .has("minimum"))
        .isFalse();
    // springdoc 3.1 publishes @Digits as no schema constraint at all, so the capacity bound lives
    // in the server's 400, not in the contract; pin that so a springdoc upgrade that starts
    // emitting a bound is reviewed rather than silently absorbed
    for (String[] field :
        List.of(
            new String[] {"ExerciseSetFields", "weightKg"},
            new String[] {"SessionExerciseFields", "targetWeightKg"})) {
      JsonNode node = schemas.path(field[0]).path("properties").path(field[1]);
      assertThat(node.propertyNames()).as(field[1] + " " + node).containsExactly("type");
    }
    JsonNode distance = schemas.path("ExerciseSetFields").path("properties").path("distanceKm");
    assertThat(distance.has("maximum")).as("distanceKm " + distance).isFalse();
    assertThat(distance.has("exclusiveMinimum")).isFalse();
  }

  @Test
  void should_publishNamedSymptomPayloads_when_theSyncContractIsGenerated() throws Exception {
    // Given/When
    String served =
        mockMvc.perform(get("/v3/api-docs")).andReturn().getResponse().getContentAsString();
    JsonNode document = new ObjectMapper().readTree(served);
    JsonNode schemas = document.path("components").path("schemas");

    // Then: sync uses free-form JsonNode, so these records need explicit registration.
    JsonNode entry = schemas.path("SymptomEntryPayload");
    JsonNode issue = schemas.path("SymptomIssuePayload");
    assertThat(entry.isMissingNode()).isFalse();
    assertThat(issue.isMissingNode()).isFalse();
    assertThat(entry.path("properties").has("occurredOn")).isTrue();
    assertThat(entry.path("properties").has("relatedExerciseId")).isTrue();
    assertThat(entry.path("properties").has("customExerciseName")).isTrue();
    assertThat(entry.path("properties").has("issueId")).isTrue();
    assertThat(entry.path("properties").has("tags")).isFalse();
    assertThat(issue.path("properties").has("title")).isTrue();
    assertThat(issue.path("properties").has("resolvedOn")).isTrue();
    assertThat(document.path("paths").has("/api/v1/symptoms")).isTrue();
    assertThat(document.path("paths").has("/api/v1/symptom-issues")).isTrue();
    assertThat(
            document
                .path("paths")
                .path("/api/v1/symptoms")
                .path("post")
                .path("responses")
                .has("201"))
        .isTrue();
  }

  @Test
  void should_keepExistingGetOperationIds_when_theSymptomWriteRoutesAreGenerated()
      throws Exception {
    // Given/When
    String served =
        mockMvc.perform(get("/v3/api-docs")).andReturn().getResponse().getContentAsString();
    JsonNode paths = new ObjectMapper().readTree(served).path("paths");

    // Then: adding writes to the path must not change existing clients' generated reads.
    assertThat(paths.path("/api/v1/symptoms/{id}").at("/get/operationId").asText())
        .isEqualTo("get_4");
    assertThat(paths.path("/api/v1/exercises/{id}").at("/get/operationId").asText())
        .isEqualTo("get_3");
  }

  @Test
  void should_publishRequiredIfMatch_when_theSymptomWriteRoutesAreGenerated() throws Exception {
    // Given/When
    String served =
        mockMvc.perform(get("/v3/api-docs")).andReturn().getResponse().getContentAsString();
    JsonNode entry =
        new ObjectMapper().readTree(served).path("paths").path("/api/v1/symptoms/{id}");

    // Then
    for (String method : List.of("patch", "delete")) {
      assertThat(entry.path(method).path("parameters"))
          .anySatisfy(
              header -> {
                assertThat(header.path("name").asText()).isEqualTo("If-Match");
                assertThat(header.path("in").asText()).isEqualTo("header");
                assertThat(header.path("required").asBoolean()).isTrue();
              });
    }
    assertThat(entry.at("/patch/responses/200/content/*~1*/schema/$ref").asText())
        .isEqualTo("#/components/schemas/SymptomEntryResponse");
    assertThat(entry.at("/delete/responses/204").isObject()).isTrue();
  }

  @Test
  void should_distinguishCreationAndListSchemas_when_apiTokensEndpointsAreGenerated()
      throws Exception {
    // Given/When
    String served =
        mockMvc.perform(get("/v3/api-docs")).andReturn().getResponse().getContentAsString();
    JsonNode document = new ObjectMapper().readTree(served);
    JsonNode paths = document.path("paths");
    JsonNode schemas = document.path("components").path("schemas");

    // Then: paths./api/v1/api-tokens.post exists; its 201 schema has token, while list item schema
    // has no token.
    JsonNode postRoute = paths.path("/api/v1/api-tokens").path("post");
    assertThat(postRoute.isMissingNode()).isFalse();

    String createdSchemaRef =
        postRoute
            .path("responses")
            .path("201")
            .path("content")
            .path("*/*")
            .path("schema")
            .path("$ref")
            .asText();
    String createdSchemaName = createdSchemaRef.substring(createdSchemaRef.lastIndexOf('/') + 1);
    JsonNode createdSchema = schemas.path(createdSchemaName);
    assertThat(createdSchema.path("properties").has("token")).isTrue();

    JsonNode getRoute = paths.path("/api/v1/api-tokens").path("get");
    assertThat(getRoute.isMissingNode()).isFalse();

    String listItemSchemaRef =
        getRoute
            .path("responses")
            .path("200")
            .path("content")
            .path("*/*")
            .path("schema")
            .path("items")
            .path("$ref")
            .asText();
    String listItemSchemaName = listItemSchemaRef.substring(listItemSchemaRef.lastIndexOf('/') + 1);
    JsonNode listItemSchema = schemas.path(listItemSchemaName);
    assertThat(listItemSchema.path("properties").has("token")).isFalse();
  }

  @Test
  void should_describeIdentityAndWriteSwitch_when_currentApiTokenPathIsGenerated()
      throws Exception {
    // Given/When
    String served =
        mockMvc.perform(get("/v3/api-docs")).andReturn().getResponse().getContentAsString();
    JsonNode document = new ObjectMapper().readTree(served);

    // Then: the 200 schema names the five identity fields and write switch, no secret and no hash
    String ref =
        document
            .path("paths")
            .path("/api/v1/api-tokens/current")
            .path("get")
            .path("responses")
            .path("200")
            .path("content")
            .path("*/*")
            .path("schema")
            .path("$ref")
            .asText();
    assertThat(ref).isNotEmpty();
    JsonNode schema =
        document.path("components").path("schemas").path(ref.substring(ref.lastIndexOf('/') + 1));
    java.util.Set<String> names = new java.util.TreeSet<>();
    schema.path("properties").propertyNames().forEach(names::add);
    assertThat(schema.path("properties").path("writeToolsEnabled").path("type").asText())
        .isEqualTo("boolean");
    assertThat(names)
        .containsExactlyInAnyOrder(
            "id", "name", "tokenPrefix", "scopes", "expiresAt", "writeToolsEnabled");
  }

  @Test
  void should_offerPlacesAndSymptomScopesAsCreatable_when_createRequestIsGenerated()
      throws Exception {
    // Given/When
    String served =
        mockMvc.perform(get("/v3/api-docs")).andReturn().getResponse().getContentAsString();
    JsonNode document = new ObjectMapper().readTree(served);

    // Then: the creatable enum lists places:read and both symptom scopes
    List<String> values = new ArrayList<>();
    document
        .path("components")
        .path("schemas")
        .path("CreateApiTokenRequest")
        .path("properties")
        .path("scopes")
        .path("items")
        .path("enum")
        .forEach(node -> values.add(node.asText()));
    assertThat(values).contains("places:read", "symptoms:read", "symptoms:write");
  }

  @Test
  void should_publishTheClearableNames_when_generatingThePatchSchema() throws Exception {
    // Given
    String served =
        mockMvc.perform(get("/v3/api-docs")).andReturn().getResponse().getContentAsString();
    JsonNode schemas = new ObjectMapper().readTree(served).path("components").path("schemas");

    // When
    JsonNode clear = schemas.path("PatchSessionRequest").path("properties").path("clearFields");

    // Then: the JSON names a client sends, never the Java constant names
    assertThat(clear.path("type").asString()).isEqualTo("array");
    List<String> names = new ArrayList<>();
    clear.path("items").path("enum").forEach(n -> names.add(n.asString()));
    assertThat(names)
        .containsExactly("note", "placeId", "startedAt", "durationSeconds", "perceivedEffort");
  }
}
