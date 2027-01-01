package com.selfedge.entity;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

@Converter
public class ScreenshotTimeframeConverter implements AttributeConverter<ScreenshotTimeframe, String> {

    @Override
    public String convertToDatabaseColumn(ScreenshotTimeframe attribute) {
        return attribute != null ? attribute.getLabel() : null;
    }

    @Override
    public ScreenshotTimeframe convertToEntityAttribute(String dbData) {
        return dbData != null ? ScreenshotTimeframe.fromLabel(dbData) : null;
    }
}
