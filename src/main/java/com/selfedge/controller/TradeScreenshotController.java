package com.selfedge.controller;

import com.selfedge.dto.trade.TradeScreenshotListResponse;
import com.selfedge.entity.ScreenshotCategory;
import com.selfedge.entity.ScreenshotTimeframe;
import com.selfedge.security.AuthenticatedUser;
import com.selfedge.service.TradeScreenshotService;
import com.selfedge.service.TradeScreenshotService.ScreenshotContentResult;
import com.selfedge.service.TradeScreenshotService.ZipDownloadResult;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/trades/{tradeId}/screenshots")
public class TradeScreenshotController {

    private static final MediaType APPLICATION_ZIP = MediaType.parseMediaType("application/zip");

    private final TradeScreenshotService screenshotService;

    public TradeScreenshotController(TradeScreenshotService screenshotService) {
        this.screenshotService = screenshotService;
    }

    @GetMapping
    public ResponseEntity<TradeScreenshotListResponse> listScreenshots(
            @AuthenticationPrincipal AuthenticatedUser principal,
            @PathVariable UUID tradeId,
            @RequestParam(required = false) String category,
            @RequestParam(required = false) String timeframe
    ) {
        ScreenshotCategory parsedCategory = category != null && !category.isBlank()
                ? parseCategory(category)
                : null;
        ScreenshotTimeframe parsedTimeframe = timeframe != null && !timeframe.isBlank()
                ? parseTimeframe(timeframe)
                : null;

        return ResponseEntity.ok(screenshotService.listScreenshots(
                principal.userId(),
                tradeId,
                parsedCategory,
                parsedTimeframe
        ));
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<TradeScreenshotListResponse> uploadScreenshots(
            @AuthenticationPrincipal AuthenticatedUser principal,
            @PathVariable UUID tradeId,
            @RequestParam String category,
            @RequestParam String timeframe,
            @RequestParam("files") List<MultipartFile> files
    ) {
        ScreenshotCategory parsedCategory = parseCategory(category);
        ScreenshotTimeframe parsedTimeframe = parseTimeframe(timeframe);

        TradeScreenshotListResponse response = screenshotService.uploadScreenshots(
                principal.userId(),
                tradeId,
                parsedCategory,
                parsedTimeframe,
                files
        );
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    @GetMapping("/{screenshotId}/content")
    public ResponseEntity<byte[]> getScreenshotContent(
            @AuthenticationPrincipal AuthenticatedUser principal,
            @PathVariable UUID tradeId,
            @PathVariable UUID screenshotId,
            @RequestParam(defaultValue = "false") boolean download
    ) {
        ScreenshotContentResult result = screenshotService.getScreenshotContent(
                principal.userId(),
                tradeId,
                screenshotId
        );

        ContentDisposition disposition = (download ? ContentDisposition.attachment() : ContentDisposition.inline())
                .filename(result.filename(), StandardCharsets.UTF_8)
                .build();

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.parseMediaType(result.contentType()));
        headers.setContentLength(result.content().length);
        headers.setContentDisposition(disposition);
        headers.setCacheControl(CacheControl.noStore());
        headers.set("X-Content-Type-Options", "nosniff");

        return ResponseEntity.ok()
                .headers(headers)
                .body(result.content());
    }

    @DeleteMapping("/{screenshotId}")
    public ResponseEntity<Void> deleteScreenshot(
            @AuthenticationPrincipal AuthenticatedUser principal,
            @PathVariable UUID tradeId,
            @PathVariable UUID screenshotId
    ) {
        screenshotService.deleteScreenshot(principal.userId(), tradeId, screenshotId);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/download")
    public ResponseEntity<byte[]> downloadSectionScreenshots(
            @AuthenticationPrincipal AuthenticatedUser principal,
            @PathVariable UUID tradeId,
            @RequestParam String category
    ) {
        ScreenshotCategory parsedCategory = parseCategory(category);
        ZipDownloadResult result = screenshotService.downloadSectionZip(
                principal.userId(),
                tradeId,
                parsedCategory
        );

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(APPLICATION_ZIP);
        headers.setContentLength(result.content().length);
        headers.setContentDisposition(ContentDisposition.attachment().filename(result.filename()).build());
        headers.setCacheControl(CacheControl.noStore());
        headers.set("X-Content-Type-Options", "nosniff");

        return ResponseEntity.ok()
                .headers(headers)
                .body(result.content());
    }

    private static ScreenshotCategory parseCategory(String raw) {
        try {
            return ScreenshotCategory.fromValue(raw);
        } catch (IllegalArgumentException ex) {
            throw new com.selfedge.exception.InvalidRequestParameterException(ex.getMessage());
        }
    }

    private static ScreenshotTimeframe parseTimeframe(String raw) {
        try {
            return ScreenshotTimeframe.fromLabel(raw);
        } catch (IllegalArgumentException ex) {
            throw new com.selfedge.exception.InvalidRequestParameterException(ex.getMessage());
        }
    }
}
