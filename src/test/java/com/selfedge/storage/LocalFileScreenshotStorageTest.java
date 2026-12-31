package com.selfedge.storage;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LocalFileScreenshotStorageTest {

    @TempDir
    Path tempDir;

    @Test
    void storesReadsAndDeletesFilesSafely() throws Exception {
        LocalFileScreenshotStorage storage = new LocalFileScreenshotStorage(tempDir.toString());
        String key = "user-1/trade-1/entry/5m/test-image.png";
        byte[] payload = "fake-png-bytes".getBytes(StandardCharsets.UTF_8);

        storage.store(key, payload, "image/png");
        assertTrue(storage.exists(key));

        try (var stream = storage.openStream(key)) {
            assertEquals("fake-png-bytes", new String(stream.readAllBytes(), StandardCharsets.UTF_8));
        }

        storage.delete(key);
        assertFalse(storage.exists(key));
        // Deleting missing file is idempotent
        storage.delete(key);
    }

    @Test
    void rejectsPathTraversalAndUnsafeStorageKeys() {
        LocalFileScreenshotStorage storage = new LocalFileScreenshotStorage(tempDir.toString());
        byte[] payload = "data".getBytes(StandardCharsets.UTF_8);

        assertThrows(IllegalArgumentException.class, () -> storage.store("../escape.png", payload, "image/png"));
        assertThrows(IllegalArgumentException.class, () -> storage.store("/absolute/path.png", payload, "image/png"));
        assertThrows(IllegalArgumentException.class, () -> storage.store("a\\b\\c.png", payload, "image/png"));
        assertThrows(IllegalArgumentException.class, () -> storage.store("a/../../escape.png", payload, "image/png"));
        assertThrows(IllegalArgumentException.class, () -> storage.openStream("../secret.txt"));
        assertThrows(IllegalArgumentException.class, () -> storage.delete("../secret.txt"));
        assertThrows(IllegalArgumentException.class, () -> storage.exists("a/b\0.png"));
    }
}
