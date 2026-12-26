package com.selfedge;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class HealthAndOpenApiIntegrationTests {

	@Autowired
	private MockMvc mockMvc;

	@Test
	void healthEndpointReturnsUpWithoutDetails() throws Exception {
		mockMvc.perform(get("/actuator/health"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.status").value("UP"))
				.andExpect(jsonPath("$.components").doesNotExist());
	}

	@Test
	void nonHealthActuatorEndpointsAreNotExposed() throws Exception {
		mockMvc.perform(get("/actuator/env"))
				.andExpect(status().isNotFound());
	}

	@Test
	void openApiJsonContainsMetadataAndHealthEndpoint() throws Exception {
		mockMvc.perform(get("/v3/api-docs"))
				.andExpect(status().isOk())
				.andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
				.andExpect(jsonPath("$.info.title").value("SelfEdge Backend API"))
				.andExpect(jsonPath("$.info.description").value("REST API documentation for the SelfEdge Trading Journal application."))
				.andExpect(jsonPath("$.info.version").value("1.0.0"))
				.andExpect(jsonPath("$.paths['/actuator/health'].get.summary").value("Application Health Check"))
				.andExpect(jsonPath("$.paths['/actuator/health'].get.responses['200'].content['application/json'].schema.$ref")
						.value("#/components/schemas/HealthResponse"))
				.andExpect(jsonPath("$.paths['/actuator/health'].get.responses['503']").exists())
				.andExpect(jsonPath("$.components.schemas.HealthResponse.properties.status.type").value("string"));
	}

	@Test
	void openApiYamlIsAccessible() throws Exception {
		mockMvc.perform(get("/v3/api-docs.yaml"))
				.andExpect(status().isOk())
				.andExpect(content().string(containsString("SelfEdge Backend API")))
				.andExpect(content().string(containsString("/actuator/health")));
	}

	@Test
	void swaggerUiIsAccessible() throws Exception {
		mockMvc.perform(get("/swagger-ui.html"))
				.andExpect(status().is3xxRedirection())
				.andExpect(header().string("Location", containsString("/swagger-ui/index.html")));

		mockMvc.perform(get("/swagger-ui/index.html"))
				.andExpect(status().isOk())
				.andExpect(content().string(containsString("Swagger UI")))
				.andExpect(content().string(not("")));
	}
}
