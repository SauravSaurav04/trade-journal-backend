package com.selfedge.exception;

import com.selfedge.dto.common.ApiError;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.context.request.async.AsyncRequestNotUsableException;

import java.io.IOException;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GlobalExceptionHandlerTest {

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();

    @Test
    void handlesAsyncRequestNotUsableExceptionWithoutWritingResponse() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/trades/1/screenshots/2/content");
        AsyncRequestNotUsableException ex = new AsyncRequestNotUsableException("Client aborted");

        assertDoesNotThrow(() -> handler.handleAsyncRequestNotUsable(ex, request));
    }

    @Test
    void detectsClientDisconnectCausesAccurately() {
        assertTrue(GlobalExceptionHandler.isClientDisconnect(new AsyncRequestNotUsableException("aborted")));
        assertTrue(GlobalExceptionHandler.isClientDisconnect(new IOException("Broken pipe")));
        assertTrue(GlobalExceptionHandler.isClientDisconnect(new IOException("Connection reset by peer")));
        assertTrue(GlobalExceptionHandler.isClientDisconnect(
                new RuntimeException("wrapper", new IOException(
                        "An established connection was aborted by the software in your host machine"
                ))
        ));
        assertFalse(GlobalExceptionHandler.isClientDisconnect(new IllegalStateException("Real server bug")));
    }

    @Test
    void suppressesJsonBodyForClientDisconnectOrCommittedImageResponse() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/trades/1/screenshots/2/content");
        MockHttpServletResponse imageResponse = new MockHttpServletResponse();
        imageResponse.setContentType("image/png");
        imageResponse.setCommitted(true);

        ResponseEntity<ApiError> disconnectResult = handler.handleUnexpectedException(
                new RuntimeException("wrapper", new IOException("Broken pipe")),
                request,
                imageResponse
        );
        assertNull(disconnectResult);
        assertEquals(0, imageResponse.getContentAsByteArray().length);

        ResponseEntity<ApiError> committedServerErrorResult = handler.handleUnexpectedException(
                new IllegalStateException("Unexpected error after commit"),
                request,
                imageResponse
        );
        assertNull(committedServerErrorResult);
        assertEquals(0, imageResponse.getContentAsByteArray().length);
    }

    @Test
    void preservesStandard500ApiErrorForUncommittedServerExceptions() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/trades/1/screenshots");
        MockHttpServletResponse response = new MockHttpServletResponse();

        ResponseEntity<ApiError> result = handler.handleUnexpectedException(
                new IllegalStateException("Database exploded"),
                request,
                response
        );

        assertNotNull(result);
        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, result.getStatusCode());
        assertNotNull(result.getBody());
        assertEquals(500, result.getBody().status());
        assertEquals("An unexpected error occurred.", result.getBody().message());
    }
}
