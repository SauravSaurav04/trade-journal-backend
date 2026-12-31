package com.selfedge.storage;

import java.io.InputStream;

/**
 * Storage contract for trade screenshot binary objects.
 *
 * <p>Development uses {@link LocalFileScreenshotStorage}; production can plug in a
 * Supabase Storage implementation behind the same interface without changing
 * screenshot domain or controller logic.
 */
public interface ScreenshotStorage {

    void store(String storageKey, byte[] content, String contentType);

    InputStream openStream(String storageKey);

    void delete(String storageKey);

    boolean exists(String storageKey);
}
