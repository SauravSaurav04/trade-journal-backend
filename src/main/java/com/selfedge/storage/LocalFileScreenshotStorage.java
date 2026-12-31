package com.selfedge.storage;

import com.selfedge.exception.ResourceNotFoundException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.regex.Pattern;

@Component
@ConditionalOnProperty(name = "app.storage.screenshots.provider", havingValue = "local", matchIfMissing = true)
public class LocalFileScreenshotStorage implements ScreenshotStorage {

    private static final Logger log = LoggerFactory.getLogger(LocalFileScreenshotStorage.class);
    private static final Pattern SAFE_STORAGE_KEY = Pattern.compile("^[a-zA-Z0-9][a-zA-Z0-9/_.-]{0,510}$");

    private final Path rootDirectory;

    public LocalFileScreenshotStorage(
            @Value("${app.storage.screenshots.local-dir:./data/screenshots}") String localDir
    ) {
        if (localDir == null || localDir.isBlank()) {
            throw new IllegalStateException("app.storage.screenshots.local-dir must not be blank.");
        }
        this.rootDirectory = Path.of(localDir).toAbsolutePath().normalize();
        try {
            Files.createDirectories(this.rootDirectory);
        } catch (IOException ex) {
            throw new IllegalStateException(
                    "Unable to initialize screenshot storage directory: " + this.rootDirectory,
                    ex
            );
        }
    }

    @Override
    public void store(String storageKey, byte[] content, String contentType) {
        if (content == null || content.length == 0) {
            throw new IllegalArgumentException("Screenshot content must not be empty.");
        }
        Path target = resolveSafePath(storageKey);
        Path parent = target.getParent();
        if (parent == null) {
            throw new IllegalArgumentException("Invalid screenshot storage path.");
        }

        Path tempFile = null;
        try {
            Files.createDirectories(parent);
            tempFile = Files.createTempFile(parent, ".upload-", ".tmp");
            Files.write(tempFile, content);
            try {
                Files.move(tempFile, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException ex) {
                Files.move(tempFile, target, StandardCopyOption.REPLACE_EXISTING);
            }
            tempFile = null;
        } catch (IOException ex) {
            throw new ScreenshotStorageException("Failed to save screenshot file.", ex);
        } finally {
            if (tempFile != null) {
                try {
                    Files.deleteIfExists(tempFile);
                } catch (IOException cleanupEx) {
                    log.warn("Failed to delete temporary upload file {}", tempFile, cleanupEx);
                }
            }
        }
    }

    @Override
    public InputStream openStream(String storageKey) {
        Path target = resolveSafePath(storageKey);
        if (!Files.isRegularFile(target)) {
            throw new ResourceNotFoundException("Screenshot file was not found.");
        }
        try {
            return Files.newInputStream(target);
        } catch (IOException ex) {
            throw new ScreenshotStorageException("Failed to read screenshot file.", ex);
        }
    }

    @Override
    public void delete(String storageKey) {
        Path target = resolveSafePath(storageKey);
        try {
            Files.deleteIfExists(target);
        } catch (IOException ex) {
            log.warn("Failed to delete screenshot file for key {}", storageKey, ex);
        }
    }

    @Override
    public boolean exists(String storageKey) {
        Path target = resolveSafePath(storageKey);
        return Files.isRegularFile(target);
    }

    public Path getRootDirectory() {
        return rootDirectory;
    }

    private Path resolveSafePath(String storageKey) {
        if (storageKey == null || storageKey.isBlank()) {
            throw new IllegalArgumentException("Storage key must not be blank.");
        }
        if (storageKey.startsWith("/")
                || storageKey.contains("\\")
                || storageKey.contains("..")
                || storageKey.indexOf('\0') >= 0
                || !SAFE_STORAGE_KEY.matcher(storageKey).matches()) {
            throw new IllegalArgumentException("Unsafe screenshot storage key rejected.");
        }
        Path resolved = rootDirectory.resolve(storageKey).normalize();
        if (!resolved.startsWith(rootDirectory) || resolved.equals(rootDirectory)) {
            throw new IllegalArgumentException("Screenshot storage path escapes configured root directory.");
        }
        return resolved;
    }
}
