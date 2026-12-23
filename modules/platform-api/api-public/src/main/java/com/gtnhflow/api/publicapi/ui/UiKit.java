package com.gtnhflow.api.publicapi.ui;

import com.gtnhflow.api.publicapi.service.I18nService;

/**
 * Base UI kit contract exposing theme tokens and localization to slot views without leaking
 * Minecraft GUI or restricted runtime ports.
 */
public interface UiKit {

    UiThemeTokens themeTokens();

    I18nService i18n();
}
