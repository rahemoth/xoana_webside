package com.xoana.model;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

import java.util.List;

@Converter
public class OrderSelectionsConverter implements AttributeConverter<List<ProductOptions.Selection>, String> {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Override
    public String convertToDatabaseColumn(List<ProductOptions.Selection> selections) {
        if (selections == null || selections.isEmpty()) return null;
        try {
            return MAPPER.writeValueAsString(selections);
        } catch (JsonProcessingException exception) {
            throw new IllegalArgumentException("Unable to write order item selections", exception);
        }
    }

    @Override
    public List<ProductOptions.Selection> convertToEntityAttribute(String value) {
        if (value == null) return List.of();
        try {
            return MAPPER.readValue(value, new TypeReference<List<ProductOptions.Selection>>() {});
        } catch (JsonProcessingException exception) {
            throw new IllegalArgumentException("Unable to read order item selections", exception);
        }
    }
}
