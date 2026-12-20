package dev.ysntrkc.focusflow.config;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.media.IntegerSchema;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.security.SecurityScheme;
import io.swagger.v3.oas.models.servers.Server;

@Configuration(proxyBeanMethods = false)
class OpenApiConfig {
  @Bean
  OpenAPI focusFlowApi() {
    return new OpenAPI()
        .info(new Info().title("FocusFlow API").version("v1"))
        .addServersItem(new Server().url("/"))
        .components(
            new Components()
                .addSecuritySchemes(
                    "bearerAuth",
                    new SecurityScheme()
                        .type(SecurityScheme.Type.HTTP)
                        .scheme("bearer")
                        .bearerFormat("JWT")));
  }

  @Bean
  OpenApiCustomizer responsesListEveryField() {
    // Response records serialise every component (null included), so every property is present.
    // Schemas that declare their own required list (e.g. a NON_NULL field) are left alone.
    return api ->
        api.getComponents().getSchemas().entrySet().stream()
            .filter(
                e ->
                    e.getKey().endsWith("Response")
                        || e.getKey().endsWith("Snapshot")
                        || e.getKey().endsWith("Forecast")
                        || e.getKey().endsWith("Words")
                        || e.getKey().endsWith("Change")
                        || e.getKey().equals("HeatmapCell")
                        || e.getKey().equals("WeekBucket")
                        || e.getKey().equals("ProjectSeries")
                        || e.getKey().equals("EstimateAccuracy"))
            .map(Map.Entry::getValue)
            .filter(schema -> schema.getProperties() != null && schema.getRequired() == null)
            .forEach(
                schema -> schema.setRequired(new ArrayList<>(schema.getProperties().keySet())));
  }

  @Bean
  OpenApiCustomizer expiryOptions() {
    // Swagger's allowableValues annotation emits strings, even on an integer property.
    return api -> {
      var schemas = api.getComponents().getSchemas();
      schemas
          .get("CreateInviteRequest")
          .addProperty(
              "expiresInDays", new IntegerSchema().format("int32")._enum(List.of(1, 7, 30)));
      schemas
          .get("CreateApiTokenRequest")
          .addProperty(
              "expiresInDays", new IntegerSchema().format("int32")._enum(List.of(30, 90, 365)));
    };
  }

  @Bean
  OpenApiCustomizer nullableTaskArrays() {
    // Swagger emits a plain array even when @ArraySchema declares a union type.
    return api -> {
      var schemas = api.getComponents().getSchemas();
      for (String request : List.of("CreateTaskRequest", "UpdateTaskRequest")) {
        Schema<?> requestSchema = schemas.get(request);
        var properties = requestSchema.getProperties();
        for (String field : List.of("checklist", "tagIds")) {
          var array = properties.get(field);
          array.setType(null);
          array.setTypes(new LinkedHashSet<>(List.of("array", "null")));
        }
      }
    };
  }

  @Bean
  OpenApiCustomizer nullableNestedObjects() {
    return api -> {
      var schemas = api.getComponents().getSchemas();
      makeNullableRef(schemas.get("MilestoneForecast"), "words", "MilestoneWords");
      makeNullableRef(
          schemas.get("ProjectWordCountsResponse"), "baselineBeforeFrom", "WordCountResponse");
      makeNullableRef(schemas.get("ProjectWordCountsResponse"), "change", "WordCountChange");
      makeNullableRef(schemas.get("InsightsResponse"), "estimateAccuracy", "EstimateAccuracy");
    };
  }

  private static void makeNullableRef(Schema<?> parent, String field, String refName) {
    if (parent == null
        || parent.getProperties() == null
        || !parent.getProperties().containsKey(field)) {
      return;
    }
    var union = new Schema<>();
    union.setAnyOf(
        List.of(
            new Schema<>().$ref("#/components/schemas/" + refName),
            new Schema<>().types(new LinkedHashSet<>(List.of("null")))));
    parent.getProperties().put(field, union);
  }
}
