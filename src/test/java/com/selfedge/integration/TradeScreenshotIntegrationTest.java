package com.selfedge.integration;

import com.selfedge.entity.AssetClass;
import com.selfedge.entity.Trade;
import com.selfedge.entity.TradeSide;
import com.selfedge.entity.TradingAccount;
import com.selfedge.entity.TradingAccountType;
import com.selfedge.entity.User;
import com.selfedge.entity.UserRole;
import com.selfedge.repository.TradeRepository;
import com.selfedge.repository.TradeScreenshotRepository;
import com.selfedge.repository.TradingAccountRepository;
import com.selfedge.repository.UserRepository;
import com.selfedge.security.JwtService;
import com.selfedge.storage.ScreenshotStorage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class TradeScreenshotIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private TradingAccountRepository tradingAccountRepository;

    @Autowired
    private TradeRepository tradeRepository;

    @Autowired
    private TradeScreenshotRepository screenshotRepository;

    @Autowired
    private ScreenshotStorage screenshotStorage;

    @Autowired
    private JwtService jwtService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @AfterEach
    void cleanup() {
        List<String> keys = jdbcTemplate.queryForList("SELECT storage_path FROM trade_screenshots", String.class);
        for (String key : keys) {
            screenshotStorage.delete(key);
        }
        jdbcTemplate.update("DELETE FROM trade_screenshots");
        jdbcTemplate.update("DELETE FROM trades");
        jdbcTemplate.update("DELETE FROM strategies");
        jdbcTemplate.update("DELETE FROM trading_accounts");
        jdbcTemplate.update("DELETE FROM refresh_tokens");
        jdbcTemplate.update("DELETE FROM users");
    }

    @Test
    void flywayAppliesV3MigrationSuccessfully() {
        List<Map<String, Object>> history = jdbcTemplate.queryForList(
                "SELECT version, description, success FROM flyway_schema_history WHERE version = '3'"
        );
        assertEquals(1, history.size());
        assertEquals("3", history.get(0).get("version"));
        assertEquals(Boolean.TRUE, history.get(0).get("success"));
    }

    @Test
    void unauthenticatedRequestsReturn401AcrossAllEndpoints() throws Exception {
        UUID tradeId = UUID.randomUUID();
        UUID shotId = UUID.randomUUID();
        String base = "/api/v1/trades/" + tradeId + "/screenshots";

        mockMvc.perform(get(base)).andExpect(status().isUnauthorized());
        mockMvc.perform(multipart(base)
                        .file(new MockMultipartFile("files", "a.png", "image/png", createPng(16, 16)))
                        .param("category", "ENTRY")
                        .param("timeframe", "5m"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get(base + "/" + shotId + "/content")).andExpect(status().isUnauthorized());
        mockMvc.perform(delete(base + "/" + shotId)).andExpect(status().isUnauthorized());
        mockMvc.perform(get(base + "/download").param("category", "ENTRY")).andExpect(status().isUnauthorized());
    }

    @Test
    void enforcesOwnershipAcrossUploadListContentDeleteAndDownload() throws Exception {
        User owner = createUser("owner");
        User attacker = createUser("attacker");
        TradingAccount ownerAccount = createAccount(owner, "Owner Main");
        Trade ownerTrade = createTrade(owner, ownerAccount, 1L, "EURUSD");

        String ownerToken = bearerToken(owner);
        String attackerToken = bearerToken(attacker);
        String base = "/api/v1/trades/" + ownerTrade.getId() + "/screenshots";

        // Owner uploads one ENTRY screenshot
        mockMvc.perform(multipart(base)
                        .file(new MockMultipartFile("files", "entry.png", "image/png", createPng(32, 24)))
                        .param("category", "ENTRY")
                        .param("timeframe", "15m")
                        .header(HttpHeaders.AUTHORIZATION, ownerToken))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.screenshots[0].id").exists());

        UUID shotId = screenshotRepository.findAll().get(0).getId();

        // Attacker gets 404 on every endpoint (never leaks existence)
        mockMvc.perform(get(base).header(HttpHeaders.AUTHORIZATION, attackerToken))
                .andExpect(status().isNotFound());
        mockMvc.perform(multipart(base)
                        .file(new MockMultipartFile("files", "hack.png", "image/png", createPng(10, 10)))
                        .param("category", "ENTRY")
                        .param("timeframe", "5m")
                        .header(HttpHeaders.AUTHORIZATION, attackerToken))
                .andExpect(status().isNotFound());
        mockMvc.perform(get(base + "/" + shotId + "/content").header(HttpHeaders.AUTHORIZATION, attackerToken))
                .andExpect(status().isNotFound());
        mockMvc.perform(delete(base + "/" + shotId).header(HttpHeaders.AUTHORIZATION, attackerToken))
                .andExpect(status().isNotFound());
        mockMvc.perform(get(base + "/download").param("category", "ENTRY")
                        .header(HttpHeaders.AUTHORIZATION, attackerToken))
                .andExpect(status().isNotFound());

        assertEquals(1, screenshotRepository.count());
    }

    @Test
    void uploadListRetrieveDeleteAndIndependentEntryExitCountsWorkEndToEnd() throws Exception {
        User user = createUser("trader");
        TradingAccount account = createAccount(user, "Main");
        Trade trade = createTrade(user, account, 38L, "EURUSD");
        String token = bearerToken(user);
        String base = "/api/v1/trades/" + trade.getId() + "/screenshots";

        byte[] pngBytes = createPng(120, 80);
        byte[] jpgBytes = createJpeg(64, 48);

        // Upload multiple files into ENTRY 5m (including path traversal attempt in original filename)
        mockMvc.perform(multipart(base)
                        .file(new MockMultipartFile("files", "../../chart-entry.png", "image/png", pngBytes))
                        .file(new MockMultipartFile("files", "chart-entry-2.jpg", "image/jpeg", jpgBytes))
                        .param("category", "ENTRY")
                        .param("timeframe", "5m")
                        .header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.tradeId").value(trade.getId().toString()))
                .andExpect(jsonPath("$.screenshots.length()").value(2))
                .andExpect(jsonPath("$.screenshots[0].originalFilename").value("chart-entry.png"))
                .andExpect(jsonPath("$.screenshots[0].width").value(120))
                .andExpect(jsonPath("$.screenshots[0].height").value(80))
                .andExpect(jsonPath("$.screenshots[0].contentType").value("image/png"))
                .andExpect(jsonPath("$.screenshots[0].storagePath").doesNotExist())
                .andExpect(jsonPath("$.screenshots[1].originalFilename").value("chart-entry-2.jpg"))
                .andExpect(jsonPath("$.screenshots[1].contentType").value("image/jpeg"))
                .andExpect(jsonPath("$.entryCounts['5m']").value(2))
                .andExpect(jsonPath("$.exitCounts['5m']").value(0))
                .andExpect(jsonPath("$.entryTotal").value(2))
                .andExpect(jsonPath("$.exitTotal").value(0));

        // Upload one EXIT screenshot in 1H
        mockMvc.perform(multipart(base)
                        .file(new MockMultipartFile("files", "exit-1h.png", "image/png", pngBytes))
                        .param("category", "EXIT")
                        .param("timeframe", "1H")
                        .header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.entryTotal").value(2))
                .andExpect(jsonPath("$.exitTotal").value(1))
                .andExpect(jsonPath("$.exitCounts['1H']").value(1));

        // Filter listing by category=ENTRY&timeframe=5m
        mockMvc.perform(get(base)
                        .param("category", "ENTRY")
                        .param("timeframe", "5m")
                        .header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.screenshots.length()").value(2))
                .andExpect(jsonPath("$.entryTotal").value(2))
                .andExpect(jsonPath("$.exitTotal").value(1));

        // Retrieve image content securely
        var firstShot = screenshotRepository
                .findAllByTradeIdAndUserIdAndCategoryAndTimeframeOrderByCreatedAtAscIdAsc(
                        trade.getId(),
                        user.getId(),
                        com.selfedge.entity.ScreenshotCategory.ENTRY,
                        com.selfedge.entity.ScreenshotTimeframe.M5
                ).stream()
                .filter(s -> "chart-entry.png".equals(s.getOriginalFilename()))
                .findFirst()
                .orElseThrow();

        MvcResult contentResult = mockMvc.perform(get(base + "/" + firstShot.getId() + "/content")
                        .header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(status().isOk())
                .andExpect(content().contentType("image/png"))
                .andExpect(header().longValue(HttpHeaders.CONTENT_LENGTH, pngBytes.length))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, containsString("no-store")))
                .andReturn();

        assertArrayEquals(pngBytes, contentResult.getResponse().getContentAsByteArray());
        assertTrue(screenshotStorage.exists(firstShot.getStoragePath()));

        // Delete removes both DB metadata and physical file
        mockMvc.perform(delete(base + "/" + firstShot.getId())
                        .header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(status().isNoContent());

        assertFalse(screenshotRepository.existsById(firstShot.getId()));
        assertFalse(screenshotStorage.exists(firstShot.getStoragePath()));

        // Counts update accurately
        mockMvc.perform(get(base).header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.entryCounts['5m']").value(1))
                .andExpect(jsonPath("$.entryTotal").value(1))
                .andExpect(jsonPath("$.exitTotal").value(1));
    }

    @Test
    void validatesFileTypeMagicBytesSizeAndParameters() throws Exception {
        User user = createUser("validator");
        TradingAccount account = createAccount(user, "Main");
        Trade trade = createTrade(user, account, 1L, "XAUUSD");
        String token = bearerToken(user);
        String base = "/api/v1/trades/" + trade.getId() + "/screenshots";

        // Empty file
        mockMvc.perform(multipart(base)
                        .file(new MockMultipartFile("files", "empty.png", "image/png", new byte[0]))
                        .param("category", "ENTRY")
                        .param("timeframe", "1m")
                        .header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(status().isBadRequest());

        // Unsupported extension (.svg)
        mockMvc.perform(multipart(base)
                        .file(new MockMultipartFile("files", "evil.svg", "image/svg+xml", "<svg/>".getBytes(StandardCharsets.UTF_8)))
                        .param("category", "ENTRY")
                        .param("timeframe", "1m")
                        .header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(status().isBadRequest());

        // Spoofed .png containing plain text
        mockMvc.perform(multipart(base)
                        .file(new MockMultipartFile("files", "fake.png", "image/png", "not-an-image".getBytes(StandardCharsets.UTF_8)))
                        .param("category", "ENTRY")
                        .param("timeframe", "1m")
                        .header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(status().isBadRequest());

        // Extension mismatch (PNG bytes named .jpg)
        mockMvc.perform(multipart(base)
                        .file(new MockMultipartFile("files", "wrong.jpg", "image/jpeg", createPng(16, 16)))
                        .param("category", "ENTRY")
                        .param("timeframe", "1m")
                        .header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(status().isBadRequest());

        // File exceeding 10 MB
        byte[] oversize = new byte[10 * 1024 * 1024 + 1];
        mockMvc.perform(multipart(base)
                        .file(new MockMultipartFile("files", "huge.png", "image/png", oversize))
                        .param("category", "ENTRY")
                        .param("timeframe", "1m")
                        .header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(status().is(413));

        // Invalid timeframe
        mockMvc.perform(multipart(base)
                        .file(new MockMultipartFile("files", "ok.png", "image/png", createPng(16, 16)))
                        .param("category", "ENTRY")
                        .param("timeframe", "2H")
                        .header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(status().isBadRequest());

        // Invalid category
        mockMvc.perform(multipart(base)
                        .file(new MockMultipartFile("files", "ok.png", "image/png", createPng(16, 16)))
                        .param("category", "NOTES")
                        .param("timeframe", "1m")
                        .header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(status().isBadRequest());

        assertEquals(0, screenshotRepository.count());
    }

    @Test
    void downloadsSectionZipOrganizedByTimeframeAndDeduplicatesFilenames() throws Exception {
        User user = createUser("zipper");
        TradingAccount account = createAccount(user, "Main");
        Trade trade = createTrade(user, account, 12L, "BTCUSD");
        String token = bearerToken(user);
        String base = "/api/v1/trades/" + trade.getId() + "/screenshots";

        // Empty section returns 404
        mockMvc.perform(get(base + "/download").param("category", "ENTRY")
                        .header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(status().isNotFound());

        byte[] png = createPng(24, 24);
        mockMvc.perform(multipart(base)
                        .file(new MockMultipartFile("files", "chart.png", "image/png", png))
                        .file(new MockMultipartFile("files", "chart.png", "image/png", png))
                        .param("category", "ENTRY")
                        .param("timeframe", "5m")
                        .header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(status().isCreated());

        mockMvc.perform(multipart(base)
                        .file(new MockMultipartFile("files", "daily.png", "image/png", png))
                        .param("category", "ENTRY")
                        .param("timeframe", "1D")
                        .header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(status().isCreated());

        mockMvc.perform(multipart(base)
                        .file(new MockMultipartFile("files", "exit-only.png", "image/png", png))
                        .param("category", "EXIT")
                        .param("timeframe", "4H")
                        .header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(status().isCreated());

        MvcResult zipResult = mockMvc.perform(get(base + "/download").param("category", "ENTRY")
                        .header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(status().isOk())
                .andExpect(content().contentType("application/zip"))
                .andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION, containsString("trade-12-btcusd-entry-screenshots.zip")))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andReturn();

        Set<String> entryNames = new HashSet<>();
        try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(zipResult.getResponse().getContentAsByteArray()))) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                entryNames.add(entry.getName());
            }
        }

        assertEquals(Set.of("5m/chart.png", "5m/chart (2).png", "1D/daily.png"), entryNames);
    }

    @Test
    void archivedAccountAllowsReadAndDownloadButRejectsUploadAndDelete() throws Exception {
        User owner = createUser("archive-owner");
        User other = createUser("archive-other");
        TradingAccount account = createAccount(owner, "Archived Live");
        Trade trade = createTrade(owner, account, 1L, "EURUSD");
        String base = "/api/v1/trades/" + trade.getId() + "/screenshots";

        // Upload while active succeeds
        byte[] png = createPng(32, 32);
        mockMvc.perform(multipart(base)
                        .header(HttpHeaders.AUTHORIZATION, bearerToken(owner))
                        .file(new MockMultipartFile("files", "entry.png", "image/png", png))
                        .param("category", "ENTRY")
                        .param("timeframe", "5m"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.entryTotal").value(1));

        UUID shotId = screenshotRepository
                .findAllByTradeIdAndUserIdOrderByCreatedAtAscIdAsc(trade.getId(), owner.getId())
                .get(0)
                .getId();

        // Archive the account
        account.archive();
        tradingAccountRepository.saveAndFlush(account);

        // Read metadata, content, and ZIP download remain available
        mockMvc.perform(get(base)
                        .header(HttpHeaders.AUTHORIZATION, bearerToken(owner)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.entryTotal").value(1));

        mockMvc.perform(get(base + "/" + shotId + "/content")
                        .header(HttpHeaders.AUTHORIZATION, bearerToken(owner)))
                .andExpect(status().isOk())
                .andExpect(content().contentType("image/png"));

        mockMvc.perform(get(base + "/download")
                        .header(HttpHeaders.AUTHORIZATION, bearerToken(owner))
                        .param("category", "ENTRY"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION, containsString(".zip")));

        // Upload and delete on archived account return 409 Conflict without mutating data
        mockMvc.perform(multipart(base)
                        .header(HttpHeaders.AUTHORIZATION, bearerToken(owner))
                        .file(new MockMultipartFile("files", "blocked.png", "image/png", png))
                        .param("category", "EXIT")
                        .param("timeframe", "15m"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message", containsString("archived")));

        mockMvc.perform(delete(base + "/" + shotId)
                        .header(HttpHeaders.AUTHORIZATION, bearerToken(owner)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message", containsString("archived")));

        assertEquals(1, screenshotRepository.count());

        // Cross-user requests still return 404 (never leak archived status)
        mockMvc.perform(multipart(base)
                        .header(HttpHeaders.AUTHORIZATION, bearerToken(other))
                        .file(new MockMultipartFile("files", "x.png", "image/png", png))
                        .param("category", "ENTRY")
                        .param("timeframe", "5m"))
                .andExpect(status().isNotFound());

        mockMvc.perform(delete(base + "/" + shotId)
                        .header(HttpHeaders.AUTHORIZATION, bearerToken(other)))
                .andExpect(status().isNotFound());
    }

    private User createUser(String suffix) {
        String email = "shot-" + suffix + "-" + UUID.randomUUID().toString().substring(0, 8) + "@example.com";
        return userRepository.save(new User(
                "Shot",
                "Tester",
                email,
                "hashed-password",
                UserRole.USER,
                Instant.now(),
                "1.0"
        ));
    }

    private TradingAccount createAccount(User user, String name) {
        return tradingAccountRepository.save(new TradingAccount(
                user,
                name,
                "Broker",
                TradingAccountType.LIVE,
                "USD",
                new BigDecimal("10000.0000")
        ));
    }

    private Trade createTrade(User user, TradingAccount account, long tradeNumber, String instrument) {
        return tradeRepository.save(new Trade(
                user,
                account,
                null,
                tradeNumber,
                instrument,
                AssetClass.FOREX,
                TradeSide.BUY,
                new BigDecimal("1.06000000"),
                new BigDecimal("1000.00000000"),
                null,
                null,
                BigDecimal.ZERO,
                BigDecimal.ZERO,
                new BigDecimal("10.0000"),
                Instant.parse("2026-12-10T10:00:00Z"),
                null
        ));
    }

    private String bearerToken(User user) {
        return "Bearer " + jwtService.generateAccessToken(user);
    }

    private static byte[] createPng(int width, int height) throws Exception {
        BufferedImage img = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        g.setColor(Color.DARK_GRAY);
        g.fillRect(0, 0, width, height);
        g.dispose();
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        ImageIO.write(img, "png", baos);
        return baos.toByteArray();
    }

    private static byte[] createJpeg(int width, int height) throws Exception {
        BufferedImage img = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setColor(Color.BLACK);
        g.fillRect(0, 0, width, height);
        g.dispose();
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        ImageIO.write(img, "jpg", baos);
        return baos.toByteArray();
    }
}
