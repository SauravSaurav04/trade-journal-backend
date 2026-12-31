package com.selfedge.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(
        name = "trade_screenshots",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_trade_screenshots_storage_path",
                columnNames = {"storage_path"}
        )
)
public class TradeScreenshot {

    private static final long MAX_FILE_SIZE_BYTES = 10L * 1024L * 1024L;
    private static final int MAX_FILENAME_LENGTH = 255;
    private static final int MAX_STORAGE_PATH_LENGTH = 512;

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false, updatable = false)
    private User user;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "trade_id", nullable = false, updatable = false)
    private Trade trade;

    @Enumerated(EnumType.STRING)
    @Column(name = "category", nullable = false, updatable = false, length = 16)
    private ScreenshotCategory category;

    @Convert(converter = ScreenshotTimeframeConverter.class)
    @Column(name = "timeframe", nullable = false, updatable = false, length = 8)
    private ScreenshotTimeframe timeframe;

    @Column(name = "storage_path", nullable = false, updatable = false, length = 512)
    private String storagePath;

    @Column(name = "original_filename", nullable = false, length = 255)
    private String originalFilename;

    @Column(name = "content_type", nullable = false, updatable = false, length = 32)
    private String contentType;

    @Column(name = "file_size", nullable = false, updatable = false)
    private Long fileSize;

    @Column(name = "image_width")
    private Integer imageWidth;

    @Column(name = "image_height")
    private Integer imageHeight;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected TradeScreenshot() {
    }

    public TradeScreenshot(
            User user,
            Trade trade,
            ScreenshotCategory category,
            ScreenshotTimeframe timeframe,
            String storagePath,
            String originalFilename,
            String contentType,
            long fileSize,
            Integer imageWidth,
            Integer imageHeight
    ) {
        if (user == null) {
            throw new IllegalArgumentException("user must not be null.");
        }
        if (trade == null) {
            throw new IllegalArgumentException("trade must not be null.");
        }
        if (category == null) {
            throw new IllegalArgumentException("category must not be null.");
        }
        if (timeframe == null) {
            throw new IllegalArgumentException("timeframe must not be null.");
        }
        if (storagePath == null || storagePath.isBlank() || storagePath.length() > MAX_STORAGE_PATH_LENGTH) {
            throw new IllegalArgumentException("storagePath is invalid.");
        }
        if (originalFilename == null || originalFilename.isBlank() || originalFilename.length() > MAX_FILENAME_LENGTH) {
            throw new IllegalArgumentException("originalFilename is invalid.");
        }
        if (!"image/png".equals(contentType) && !"image/jpeg".equals(contentType)) {
            throw new IllegalArgumentException("Unsupported screenshot content type.");
        }
        if (fileSize <= 0 || fileSize > MAX_FILE_SIZE_BYTES) {
            throw new IllegalArgumentException("fileSize must be between 1 byte and 10 MB.");
        }
        if (imageWidth != null && imageWidth <= 0) {
            throw new IllegalArgumentException("imageWidth must be positive.");
        }
        if (imageHeight != null && imageHeight <= 0) {
            throw new IllegalArgumentException("imageHeight must be positive.");
        }

        this.user = user;
        this.trade = trade;
        this.category = category;
        this.timeframe = timeframe;
        this.storagePath = storagePath;
        this.originalFilename = originalFilename;
        this.contentType = contentType;
        this.fileSize = fileSize;
        this.imageWidth = imageWidth;
        this.imageHeight = imageHeight;
    }

    @PrePersist
    void onCreate() {
        this.createdAt = Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public User getUser() {
        return user;
    }

    public Trade getTrade() {
        return trade;
    }

    public ScreenshotCategory getCategory() {
        return category;
    }

    public ScreenshotTimeframe getTimeframe() {
        return timeframe;
    }

    public String getStoragePath() {
        return storagePath;
    }

    public String getOriginalFilename() {
        return originalFilename;
    }

    public String getContentType() {
        return contentType;
    }

    public Long getFileSize() {
        return fileSize;
    }

    public Integer getImageWidth() {
        return imageWidth;
    }

    public Integer getImageHeight() {
        return imageHeight;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
