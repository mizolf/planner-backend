package com.mcesnik.planner_backend.DTO;

import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

class UpdateNameDTOTest {
    private static ValidatorFactory factory;
    private static Validator validator;

    @BeforeAll
    static void createValidator() {
        factory = Validation.buildDefaultValidatorFactory();
        validator = factory.getValidator();
    }

    @AfterAll
    static void closeFactory() {
        factory.close();
    }

    @Test
    void stripsSurroundingWhitespace() {
        UpdateNameDTO dto = withName("  Ana Kovač ");

        assertEquals("Ana Kovač", dto.getFullName());
        assertEquals(0, validator.validate(dto).size());
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "   ", " A "})
    void rejectsMissingAndTooShortNames(String fullName) {
        assertFalse(validator.validate(withName(fullName)).isEmpty());
    }

    @Test
    void acceptsNameAtTheMaximumLength() {
        assertEquals(0, validator.validate(withName("a".repeat(100))).size());
    }

    @Test
    void rejectsNameOverTheMaximumLength() {
        assertEquals(1, validator.validate(withName("a".repeat(101))).size());
    }

    private static UpdateNameDTO withName(String fullName) {
        UpdateNameDTO dto = new UpdateNameDTO();
        dto.setFullName(fullName);
        return dto;
    }
}
