package com.gtnhflow.api.publicapi.task;

import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsReporter;
import com.gtnhflow.api.publicapi.perception.WorldPerception;
import com.gtnhflow.api.publicapi.service.ConfigService;
import com.gtnhflow.api.publicapi.service.I18nService;
import com.gtnhflow.api.publicapi.ui.UiKit;
import com.gtnhflow.api.publicapi.ui.UiSlotRegistry;

/**
 * Public capability bundle injected into a {@link FlowPlugin} on activation.
 *
 * <p>Strictly exposes public contracts only; restricted execution/probe/hook ports are never
 * reachable through this interface (ARCHITECTURE_RULES.md §2.1 & §5.1). The host must revoke
 * registration-bound capabilities on unload or failed activation, including retained references.
 */
public interface FlowPluginContext {

    TaskKernel taskKernel();

    /** Builds transferable steps for this registration, without a dispatch or permission port. */
    WithdrawalService withdrawals();

    /** Client-thread queries only. The returned object must not implement lifecycle or probe ports. */
    WorldPerception worldPerception();

    /** Event submission only. The returned object must not expose archive or budget operations. */
    DiagnosticsReporter diagnosticsSink();

    /** Only PLUGIN_PROFILE for this registration's plugin ID. Reject other scopes and namespaces. */
    ConfigService configService();

    I18nService i18nService();

    UiSlotRegistry uiSlotRegistry();

    UiKit uiKit();
}
