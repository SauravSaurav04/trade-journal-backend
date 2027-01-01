package com.selfedge.storage;

import com.selfedge.exception.InvalidRequestParameterException;
import com.selfedge.exception.PayloadTooLargeException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Iterator;
import java.util.Locale;
import java.util.Set;

@Component
public class ScreenshotFileValidator {

    public static final long DEFAULT_MAX_FILE_SIZE_BYTES = 10L * 1024L * 1024L;
    private static final int MAX_IMAGE_DIMENSION = 20_000;
    private static final int MAX_FILENAME_LENGTH = 255;

    private static final byte[] PNG_SIGNATURE = {
            (byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A
    };

    private static final Set<String> ALLOWED_EXTENSIONS = Set.of("png", "jpg", "jpeg");
    private static final Set<String> ALLOWED_DECLARED_CONTENT_TYPES = Set.of(
            "image/png",
            "image/jpeg",
            "image/jpg"
    );

    private final long maxFileSizeBytes;

    public ScreenshotFileValidator(
            @Value("${app.storage.screenshots.max-file-size-bytes:10485760}") long maxFileSizeBytes
    ) {
        if (maxFileSizeBytes <= 0 || maxFileSizeBytes > DEFAULT_MAX_FILE_SIZE_BYTES) {
            this.maxFileSizeBytes = DEFAULT_MAX_FILE_SIZE_BYTES;
        } else {
            this.maxFileSizeBytes = maxFileSizeBytes;
        }
    }

    public ValidatedScreenshot validate(MultipartFile file) {
        if (file == null || file.isEmpty() || file.getSize() <= 0) {
            throw new InvalidRequestParameterException("Screenshot file must not be empty.");
        }
        if (file.getSize() > maxFileSizeBytes) {
            throw new PayloadTooLargeException(
                    "Screenshot exceeds the maximum allowed size of 10 MB."
            );
        }

        String rawName = file.getOriginalFilename();
        String sanitizedFilename = sanitizeOriginalFilename(rawName);
        String extension = extractExtension(sanitizedFilename);
        if (extension != null && !ALLOWED_EXTENSIONS.contains(extension)) {
            throw new InvalidRequestParameterException(
                    "Unsupported file format '." + extension + "'. Allowed formats: PNG, JPG, JPEG."
            );
        }

        String declaredContentType = normalizeDeclaredContentType(file.getContentType());
        if (declaredContentType != null && !ALLOWED_DECLARED_CONTENT_TYPES.contains(declaredContentType)) {
            throw new InvalidRequestParameterException(
                    "Unsupported image MIME type '" + declaredContentType + "'. Allowed formats: PNG, JPG, JPEG."
            );
        }

        byte[] content;
        try {
            content = file.getBytes();
        } catch (IOException ex) {
            throw new InvalidRequestParameterException("Unable to read uploaded screenshot file.");
        }

        if (content.length == 0) {
            throw new InvalidRequestParameterException("Screenshot file must not be empty.");
        }
        if (content.length > maxFileSizeBytes) {
            throw new PayloadTooLargeException(
                    "Screenshot exceeds the maximum allowed size of 10 MB."
            );
        }

        DetectedFormat detected = detectFormatFromMagicBytes(content);
        if (detected == null) {
            throw new InvalidRequestParameterException(
                    "Invalid image file content. Only valid PNG, JPG, and JPEG images are allowed."
            );
        }

        if (extension != null && !extensionMatches(extension, detected)) {
            throw new InvalidRequestParameterException(
                    "File extension '." + extension + "' does not match the actual image format."
            );
        }

        if (declaredContentType != null) {
            String normalizedDeclared = "image/jpg".equals(declaredContentType) ? "image/jpeg" : declaredContentType;
            if (!normalizedDeclared.equals(detected.contentType())) {
                throw new InvalidRequestParameterException(
                        "Declared content type '" + declaredContentType + "' does not match the actual image format."
                );
            }
        }

        ImageDimensions dimensions = readImageDimensions(content, detected);
        String finalFilename = ensureExtension(sanitizedFilename, detected.canonicalExtension());

        return new ValidatedScreenshot(
                content,
                finalFilename,
                detected.contentType(),
                detected.canonicalExtension(),
                content.length,
                dimensions.width(),
                dimensions.height()
        );
    }

    static String sanitizeOriginalFilename(String rawName) {
        if (rawName == null || rawName.isBlank()) {
            return "screenshot";
        }
        // Strip any directory traversal or platform path prefixes.
        String base = rawName.replace('\\', '/');
        int lastSlash = base.lastIndexOf('/');
        if (lastSlash >= 0) {
            base = base.substring(lastSlash + 1);
        }
        // Remove control characters, quotes, and path-unsafe characters.
        base = base.replaceAll("[\\p{Cntrl}\"<>|:*?]", "")
                .replaceAll("\\s+", " ")
                .trim();
        if (base.isEmpty() || ".".equals(base) || "..".equals(base)) {
            return "screenshot";
        }
        if (base.length() > MAX_FILENAME_LENGTH) {
            String ext = extractExtension(base);
            if (ext != null && ext.length() + 1 < MAX_FILENAME_LENGTH) {
                int maxStem = MAX_FILENAME_LENGTH - ext.length() - 1;
                base = base.substring(0, maxStem) + "." + ext;
            } else {
                base = base.substring(0, MAX_FILENAME_LENGTH);
            }
        }
        return base;
    }

    private static String ensureExtension(String filename, String canonicalExt) {
        String ext = extractExtension(filename);
        if (ext != null) {
            return filename;
        }
        String suffix = "." + canonicalExt;
        if (filename.length() + suffix.length() > MAX_FILENAME_LENGTH) {
            return filename.substring(0, MAX_FILENAME_LENGTH - suffix.length()) + suffix;
        }
        return filename + suffix;
    }

    private static String extractExtension(String filename) {
        int dot = filename.lastIndexOf('.');
        if (dot <= 0 || dot == filename.length() - 1) {
            return null;
        }
        return filename.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    private static String normalizeDeclaredContentType(String rawContentType) {
        if (rawContentType == null || rawContentType.isBlank()) {
            return null;
        }
        String base = rawContentType.split(";")[0].trim().toLowerCase(Locale.ROOT);
        if (base.isEmpty() || "application/octet-stream".equals(base)) {
            return null;
        }
        return base;
    }

    private static DetectedFormat detectFormatFromMagicBytes(byte[] bytes) {
        if (bytes.length >= PNG_SIGNATURE.length) {
            boolean isPng = true;
            for (int i = 0; i < PNG_SIGNATURE.length; i++) {
                if (bytes[i] != PNG_SIGNATURE[i]) {
                    isPng = false;
                    break;
                }
            }
            if (isPng) {
                return DetectedFormat.PNG;
            }
        }
        if (bytes.length >= 3
                && (bytes[0] & 0xFF) == 0xFF
                && (bytes[1] & 0xFF) == 0xD8
                && (bytes[2] & 0xFF) == 0xFF) {
            return DetectedFormat.JPEG;
        }
        return null;
    }

    private static boolean extensionMatches(String extension, DetectedFormat detected) {
        return switch (detected) {
            case PNG -> "png".equals(extension);
            case JPEG -> "jpg".equals(extension) || "jpeg".equals(extension);
        };
    }

    private static ImageDimensions readImageDimensions(byte[] content, DetectedFormat expected) {
        try (ImageInputStream iis = ImageIO.createImageInputStream(new ByteArrayInputStream(content))) {
            if (iis == null) {
                throw new InvalidRequestParameterException("Unable to decode image file.");
            }
            Iterator<ImageReader> readers = ImageIO.getImageReaders(iis);
            if (!readers.hasNext()) {
                throw new InvalidRequestParameterException(
                        "Invalid or corrupted image file. Only valid PNG, JPG, and JPEG images are allowed."
                );
            }
            ImageReader reader = readers.next();
            try {
                String formatName = reader.getFormatName();
                String normalizedFormat = formatName != null ? formatName.toLowerCase(Locale.ROOT) : "";
                if (expected == DetectedFormat.PNG && !"png".equals(normalizedFormat)) {
                    throw new InvalidRequestParameterException("Invalid PNG image structure.");
                }
                if (expected == DetectedFormat.JPEG
                        && !"jpeg".equals(normalizedFormat)
                        && !"jpg".equals(normalizedFormat)) {
                    throw new InvalidRequestParameterException("Invalid JPEG image structure.");
                }
                reader.setInput(iis, true, true);
                int width = reader.getWidth(0);
                int height = reader.getHeight(0);
                if (width <= 0 || height <= 0) {
                    throw new InvalidRequestParameterException("Image dimensions must be positive.");
                }
                if (width > MAX_IMAGE_DIMENSION || height > MAX_IMAGE_DIMENSION) {
                    throw new InvalidRequestParameterException(
                            "Image dimensions exceed the maximum allowed size (" + MAX_IMAGE_DIMENSION + "x" + MAX_IMAGE_DIMENSION + ")."
                    );
                }
                return new ImageDimensions(width, height);
            } finally {
                reader.dispose();
            }
        } catch (InvalidRequestParameterException ex) {
            throw ex;
        } catch (IOException | RuntimeException ex) {
            throw new InvalidRequestParameterException(
                    "Invalid or corrupted image file. Only valid PNG, JPG, and JPEG images are allowed."
            );
        }
    }

    private enum DetectedFormat {
        PNG("image/png", "png"),
        JPEG("image/jpeg", "jpg");

        private final String contentType;
        private final String canonicalExtension;

        DetectedFormat(String contentType, String canonicalExtension) {
            this.contentType = contentType;
            this.canonicalExtension = canonicalExtension;
        }

        String contentType() {
            return contentType;
        }

        String canonicalExtension() {
            return canonicalExtension;
        }
    }

    private record ImageDimensions(int width, int height) {
    }

    public record ValidatedScreenshot(
            byte[] content,
            String originalFilename,
            String contentType,
            String extension,
            long fileSize,
            int width,
            int height
    ) {
    }
}
