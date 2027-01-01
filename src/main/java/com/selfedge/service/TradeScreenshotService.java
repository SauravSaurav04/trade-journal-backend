package com.selfedge.service;

import com.selfedge.dto.trade.TradeScreenshotListResponse;
import com.selfedge.dto.trade.TradeScreenshotResponse;
import com.selfedge.entity.ScreenshotCategory;
import com.selfedge.entity.ScreenshotTimeframe;
import com.selfedge.entity.Trade;
import com.selfedge.entity.TradeScreenshot;
import com.selfedge.entity.User;
import com.selfedge.exception.InvalidRequestParameterException;
import com.selfedge.exception.ResourceNotFoundException;
import com.selfedge.exception.TradeStateConflictException;
import com.selfedge.repository.TradeRepository;
import com.selfedge.repository.TradeScreenshotRepository;
import com.selfedge.repository.TradeScreenshotRepository.ScreenshotCountProjection;
import com.selfedge.repository.UserRepository;
import com.selfedge.storage.ScreenshotFileValidator;
import com.selfedge.storage.ScreenshotFileValidator.ValidatedScreenshot;
import com.selfedge.storage.ScreenshotStorage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.multipart.MultipartFile;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

@Service
public class TradeScreenshotService {

    private static final Logger log = LoggerFactory.getLogger(TradeScreenshotService.class);
    private static final int MAX_FILES_PER_UPLOAD = 20;

    private final TradeRepository tradeRepository;
    private final UserRepository userRepository;
    private final TradeScreenshotRepository screenshotRepository;
    private final ScreenshotFileValidator fileValidator;
    private final ScreenshotStorage screenshotStorage;

    public TradeScreenshotService(
            TradeRepository tradeRepository,
            UserRepository userRepository,
            TradeScreenshotRepository screenshotRepository,
            ScreenshotFileValidator fileValidator,
            ScreenshotStorage screenshotStorage
    ) {
        this.tradeRepository = tradeRepository;
        this.userRepository = userRepository;
        this.screenshotRepository = screenshotRepository;
        this.fileValidator = fileValidator;
        this.screenshotStorage = screenshotStorage;
    }

    @Transactional(readOnly = true)
    public TradeScreenshotListResponse listScreenshots(
            UUID userId,
            UUID tradeId,
            ScreenshotCategory category,
            ScreenshotTimeframe timeframe
    ) {
        verifyTradeOwnership(userId, tradeId);

        List<TradeScreenshot> records;
        if (category != null && timeframe != null) {
            records = screenshotRepository
                    .findAllByTradeIdAndUserIdAndCategoryAndTimeframeOrderByCreatedAtAscIdAsc(
                            tradeId, userId, category, timeframe
                    );
        } else if (category != null) {
            records = screenshotRepository
                    .findAllByTradeIdAndUserIdAndCategoryOrderByTimeframeAscCreatedAtAscIdAsc(
                            tradeId, userId, category
                    );
        } else {
            records = screenshotRepository
                    .findAllByTradeIdAndUserIdOrderByCreatedAtAscIdAsc(tradeId, userId);
        }

        List<TradeScreenshotResponse> items = records.stream()
                .map(TradeScreenshotResponse::from)
                .toList();

        return buildListResponse(tradeId, userId, items);
    }

    @Transactional
    public TradeScreenshotListResponse uploadScreenshots(
            UUID userId,
            UUID tradeId,
            ScreenshotCategory category,
            ScreenshotTimeframe timeframe,
            List<MultipartFile> files
    ) {
        if (category == null) {
            throw new InvalidRequestParameterException("Screenshot category is required.");
        }
        if (timeframe == null) {
            throw new InvalidRequestParameterException("Screenshot timeframe is required.");
        }
        if (files == null || files.isEmpty()) {
            throw new InvalidRequestParameterException("At least one screenshot file is required.");
        }
        if (files.size() > MAX_FILES_PER_UPLOAD) {
            throw new InvalidRequestParameterException(
                    "You can upload at most " + MAX_FILES_PER_UPLOAD + " screenshots per request."
            );
        }

        // Verify ownership first so cross-user IDs always return 404 (never leak archived status).
        Trade trade = verifyTradeOwnershipWithAccount(userId, tradeId);
        if (trade.getAccount().isArchived()) {
            throw new TradeStateConflictException(
                    "Screenshots in an archived trading account are read-only and cannot be uploaded."
            );
        }
        User user = userRepository.getReferenceById(userId);

        // Validate all files completely before persisting any file or metadata.
        List<ValidatedScreenshot> validatedFiles = new ArrayList<>(files.size());
        for (MultipartFile file : files) {
            validatedFiles.add(fileValidator.validate(file));
        }

        List<String> storedKeys = new ArrayList<>(validatedFiles.size());
        List<TradeScreenshot> entities = new ArrayList<>(validatedFiles.size());

        try {
            for (ValidatedScreenshot validated : validatedFiles) {
                String storageKey = buildStorageKey(userId, tradeId, category, timeframe, validated.extension());
                screenshotStorage.store(storageKey, validated.content(), validated.contentType());
                storedKeys.add(storageKey);

                TradeScreenshot entity = new TradeScreenshot(
                        user,
                        trade,
                        category,
                        timeframe,
                        storageKey,
                        validated.originalFilename(),
                        validated.contentType(),
                        validated.fileSize(),
                        validated.width(),
                        validated.height()
                );
                entities.add(entity);
            }

            List<TradeScreenshot> saved = screenshotRepository.saveAllAndFlush(entities);
            List<TradeScreenshotResponse> responses = saved.stream()
                    .map(TradeScreenshotResponse::from)
                    .toList();

            return buildListResponse(tradeId, userId, responses);
        } catch (RuntimeException ex) {
            for (String key : storedKeys) {
                screenshotStorage.delete(key);
            }
            throw ex;
        }
    }

    @Transactional(readOnly = true)
    public ScreenshotContentResult getScreenshotContent(UUID userId, UUID tradeId, UUID screenshotId) {
        verifyTradeOwnership(userId, tradeId);
        TradeScreenshot screenshot = screenshotRepository
                .findByIdAndTradeIdAndUserId(screenshotId, tradeId, userId)
                .orElseThrow(() -> new ResourceNotFoundException("Screenshot was not found."));

        try (InputStream stream = screenshotStorage.openStream(screenshot.getStoragePath())) {
            byte[] content = stream.readAllBytes();
            return new ScreenshotContentResult(
                    screenshot.getOriginalFilename(),
                    screenshot.getContentType(),
                    content
            );
        } catch (IOException ex) {
            log.error("Failed to read screenshot content for id {}", screenshotId, ex);
            throw new ResourceNotFoundException("Screenshot file could not be read.");
        }
    }

    @Transactional
    public void deleteScreenshot(UUID userId, UUID tradeId, UUID screenshotId) {
        // Verify ownership first so cross-user IDs always return 404 (never leak archived status).
        Trade trade = verifyTradeOwnershipWithAccount(userId, tradeId);
        if (trade.getAccount().isArchived()) {
            throw new TradeStateConflictException(
                    "Screenshots in an archived trading account are read-only and cannot be deleted."
            );
        }
        TradeScreenshot screenshot = screenshotRepository
                .findByIdAndTradeIdAndUserId(screenshotId, tradeId, userId)
                .orElseThrow(() -> new ResourceNotFoundException("Screenshot was not found."));

        String storageKey = screenshot.getStoragePath();
        screenshotRepository.delete(screenshot);
        screenshotRepository.flush();

        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    screenshotStorage.delete(storageKey);
                }
            });
        } else {
            screenshotStorage.delete(storageKey);
        }
    }

    @Transactional(readOnly = true)
    public ZipDownloadResult downloadSectionZip(UUID userId, UUID tradeId, ScreenshotCategory category) {
        if (category == null) {
            throw new InvalidRequestParameterException("Screenshot category is required.");
        }

        Trade trade = verifyTradeOwnership(userId, tradeId);
        List<TradeScreenshot> screenshots = screenshotRepository
                .findAllByTradeIdAndUserIdAndCategoryOrderByTimeframeAscCreatedAtAscIdAsc(
                        tradeId, userId, category
                );

        if (screenshots.isEmpty()) {
            String label = category == ScreenshotCategory.ENTRY ? "Entry Analysis" : "Exit Analysis";
            throw new ResourceNotFoundException("No " + label + " screenshots available to download.");
        }

        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        Set<String> usedEntryNames = new HashSet<>();

        try (ZipOutputStream zos = new ZipOutputStream(baos)) {
            for (TradeScreenshot screenshot : screenshots) {
                String folder = screenshot.getTimeframe().getLabel();
                String safeName = sanitizeZipFilename(screenshot.getOriginalFilename());
                String entryName = deduplicateEntryName(usedEntryNames, folder + "/" + safeName);

                ZipEntry entry = new ZipEntry(entryName);
                zos.putNextEntry(entry);
                try (InputStream stream = screenshotStorage.openStream(screenshot.getStoragePath())) {
                    stream.transferTo(zos);
                }
                zos.closeEntry();
            }
        } catch (IOException ex) {
            log.error("Failed to build screenshot ZIP archive for trade {} category {}", tradeId, category, ex);
            throw new IllegalStateException("Failed to prepare screenshot download archive.", ex);
        }

        String zipFilename = buildZipFilename(trade, category);
        return new ZipDownloadResult(zipFilename, baos.toByteArray());
    }

    private Trade verifyTradeOwnership(UUID userId, UUID tradeId) {
        return tradeRepository.findByIdAndUserId(tradeId, userId)
                .orElseThrow(() -> new ResourceNotFoundException("Trade was not found."));
    }

    private Trade verifyTradeOwnershipWithAccount(UUID userId, UUID tradeId) {
        return tradeRepository.findByIdAndUserIdWithDetails(tradeId, userId)
                .orElseThrow(() -> new ResourceNotFoundException("Trade was not found."));
    }

    private TradeScreenshotListResponse buildListResponse(
            UUID tradeId,
            UUID userId,
            List<TradeScreenshotResponse> screenshots
    ) {
        Map<String, Long> entryCounts = initializeTimeframeCounts();
        Map<String, Long> exitCounts = initializeTimeframeCounts();
        long entryTotal = 0;
        long exitTotal = 0;

        List<ScreenshotCountProjection> rows = screenshotRepository.countByCategoryAndTimeframe(tradeId, userId);
        for (ScreenshotCountProjection row : rows) {
            String tfLabel = row.getTimeframe().getLabel();
            long count = row.getTotal();
            if (row.getCategory() == ScreenshotCategory.ENTRY) {
                entryCounts.put(tfLabel, count);
                entryTotal += count;
            } else {
                exitCounts.put(tfLabel, count);
                exitTotal += count;
            }
        }

        return new TradeScreenshotListResponse(
                tradeId,
                screenshots,
                entryCounts,
                exitCounts,
                entryTotal,
                exitTotal
        );
    }

    private static Map<String, Long> initializeTimeframeCounts() {
        Map<String, Long> counts = new LinkedHashMap<>();
        for (ScreenshotTimeframe tf : ScreenshotTimeframe.values()) {
            counts.put(tf.getLabel(), 0L);
        }
        return counts;
    }

    private static String buildStorageKey(
            UUID userId,
            UUID tradeId,
            ScreenshotCategory category,
            ScreenshotTimeframe timeframe,
            String extension
    ) {
        return userId
                + "/" + tradeId
                + "/" + category.name().toLowerCase(Locale.ROOT)
                + "/" + timeframe.getLabel()
                + "/" + UUID.randomUUID()
                + "." + extension;
    }

    private static String sanitizeZipFilename(String rawName) {
        String safe = rawName == null ? "screenshot.png" : rawName.replace('\\', '/');
        int lastSlash = safe.lastIndexOf('/');
        if (lastSlash >= 0) {
            safe = safe.substring(lastSlash + 1);
        }
        safe = safe.replaceAll("[^a-zA-Z0-9._()\\- ]+", "_").trim();
        if (safe.isEmpty() || ".".equals(safe) || "..".equals(safe)) {
            return "screenshot.png";
        }
        return safe;
    }

    private static String deduplicateEntryName(Set<String> usedNames, String candidate) {
        if (usedNames.add(candidate)) {
            return candidate;
        }
        int dot = candidate.lastIndexOf('.');
        int slash = candidate.lastIndexOf('/');
        String base = dot > slash ? candidate.substring(0, dot) : candidate;
        String ext = dot > slash ? candidate.substring(dot) : "";
        int counter = 2;
        String next;
        do {
            next = base + " (" + counter + ")" + ext;
            counter++;
        } while (!usedNames.add(next));
        return next;
    }

    private static String buildZipFilename(Trade trade, ScreenshotCategory category) {
        String instrumentSlug = trade.getInstrument()
                .trim()
                .replaceAll("[^a-zA-Z0-9_-]+", "-")
                .replaceAll("^-+|-+$", "")
                .toLowerCase(Locale.ROOT);
        if (instrumentSlug.isEmpty()) {
            instrumentSlug = "trade";
        }
        String categorySlug = category.name().toLowerCase(Locale.ROOT);
        return "trade-" + trade.getTradeNumber() + "-" + instrumentSlug + "-" + categorySlug + "-screenshots.zip";
    }

    public record ScreenshotContentResult(String filename, String contentType, byte[] content) {
    }

    public record ZipDownloadResult(String filename, byte[] content) {
    }
}
