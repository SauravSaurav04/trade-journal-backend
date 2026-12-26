package com.selfedge.config;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.PathItem;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.media.ArraySchema;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.media.ObjectSchema;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.media.StringSchema;
import io.swagger.v3.oas.models.responses.ApiResponse;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.List;

@Configuration
public class OpenApiConfig {

	private static final String HEALTH_ENDPOINT_PATH = "/actuator/health";
	private static final String HEALTH_SCHEMA_NAME = "HealthResponse";

	@Bean
	public OpenAPI selfEdgeOpenAPI() {
		return new OpenAPI()
				.info(new Info()
						.title("SelfEdge Backend API")
						.description("REST API documentation for the SelfEdge Trading Journal application.")
						.version("1.0.0"));
	}

	@Bean
	public OpenApiCustomizer healthEndpointOpenApiCustomizer() {
		return openApi -> {
			if (openApi.getPaths() == null) {
				return;
			}
			PathItem healthPath = openApi.getPaths().get(HEALTH_ENDPOINT_PATH);
			if (healthPath == null || healthPath.getGet() == null) {
				return;
			}

			Schema<?> healthResponseSchema = new ObjectSchema()
					.description("Application health status returned by Spring Boot Actuator.")
					.addProperty("status", new StringSchema()
							.description("Overall health status of the application.")
							.example("UP"))
					.addProperty("groups", new ArraySchema()
							.description("Configured health groups exposed by Spring Boot Actuator.")
							.items(new StringSchema())
							.example(List.of("liveness", "readiness")))
					.required(List.of("status"));

			openApi.schema(HEALTH_SCHEMA_NAME, healthResponseSchema);

			Schema<?> healthSchemaRef = new Schema<>().$ref("#/components/schemas/" + HEALTH_SCHEMA_NAME);
			MediaType mediaType = new MediaType().schema(healthSchemaRef);

			Operation healthOperation = healthPath.getGet();
			healthOperation
					.summary("Application Health Check")
					.description("Checks whether the SelfEdge backend application is running and healthy.");

			if (healthOperation.getResponses() != null) {
				ApiResponse okResponse = healthOperation.getResponses().get("200");
				if (okResponse != null) {
					okResponse.setDescription("Application is running and healthy.");
					Content content = okResponse.getContent();
					if (content != null) {
						content.replaceAll((key, value) -> mediaType);
					} else {
						okResponse.setContent(new Content().addMediaType("application/json", mediaType));
					}
				}
				healthOperation.getResponses().addApiResponse("503", new ApiResponse()
						.description("Application is unavailable or unhealthy.")
						.content(new Content().addMediaType("application/json", mediaType)));
			}
		};
	}
}
