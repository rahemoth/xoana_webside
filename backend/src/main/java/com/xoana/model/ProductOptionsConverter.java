package com.xoana.model;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

@Converter
public class ProductOptionsConverter implements AttributeConverter<ProductOptions, String> {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Override
    public String convertToDatabaseColumn(ProductOptions options) {
        if (options == null || options.equals(ProductOptions.EMPTY)) return null;
        try {
            return MAPPER.writeValueAsString(options);
        } catch (JsonProcessingException exception) {
            throw new IllegalArgumentException("Unable to write product options", exception);
        }
    }

    @Override
    public ProductOptions convertToEntityAttribute(String value) {
        if (value == null) return ProductOptions.EMPTY;
        try {
            return MAPPER.readValue(value, ProductOptions.class);
        } catch (JsonProcessingException exception) {
            throw new IllegalArgumentException("Unable to read product options", exception);
        }
    }
}
