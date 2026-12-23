package com.gtnhflow.api.publicapi.service;

/**
 * Localization contract implemented by {@code platform-runtime}.
 */
public interface I18nService {

    String activeLocale();

    String translate(String key, Object... args);

    boolean hasKey(String key);
}
