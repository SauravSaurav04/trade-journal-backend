package com.selfedge.integration;

import com.selfedge.entity.Strategy;
import com.selfedge.entity.User;
import com.selfedge.entity.UserRole;
import com.selfedge.repository.StrategyRepository;
import com.selfedge.repository.UserRepository;
import com.selfedge.security.JwtService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.yaml.snakeyaml.Yaml;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import static org.hamcrest.Matchers.hasSize;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class StrategyIntegrationTest {

    private static final String BASE_ENDPOINT = "/api/v1/strategies";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private StrategyRepository strategyRepository;

    @Autowired
    private JwtService jwtService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @AfterEach
    void cleanup() {
        jdbcTemplate.update("DELETE FROM trades");
        jdbcTemplate.update("DELETE FROM strategies");
        jdbcTemplate.update("DELETE FROM trading_accounts");
        jdbcTemplate.update("DELETE FROM refresh_tokens");
        jdbcTemplate.update("DELETE FROM users");
    }

    @Test
    void unauthenticatedListStrategiesReturns401() throws Exception {
        mockMvc.perform(get(BASE_ENDPOINT))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401));
    }

    @Test
    void returnsOnlyAuthenticatedUsersStrategiesOrderedByNameIncludingArchived() throws Exception {
        User owner = createUser("owner");
        User other = createUser("other");

        Strategy zebra = strategyRepository.save(new Strategy(owner, "Zebra Fade", "Mean reversion"));
        Strategy alpha = strategyRepository.save(new Strategy(owner, "Alpha Breakout", "Opening range"));
        alpha.archive();
        strategyRepository.save(alpha);
        strategyRepository.save(new Strategy(other, "Secret Strategy", "Should not leak"));

        String token = "Bearer " + jwtService.generateAccessToken(owner);

        mockMvc.perform(get(BASE_ENDPOINT)
                        .header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.strategies", hasSize(2)))
                .andExpect(jsonPath("$.strategies[0].id").value(alpha.getId().toString()))
                .andExpect(jsonPath("$.strategies[0].name").value("Alpha Breakout"))
                .andExpect(jsonPath("$.strategies[0].archived").value(true))
                .andExpect(jsonPath("$.strategies[1].id").value(zebra.getId().toString()))
                .andExpect(jsonPath("$.strategies[1].name").value("Zebra Fade"))
                .andExpect(jsonPath("$.strategies[1].archived").value(false));
    }

    @Test
    void returnsEmptyListWhenUserHasNoStrategies() throws Exception {
        User user = createUser("empty");
        String token = "Bearer " + jwtService.generateAccessToken(user);

        mockMvc.perform(get(BASE_ENDPOINT)
                        .header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.strategies", hasSize(0)));
    }

    @Test
    @SuppressWarnings("unchecked")
    void openApiSpecDefinesStrategiesEndpointAndSchemas() throws Exception {
        MvcResult result = mockMvc.perform(get("/docs/trade-journal-backend.yaml"))
                .andExpect(status().isOk())
                .andReturn();

        Map<String, Object> spec = new Yaml().load(result.getResponse().getContentAsString());
        assertNotNull(spec);
        Map<String, Object> paths = (Map<String, Object>) spec.get("paths");
        assertTrue(paths.containsKey(BASE_ENDPOINT));
        Map<String, Object> strategiesPath = (Map<String, Object>) paths.get(BASE_ENDPOINT);
        assertTrue(strategiesPath.containsKey("get"));

        Map<String, Object> components = (Map<String, Object>) spec.get("components");
        Map<String, Object> schemas = (Map<String, Object>) components.get("schemas");
        assertTrue(schemas.containsKey("StrategyResponse"));
        assertTrue(schemas.containsKey("StrategyListResponse"));
    }

    private User createUser(String suffix) {
        String email = "strategy-" + suffix + "-" + UUID.randomUUID().toString().substring(0, 8) + "@example.com";
        return userRepository.save(new User(
                "Strategy",
                "Tester",
                email,
                "hashed-password",
                UserRole.USER,
                Instant.now(),
                "1.0"
        ));
    }
}
