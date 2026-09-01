package com.mcesnik.planner_backend.service.ai;

import java.util.Locale;

public enum ItineraryLanguage {
    EN("English"),
    HR("Croatian");

    private final String promptName;

    ItineraryLanguage(String promptName) {
        this.promptName = promptName;
    }

    public String getPromptName() {
        return promptName;
    }

    // Compare only the language part: "hr-HR" and "hr" both resolve to HR.
    // Anything unsupported falls back to English.
    public static ItineraryLanguage fromLocale(Locale locale) {
        if (locale != null && "hr".equals(locale.getLanguage())) {
            return HR;
        }
        return EN;
    }
}
