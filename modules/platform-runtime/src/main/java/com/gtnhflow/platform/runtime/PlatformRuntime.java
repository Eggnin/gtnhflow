package com.gtnhflow.platform.runtime;

import java.util.Objects;

import com.gtnhflow.api.internal.lifecycle.PluginLifecycleHost;
import com.gtnhflow.api.internal.motor.MotorService;
import com.gtnhflow.api.internal.permit.PermitIssuer;
import com.gtnhflow.api.internal.probe.ActiveProbePort;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsSink;
import com.gtnhflow.api.publicapi.perception.WorldPerception;
import com.gtnhflow.api.publicapi.service.ConfigService;
import com.gtnhflow.api.publicapi.service.I18nService;
import com.gtnhflow.api.publicapi.task.TaskKernel;
import com.gtnhflow.api.publicapi.ui.UiKit;
import com.gtnhflow.api.publicapi.ui.UiSlotRegistry;

/**
 * Pure constructor-injected assembly container for {@code platform-runtime} (zero static globals).
 *
 * <p>Instantiated exclusively by {@code app-bootstrap} (or unit tests) to wire the runtime kernel,
 * gate pipeline, session manager, permit issuer, plugin host, scoped config, i18n, and shortcuts.
 */
public final class PlatformRuntime {

    private final RuntimeClock clock;
    private final RuntimeIdGenerator idGenerator;
    private final RuntimeConfig runtimeConfig;
    private final ScopedConfigService configService;
    private final RuntimeI18nService i18nService;
    private final RuntimeShortcutRegistry shortcutRegistry;
    private final ResourceLockManager lockManager;
    private final UnresolvedRestrictionRegistry restrictionRegistry;
    private final ActionSupportPolicy actionSupportPolicy;
    private final SessionManager sessionManager;
    private final SessionStorageViews storageViews;
    private final RuntimePermitIssuer permitIssuer;
    private final GatePipeline gatePipeline;
    private final WorldPerception readOnlyPerception;
    private final RuntimeTaskKernel taskKernel;
    private final RuntimePluginHost pluginHost;

    public PlatformRuntime(
        RuntimeClock clock,
        RuntimeConfig runtimeConfig,
        WorldPerception worldPerception,
        MotorService motorService,
        ActiveProbePort activeProbePort,
        DiagnosticsSink diagnosticsSink,
        UiSlotRegistry uiSlotRegistry,
        UiKit uiKit,
        ScopedConfigService.PersistencePort configPersistencePort) {
        this.clock = Objects.requireNonNull(clock, "clock");
        this.runtimeConfig = Objects.requireNonNull(runtimeConfig, "runtimeConfig");
        Objects.requireNonNull(worldPerception, "worldPerception");
        Objects.requireNonNull(motorService, "motorService");
        Objects.requireNonNull(activeProbePort, "activeProbePort");
        Objects.requireNonNull(diagnosticsSink, "diagnosticsSink");
        Objects.requireNonNull(uiSlotRegistry, "uiSlotRegistry");
        Objects.requireNonNull(uiKit, "uiKit");

        this.readOnlyPerception = new PerceptionView(worldPerception, () -> true);
        this.idGenerator = new RuntimeIdGenerator();
        this.configService = new ScopedConfigService(configPersistencePort);
        this.i18nService = new RuntimeI18nService();
        this.shortcutRegistry = new RuntimeShortcutRegistry(configService);
        this.lockManager = new ResourceLockManager(idGenerator);
        this.restrictionRegistry = new UnresolvedRestrictionRegistry(lockManager);
        this.actionSupportPolicy = new ActionSupportPolicy();
        this.sessionManager = new SessionManager(clock, idGenerator, diagnosticsSink, activeProbePort);
        this.storageViews = new SessionStorageViews(sessionManager, clock, idGenerator, diagnosticsSink);
        this.permitIssuer = new RuntimePermitIssuer(clock, idGenerator, runtimeConfig, motorService, diagnosticsSink);
        this.gatePipeline = new GatePipeline(
            clock,
            idGenerator,
            runtimeConfig,
            worldPerception,
            motorService,
            activeProbePort,
            diagnosticsSink,
            lockManager,
            restrictionRegistry,
            actionSupportPolicy,
            permitIssuer);
        this.taskKernel = new RuntimeTaskKernel(
            clock,
            idGenerator,
            runtimeConfig,
            sessionManager,
            worldPerception,
            motorService,
            activeProbePort,
            diagnosticsSink,
            lockManager,
            restrictionRegistry,
            permitIssuer,
            gatePipeline);
        this.pluginHost = new RuntimePluginHost(
            clock,
            idGenerator,
            taskKernel,
            worldPerception,
            diagnosticsSink,
            configService,
            i18nService,
            uiSlotRegistry,
            uiKit,
            actionSupportPolicy);

        this.taskKernel.bindPluginLookup(pluginHost::isPluginRegistered);
        this.pluginHost.bindRevocationHook(taskKernel::onPluginUnregistered);
    }

    public RuntimeClock clock() {
        return clock;
    }

    public RuntimeConfig runtimeConfig() {
        return runtimeConfig;
    }

    /** For the host console. Plugins and callbacks must use their own revocable views. */
    public WorldPerception readOnlyPerception() {
        return readOnlyPerception;
    }

    public TaskKernel taskKernel() {
        return taskKernel;
    }

    public RuntimeTaskKernel runtimeTaskKernel() {
        return taskKernel;
    }

    public PermitIssuer permitIssuer() {
        return permitIssuer;
    }

    public RuntimePermitIssuer runtimePermitIssuer() {
        return permitIssuer;
    }

    public PluginLifecycleHost pluginLifecycleHost() {
        return pluginHost;
    }

    public RuntimePluginHost runtimePluginHost() {
        return pluginHost;
    }

    public SessionManager sessionManager() {
        return sessionManager;
    }

    public SessionStorageViews storageViews() {
        return storageViews;
    }

    public ConfigService configService() {
        return configService;
    }

    public ScopedConfigService scopedConfigService() {
        return configService;
    }

    public I18nService i18nService() {
        return i18nService;
    }

    public RuntimeI18nService runtimeI18nService() {
        return i18nService;
    }

    public RuntimeShortcutRegistry shortcutRegistry() {
        return shortcutRegistry;
    }

    public ResourceLockManager resourceLockManager() {
        return lockManager;
    }

    public UnresolvedRestrictionRegistry unresolvedRestrictionRegistry() {
        return restrictionRegistry;
    }

    public ActionSupportPolicy actionSupportPolicy() {
        return actionSupportPolicy;
    }

    public GatePipeline gatePipeline() {
        return gatePipeline;
    }

    public void onClientTick() {
        onClientTick(true);
    }

    /** Keep processing receipts and timeouts while the client UI inhibits automation. */
    public void onClientTick(boolean allowDispatch) {
        taskKernel.onClientTick(allowDispatch);
    }
}
