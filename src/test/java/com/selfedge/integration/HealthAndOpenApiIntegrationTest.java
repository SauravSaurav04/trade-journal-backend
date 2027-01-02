package com.selfedge.integration;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.yaml.snakeyaml.Yaml;

import java.util.List;
import java.util.Map;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class HealthAndOpenApiIntegrationTest {

	@Autowired
	private MockMvc mockMvc;

	@Test
	void applicationHealthEndpointReturnsUp() throws Exception {
		mockMvc.perform(get("/api/v1/health"))
				.andExpect(status().isOk())
				.andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
				.andExpect(content().json("{\"status\":\"UP\"}", JsonCompareMode.STRICT));
	}

	@Test
	void actuatorHealthEndpointReturnsUpWithoutDetails() throws Exception {
		mockMvc.perform(get("/actuator/health"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.status").value("UP"))
				.andExpect(jsonPath("$.components").doesNotExist());
	}

	@Test
	@WithMockUser
	void nonHealthActuatorEndpointsAreNotExposed() throws Exception {
		mockMvc.perform(get("/actuator/env"))
				.andExpect(status().isNotFound());
	}

	@Test
	void swaggerConfigPointsToExternalYamlSpec() throws Exception {
		mockMvc.perform(get("/v3/api-docs/swagger-config"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.url").value("/docs/trade-journal-backend.yaml"));
	}

	@Test
	void swaggerUiIsAccessibleAndLoadsExternalYamlSpec() throws Exception {
		mockMvc.perform(get("/swagger-ui.html"))
				.andExpect(status().is3xxRedirection())
				.andExpect(header().string("Location", containsString("/swagger-ui/index.html")));

		mockMvc.perform(get("/swagger-ui/index.html"))
				.andExpect(status().isOk())
				.andExpect(content().string(containsString("Swagger UI")))
				.andExpect(content().string(not("")));

		mockMvc.perform(get("/swagger-ui/swagger-initializer.js"))
				.andExpect(status().isOk())
				.andExpect(content().string(containsString("/v3/api-docs/swagger-config")));
	}

	@Test
	@SuppressWarnings("unchecked")
	void openApiYamlIsValidAndDefinesHealthContract() throws Exception {
		MvcResult result = mockMvc.perform(get("/docs/trade-journal-backend.yaml"))
				.andExpect(status().isOk())
				.andReturn();

		String yamlContent = result.getResponse().getContentAsString();
		Map<String, Object> spec = new Yaml().load(yamlContent);

		assertNotNull(spec);
		assertEquals("3.1.0", spec.get("openapi"));

		Map<String, Object> info = (Map<String, Object>) spec.get("info");
		assertNotNull(info);
		assertEquals("SelfEdge Backend API", info.get("title"));
		assertEquals("REST API documentation for the SelfEdge Trading Journal application.", info.get("description"));
		assertEquals("1.0.0", info.get("version"));

		Map<String, Object> paths = (Map<String, Object>) spec.get("paths");
		assertNotNull(paths);
		Map<String, Object> healthPath = (Map<String, Object>) paths.get("/api/v1/health");
		assertNotNull(healthPath);
		Map<String, Object> getOperation = (Map<String, Object>) healthPath.get("get");
		assertNotNull(getOperation);
		assertEquals("getApplicationHealth", getOperation.get("operationId"));
		assertEquals("Application Health Check", getOperation.get("summary"));

		Map<String, Object> responses = (Map<String, Object>) getOperation.get("responses");
		assertNotNull(responses);
		assertTrue(responses.containsKey("200"));

		Map<String, Object> components = (Map<String, Object>) spec.get("components");
		assertNotNull(components);
		Map<String, Object> schemas = (Map<String, Object>) components.get("schemas");
		assertNotNull(schemas);
		Map<String, Object> healthResponse = (Map<String, Object>) schemas.get("HealthResponse");
		assertNotNull(healthResponse);
		assertEquals("object", healthResponse.get("type"));
		List<String> required = (List<String>) healthResponse.get("required");
		assertTrue(required.contains("status"));
		Map<String, Object> properties = (Map<String, Object>) healthResponse.get("properties");
		assertNotNull(properties);
		Map<String, Object> statusProperty = (Map<String, Object>) properties.get("status");
		assertNotNull(statusProperty);
		assertEquals("string", statusProperty.get("type"));

		// Verify Authentication and Users API contracts exist in centralized YAML
		assertTrue(paths.containsKey("/api/v1/auth/register"));
		assertTrue(paths.containsKey("/api/v1/auth/login"));
		assertTrue(paths.containsKey("/api/v1/auth/refresh"));
		assertTrue(paths.containsKey("/api/v1/auth/logout"));
		assertTrue(paths.containsKey("/api/v1/users/me"));

		assertTrue(schemas.containsKey("RegisterRequest"));
		assertTrue(schemas.containsKey("LoginRequest"));
		assertTrue(schemas.containsKey("UserResponse"));
		assertTrue(schemas.containsKey("AuthResponse"));
		assertTrue(schemas.containsKey("ApiError"));
		assertTrue(schemas.containsKey("ValidationError"));

		Map<String, Object> securitySchemes = (Map<String, Object>) components.get("securitySchemes");
		assertNotNull(securitySchemes);
		assertTrue(securitySchemes.containsKey("bearerAuth"));
		assertTrue(securitySchemes.containsKey("refreshTokenCookie"));

		// Verify Trading Accounts POST contract exists in centralized YAML
		Map<String, Object> tradingAccountsPath = (Map<String, Object>) paths.get("/api/v1/trading-accounts");
		assertNotNull(tradingAccountsPath);
		assertTrue(tradingAccountsPath.containsKey("get"));
		Map<String, Object> postAccountOp = (Map<String, Object>) tradingAccountsPath.get("post");
		assertNotNull(postAccountOp);
		assertEquals("createTradingAccount", postAccountOp.get("operationId"));
		Map<String, Object> postResponses = (Map<String, Object>) postAccountOp.get("responses");
		assertNotNull(postResponses);
		assertTrue(postResponses.containsKey("201"));
		assertTrue(postResponses.containsKey("400"));
		assertTrue(postResponses.containsKey("401"));
		assertTrue(schemas.containsKey("CreateTradingAccountRequest"));
		assertTrue(schemas.containsKey("SupportedAccountCurrency"));
		assertTrue(schemas.containsKey("TradingAccountType"));
		assertTrue(schemas.containsKey("TradingAccountResponse"));

		// Verify Users PUT and Change Password POST contracts
		Map<String, Object> usersMePath = (Map<String, Object>) paths.get("/api/v1/users/me");
		assertNotNull(usersMePath);
		assertTrue(usersMePath.containsKey("get"));
		assertTrue(usersMePath.containsKey("put"));
		assertTrue(paths.containsKey("/api/v1/auth/change-password"));
		assertTrue(schemas.containsKey("UpdateUserProfileRequest"));
		assertTrue(schemas.containsKey("ChangePasswordRequest"));

		// Verify Trading Account DELETE contract and optional broker field
		Map<String, Object> accountByIdPath = (Map<String, Object>) paths.get("/api/v1/trading-accounts/{accountId}");
		assertNotNull(accountByIdPath);
		assertTrue(accountByIdPath.containsKey("delete"));
		Map<String, Object> createAccountSchema = (Map<String, Object>) schemas.get("CreateTradingAccountRequest");
		Map<String, Object> createProps = (Map<String, Object>) createAccountSchema.get("properties");
		assertTrue(createProps.containsKey("broker"));
	}
}
