package com.gtnhflow.api.publicapi.task;

import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsSink;
import com.gtnhflow.api.publicapi.perception.WorldPerception;
import com.gtnhflow.api.publicapi.service.ConfigService;
import com.gtnhflow.api.publicapi.service.I18nService;
import com.gtnhflow.api.publicapi.ui.UiKit;
import com.gtnhflow.api.publicapi.ui.UiSlotRegistry;

/**
 * Public capability bundle injected into a {@link FlowPlugin} on activation.
 *
 * <p>Strictly exposes public contracts only; restricted execution/probe/hook ports are never
 * reachable through this interface (ARCHITECTURE_RULES.md §2.1 & §5.1).
 */
public interface FlowPluginContext {

    TaskKernel taskKernel();

    WorldPerception worldPerception();

    DiagnosticsSink diagnosticsSink();

    ConfigService configService();

    I18nService i18nService();

    UiSlotRegistry uiSlotRegistry();

    UiKit uiKit();
}
