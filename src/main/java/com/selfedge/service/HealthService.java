package com.selfedge.service;

import com.selfedge.dto.HealthResponse;
import org.springframework.stereotype.Service;

@Service
public class HealthService {

    private static final String STATUS_UP = "UP";

    public HealthResponse getApplicationHealth() {
        return new HealthResponse(STATUS_UP);
    }
}
