package com.gtnhflow.platform.perception;

import java.util.ArrayDeque;
import java.util.Collections;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.atomic.AtomicInteger;

import com.gtnhflow.api.internal.hook.TelemetryHookDecision;
import com.gtnhflow.api.internal.hook.TelemetryPacketHook;
import com.gtnhflow.api.internal.hook.TelemetryPacketPayload;
import com.gtnhflow.api.internal.permit.ActionPermit;
import com.gtnhflow.api.internal.probe.ActiveProbePort;
import com.gtnhflow.api.internal.probe.ProbeCompletionEvent;
import com.gtnhflow.api.internal.probe.ProbeCompletionListener;
import com.gtnhflow.api.internal.probe.ProbeCompletionState;
import com.gtnhflow.api.internal.probe.ProbeDispatchResult;
import com.gtnhflow.api.internal.probe.ProbeQuotaDecision;
import com.gtnhflow.api.publicapi.action.ActionKind;
import com.gtnhflow.api.publicapi.action.ActionOutcomeState;
import com.gtnhflow.api.publicapi.diagnostics.DiagCategory;
import com.gtnhflow.api.publicapi.diagnostics.DiagSeverity;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsEvent;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsSink;
import com.gtnhflow.api.publicapi.id.ActionId;
import com.gtnhflow.api.publicapi.id.DimensionId;
import com.gtnhflow.api.publicapi.id.SessionId;
import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.model.BlockPos3;
import com.gtnhflow.api.publicapi.model.SnapshotStamp;
import com.gtnhflow.api.publicapi.model.TelemetrySource;
import com.gtnhflow.api.publicapi.perception.TargetTelemetrySnapshot;

/**
 * Single-flight serial WAILA active probe controller and incoming telemetry packet verifier
 * implementing {@link ActiveProbePort} and {@link TelemetryPacketHook}
 * (specs/platform-perception.md §2, P02).
 *
 * <ul>
 *   <li>Passive-first: every verified WAILA reply is cached with zero extra packets.</li>
 *   <li>Single-flight serial: at most 1 active WAILA request in flight per connection, gated by
 *       global cooldown, per-target cooldown, sliding-window rate limit, and max distance.</li>
 *   <li>Crosshair reuse: targets currently under the player's crosshair reuse passive updates
 *       instead of dispatching redundant active packets.</li>
 *   <li>Session/dimension change discard window: lingering pre-transition packets are silently
 *       discarded and never pollute the new dimension's cache.</li>
 *   <li>Dual verification: incoming {@code WailaX/Y/Z} must be in a loaded chunk AND
 *       {@code WailaID} must match the live {@code TileEntity} registration type.</li>
 *   <li>HUD protection: suppresses WAILA HUD overwrite ONLY when the reply positively matches the
 *       in-flight active probe target AND that target is NOT under the player's current crosshair;
 *       otherwise preserves vanilla HUD behavior ({@link TelemetryHookDecision#PASS_THROUGH}).</li>
 * </ul>
 */
public final class WailaActiveProbeController implements ActiveProbePort, TelemetryPacketHook {

    public static final String WAILA_ADAPTER_ID = "waila";

    private final PerceptionConfig config;
    private final PerceptionClock clock;
    private final WorldProbeAccess worldAccess;
    private final EvidenceTierStore evidenceStore;
    private final DiagnosticsSink diagnosticsSink;

    private ProbeCompletionListener completionListener;
    private SessionId activeSessionId;
    private DimensionId activeDimensionId;

    private InFlightProbe inFlightProbe;
    private boolean uncertainSend;
    private boolean verifiedPassiveReply;
    private long discardWindowUntilMonotonicNanos;
    private long lastGlobalProbeMonotonicNanos = Long.MIN_VALUE;
    private final Map<BlockPos3, Long> lastTargetProbeNanos = new LinkedHashMap<BlockPos3, Long>();
    private final Deque<Long> recentProbeTimestamps = new ArrayDeque<Long>();
    private final Map<String, Long> consumedPermitTokens = new LinkedHashMap<String, Long>();
    private final Thread clientThread = Thread.currentThread();
    private final ArrayBlockingQueue<Incoming> inbox = new ArrayBlockingQueue<Incoming>(256);
    private final AtomicInteger dropped = new AtomicInteger();
    private volatile PacketContext published;
    private long eventSequence;

    public WailaActiveProbeController(
        PerceptionConfig config,
        PerceptionClock clock,
        WorldProbeAccess worldAccess,
        EvidenceTierStore evidenceStore,
        DiagnosticsSink diagnosticsSink) {
        this.config = Objects.requireNonNull(config, "config");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.worldAccess = Objects.requireNonNull(worldAccess, "worldAccess");
        this.evidenceStore = Objects.requireNonNull(evidenceStore, "evidenceStore");
        this.diagnosticsSink = diagnosticsSink;
    }

    @Override
    public void setCompletionListener(ProbeCompletionListener listener) {
        this.completionListener = listener;
    }

    @Override
    public ProbeQuotaDecision evaluateProbeQuota(TargetRef targetRef, long nowMonotonicNanos) {
        return evaluateProbeQuota(targetRef, nowMonotonicNanos, false);
    }

    private ProbeQuotaDecision evaluateProbeQuota(TargetRef targetRef, long nowMonotonicNanos, boolean dispatching) {
        Objects.requireNonNull(targetRef, "targetRef");

        if (Thread.currentThread() != clientThread) {
            throw new IllegalStateException("Probe quota requires the client thread");
        }
        if (!worldAccess.isAdapterAvailable(WAILA_ADAPTER_ID)) {
            String detail = worldAccess.adapterUnavailableReason(WAILA_ADAPTER_ID)
                .orElse("WAILA 适配器不可用");
            return new ProbeQuotaDecision(
                false,
                false,
                false,
                "PROBE_ADAPTER_UNAVAILABLE",
                detail,
                singletonMap("adapterId", WAILA_ADAPTER_ID));
        }

        if (activeSessionId == null || !activeSessionId.equals(targetRef.sessionId())
            || activeDimensionId == null || !activeDimensionId.equals(targetRef.dimensionId())) {
            return new ProbeQuotaDecision(
                false,
                true,
                false,
                "SESSION_STALE",
                "探测目标不属于当前会话或维度",
                Collections.<String, String>emptyMap());
        }

        BlockPos3 targetPos = targetRef.position();

        if (nowMonotonicNanos < discardWindowUntilMonotonicNanos) {
            long remainingMs = (discardWindowUntilMonotonicNanos - nowMonotonicNanos) / 1_000_000L;
            return new ProbeQuotaDecision(
                false,
                true,
                false,
                "PROBE_DISCARD_WINDOW",
                "切换会话后正在丢弃滞留回包，请稍候",
                singletonMap("remainingDiscardMs", String.valueOf(remainingMs)));
        }

        if (!worldAccess.isChunkLoaded(targetRef.dimensionId(), targetPos.x(), targetPos.z())) {
            return new ProbeQuotaDecision(
                false,
                true,
                false,
                "CHUNK_UNLOADED",
                "目标区块未加载，已拒绝主动探测",
                singletonMap("targetPos", targetPos.toString()));
        }

        // WAILA identifies a tile, never an individual sub-endpoint.
        if (targetRef.endpointId().isPresent() || !evidenceStore.isCurrent(targetRef)
            || !worldAccess.inspectBlock(activeDimensionId, targetPos).filter(PhysicalBlockInfo::hasTileEntity).isPresent()) {
            return new ProbeQuotaDecision(false, true, false, "PROBE_TARGET_UNVERIFIED",
                "无法确认探测目标的实例或端点", singletonMap("targetPos", targetPos.toString()));
        }

        // G04 can wait for passive evidence alongside a different active request. A dispatch
        // must never replace that request, even if the player moved the crosshair since G06.
        Optional<BlockPos3> crosshair = worldAccess.crosshairBlockPosition();
        if ((!dispatching || inFlightProbe == null) && crosshair.filter(targetPos::equals).isPresent()) {
            return new ProbeQuotaDecision(
                true,
                true,
                true,
                "PASSIVE_CROSSHAIR_REUSE",
                "目标位于准星下，复用 WAILA 被动刷新",
                singletonMap("targetPos", targetPos.toString()));
        }

        if (inFlightProbe != null) {
            Map<String, String> measured = new LinkedHashMap<String, String>();
            measured.put("inFlightActionId", inFlightProbe.probeActionId.value());
            measured.put("inFlightPos", inFlightProbe.targetRef.position().toString());
            return new ProbeQuotaDecision(false, true, false, "PROBE_IN_FLIGHT",
                "已有一个 WAILA 探测在等待回包", measured);
        }

        // A loaded sender does not prove the optional HUD hook was applied. Keep passive
        // collection available; only a verified inbound packet can unlock this session.
        if (!verifiedPassiveReply && !worldAccess.hasIndependentWailaReplyChannel()) {
            return new ProbeQuotaDecision(false, true, false, "WAILA_HOOK_UNVERIFIED",
                "本次会话尚未验证 WAILA 回包钩子，请先用准星查看可上报数据的方块",
                singletonMap("targetPos", targetPos.toString()));
        }

        Optional<BlockPos3> playerPosOpt = worldAccess.playerPosition();
        if (!playerPosOpt.isPresent()) {
            return new ProbeQuotaDecision(
                false,
                true,
                false,
                "PLAYER_POSITION_UNKNOWN",
                "无法获取玩家位置，不能核对探测距离",
                Collections.<String, String>emptyMap());
        }
        double distance = Math.sqrt((double) playerPosOpt.get().distanceSquaredTo(targetPos));
        if (distance > config.probeMaxDistanceBlocks()) {
            Map<String, String> measured = new LinkedHashMap<String, String>();
            measured.put("distanceBlocks", String.format(java.util.Locale.ROOT, "%.2f", distance));
            measured.put("maxDistanceBlocks", String.format(java.util.Locale.ROOT, "%.2f", config.probeMaxDistanceBlocks()));
            return new ProbeQuotaDecision(
                false,
                true,
                false,
                "PROBE_DISTANCE_EXCEEDED",
                "目标超出允许的探测距离",
                measured);
        }

        if (lastGlobalProbeMonotonicNanos != Long.MIN_VALUE
            && nowMonotonicNanos - lastGlobalProbeMonotonicNanos < config.globalProbeCooldownNanos()) {
            long remainingMs = (config.globalProbeCooldownNanos() - (nowMonotonicNanos - lastGlobalProbeMonotonicNanos))
                / 1_000_000L;
            return new ProbeQuotaDecision(
                false,
                true,
                false,
                "PROBE_LIMIT",
                "主动探测全局冷却尚未结束",
                singletonMap("remainingGlobalCooldownMs", String.valueOf(remainingMs)));
        }

        Long targetLast = lastTargetProbeNanos.get(targetPos);
        if (targetLast != null
            && nowMonotonicNanos - targetLast.longValue() < config.targetProbeCooldownNanos()) {
            long remainingMs = (config.targetProbeCooldownNanos() - (nowMonotonicNanos - targetLast.longValue()))
                / 1_000_000L;
            return new ProbeQuotaDecision(
                false,
                true,
                false,
                "PROBE_LIMIT",
                "此目标的主动探测冷却尚未结束",
                singletonMap("remainingTargetCooldownMs", String.valueOf(remainingMs)));
        }

        pruneRateWindow(nowMonotonicNanos);
        if (recentProbeTimestamps.size() >= config.maxProbesPerWindow()) {
            Map<String, String> measured = new LinkedHashMap<String, String>();
            measured.put("probesInWindow", String.valueOf(recentProbeTimestamps.size()));
            measured.put("maxProbesPerWindow", String.valueOf(config.maxProbesPerWindow()));
            measured.put("windowMs", String.valueOf(config.probeRateWindowMs()));
            return new ProbeQuotaDecision(
                false,
                true,
                false,
                "PROBE_LIMIT",
                "主动探测次数达到时间窗上限",
                measured);
        }

        return new ProbeQuotaDecision(
            true,
            true,
            false,
            "PROBE_ALLOWED",
            "允许主动探测",
            singletonMap("distanceBlocks", String.format(java.util.Locale.ROOT, "%.2f", distance)));
    }

    @Override
    public ProbeDispatchResult dispatchProbe(ActionPermit permit) {
        Objects.requireNonNull(permit, "permit");
        if (Thread.currentThread() != clientThread) {
            throw new IllegalStateException("Probe dispatch requires the client thread");
        }
        long now = clock.monotonicNanos();

        if (!permit.sessionId().equals(permit.targetRef().sessionId()) || now < permit.issuedAtMonotonicNanos()) {
            recordPerceptionEvent(DiagSeverity.WARN, "PERMIT_INVALID", "探测许可与会话或签发时间不符",
                permit.actionId(), singletonMap("targetPos", permit.targetRef().position().toString()));
            return new ProbeDispatchResult(permit.actionId(), ActionOutcomeState.NOT_SENT, "PERMIT_INVALID",
                "探测许可与会话或签发时间不符", now);
        }

        if (permit.actionKind() != ActionKind.ACTIVE_PROBE) {
            recordPerceptionEvent(
                DiagSeverity.WARN,
                "PROBE_INVALID_ACTION_KIND",
                "探测端口仅接受主动探测许可",
                permit.actionId(),
                singletonMap("actionKind", permit.actionKind().name()));
            return new ProbeDispatchResult(
                permit.actionId(),
                ActionOutcomeState.NOT_SENT,
                "PROBE_INVALID_ACTION_KIND",
                "许可类型与主动探测不符",
                now);
        }

        if (permit.isExpiredAt(now)) {
            recordPerceptionEvent(
                DiagSeverity.WARN,
                "PERMIT_EXPIRED",
                "主动探测许可在发送前已过期",
                permit.actionId(),
                Collections.<String, String>emptyMap());
            return new ProbeDispatchResult(
                permit.actionId(),
                ActionOutcomeState.NOT_SENT,
                "PERMIT_EXPIRED",
                "主动探测许可已过期",
                now);
        }

        if (consumedPermitTokens.putIfAbsent(permit.permitToken(), permit.expiresAtMonotonicNanos()) != null) {
            recordPerceptionEvent(
                DiagSeverity.WARN,
                "PERMIT_REPLAYED",
                "已拦截重复使用的探测许可",
                permit.actionId(),
                singletonMap("permitToken", permit.permitToken()));
            return new ProbeDispatchResult(
                permit.actionId(),
                ActionOutcomeState.NOT_SENT,
                "PERMIT_REPLAYED",
                "此探测许可已消费",
                now);
        }

        ProbeQuotaDecision quota = evaluateProbeQuota(permit.targetRef(), now, true);
        if (!quota.allowed()) {
            recordPerceptionEvent(
                DiagSeverity.WARN,
                quota.reasonCode(),
                quota.message(),
                permit.actionId(),
                quota.measuredValues());
            return new ProbeDispatchResult(
                permit.actionId(),
                ActionOutcomeState.NOT_SENT,
                quota.reasonCode(),
                quota.message(),
                now);
        }

        // If crosshair moved onto the target right before dispatch, reuse passive refresh with zero packet send!
        if (quota.passiveCrosshairMatch()) {
            long timeoutAt = now + config.probeTimeoutNanos();
            this.inFlightProbe = new InFlightProbe(
                permit.actionId(),
                permit.sessionId(),
                permit.targetRef(),
                now,
                timeoutAt,
                false,
                "");
            publishContext();
            recordPerceptionEvent(
                DiagSeverity.INFO,
                "PROBE_PASSIVE_REUSE",
                "目标位于玩家准星下，复用被动刷新",
                permit.actionId(),
                singletonMap("targetPos", permit.targetRef().position().toString()));
            return new ProbeDispatchResult(
                permit.actionId(),
                ActionOutcomeState.PENDING,
                "PASSIVE_CROSSHAIR_REUSE",
                "等待准星遥测，未重复发包",
                now);
        }

        PhysicalBlockInfo tile = worldAccess.inspectBlock(activeDimensionId, permit.targetRef().position()).orElse(null);
        if (tile == null || !tile.hasTileEntity() || !evidenceStore.isCurrent(permit.targetRef())) {
            recordPerceptionEvent(DiagSeverity.WARN, "TARGET_CHANGED", "探测前目标已变更",
                permit.actionId(), singletonMap("targetPos", permit.targetRef().position().toString()));
            return new ProbeDispatchResult(permit.actionId(), ActionOutcomeState.NOT_SENT,
                "TARGET_CHANGED", "探测前目标已变更", now);
        }
        // Publish before entering the transport: a reply may arrive before send returns.
        this.inFlightProbe = new InFlightProbe(permit.actionId(), permit.sessionId(), permit.targetRef(),
            now, now + config.probeTimeoutNanos(), true, tile.tileTypeId());
        publishContext();
        boolean sent;
        try {
            sent = worldAccess.sendActiveWailaRequest(
                permit.targetRef().dimensionId(),
                permit.targetRef().position());
        } catch (RuntimeException | LinkageError ex) {
            // The channel may have accepted the request. Keep the single-flight fence until
            // reply/timeout, but do not complete an action already reported UNKNOWN.
            chargeQuota(permit.targetRef().position(), now);
            uncertainSend = true;
            recordPerceptionEvent(
                DiagSeverity.ERROR,
                "PROBE_SEND_EXCEPTION",
                ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage(),
                permit.actionId(),
                singletonMap("targetPos", permit.targetRef().position().toString()));
            return new ProbeDispatchResult(
                permit.actionId(),
                ActionOutcomeState.UNKNOWN,
                "PROBE_SEND_EXCEPTION",
                "发送 WAILA 请求时出现异常，发送结果不明 " + ex.getClass().getSimpleName(),
                now);
        }

        if (!sent) {
            this.inFlightProbe = null;
            publishContext();
            recordPerceptionEvent(
                DiagSeverity.WARN,
                "PROBE_SEND_FAILED",
                "WAILA 目标或通道不可用，未发送请求",
                permit.actionId(),
                singletonMap("targetPos", permit.targetRef().position().toString()));
            return new ProbeDispatchResult(
                permit.actionId(),
                ActionOutcomeState.NOT_SENT,
                "PROBE_SEND_FAILED",
                "无法向目标发送 WAILA 请求",
                now);
        }

        chargeQuota(permit.targetRef().position(), now);

        recordPerceptionEvent(
            DiagSeverity.INFO,
            "PROBE_DISPATCHED",
            "已发出一次 WAILA 主动探测",
            permit.actionId(),
            singletonMap("targetPos", permit.targetRef().position().toString()));

        return new ProbeDispatchResult(
            permit.actionId(),
            ActionOutcomeState.PENDING,
            "PROBE_DISPATCHED",
            "已发送 WAILA 请求，等待核对",
            now);
    }

    private void chargeQuota(BlockPos3 position, long now) {
        lastGlobalProbeMonotonicNanos = now;
        lastTargetProbeNanos.put(position, now);
        recentProbeTimestamps.addLast(now);
    }

    private void publishContext() {
        if (activeSessionId == null) {
            published = null;
            return;
        }
        boolean offCrosshair = inFlightProbe != null && inFlightProbe.activelyDispatched
            && worldAccess.isConfirmedOffCrosshair(inFlightProbe.targetRef.position());
        published = new PacketContext(activeSessionId, inFlightProbe, offCrosshair);
    }

    @Override
    public TelemetryHookDecision onTelemetryPacketReceived(TelemetryPacketPayload payload) {
        Objects.requireNonNull(payload, "payload");
        if (Thread.currentThread() == clientThread) {
            return verifyPacket(payload, inFlightProbe);
        }
        // Netty only reads immutable values. World checks, timestamps, callbacks and diagnostics
        // all run on the client tick; never enqueue a game object or a closure over one.
        PacketContext context = published;
        if (context == null) {
            return TelemetryHookDecision.PASS_THROUGH;
        }
        if (!inbox.offer(new Incoming(context, payload))) {
            dropped.incrementAndGet();
        }
        return context.decision(payload);
    }

    private TelemetryHookDecision verifyPacket(TelemetryPacketPayload payload, InFlightProbe atReceipt) {
        long now = payload.receivedAtMonotonicNanos();

        // 1. Session/dimension guard & silent discard window (blocks lingering cross-dimension packets!).
        if (activeSessionId == null || activeDimensionId == null) {
            return TelemetryHookDecision.PASS_THROUGH;
        }
        if (now < discardWindowUntilMonotonicNanos) {
            recordPerceptionEvent(
                DiagSeverity.INFO,
                "WAILA_PACKET_DISCARDED_WINDOW",
                "处于会话切换静默期，已忽略滞留回包",
                null,
                packetDetails(payload, "discard_window"));
            return TelemetryHookDecision.PASS_THROUGH;
        }

        BlockPos3 pos = new BlockPos3(payload.x(), payload.y(), payload.z());
        long verifiedAt = clock.monotonicNanos();
        long age = verifiedAt - now;
        if (age < 0 || age >= config.probeTimeoutNanos()) {
            recordPerceptionEvent(DiagSeverity.WARN, "WAILA_PACKET_STALE", "回包时间异常或排队超时",
                null, packetDetails(payload, "stale_at_verification"));
            return TelemetryHookDecision.PASS_THROUGH;
        }

        // 2. Main-thread dual verification: (a) chunk at WailaX/Y/Z is loaded, (b) WailaID matches live TileEntity!
        if (!worldAccess.isChunkLoaded(activeDimensionId, pos.x(), pos.z())) {
            recordPerceptionEvent(
                DiagSeverity.WARN,
                "WAILA_PACKET_UNLOADED_CHUNK",
                "回包对应的区块未加载",
                null,
                packetDetails(payload, "chunk_unloaded"));
            return TelemetryHookDecision.PASS_THROUGH;
        }

        Optional<PhysicalBlockInfo> liveBlockOpt = worldAccess.inspectBlock(activeDimensionId, pos);
        if (!liveBlockOpt.isPresent() || !liveBlockOpt.get().hasTileEntity()) {
            recordPerceptionEvent(
                DiagSeverity.WARN,
                "WAILA_PACKET_TILE_ABSENT",
                "回包坐标处没有可验证的方块实体",
                null,
                packetDetails(payload, "tile_absent"));
            return TelemetryHookDecision.PASS_THROUGH;
        }

        PhysicalBlockInfo liveBlock = liveBlockOpt.get();
        String reportedTileId = payload.tileTypeId();
        if (reportedTileId.isEmpty() || !liveBlock.tileTypeId().equals(reportedTileId)) {
            recordPerceptionEvent(
                DiagSeverity.WARN,
                "WAILA_PACKET_TILE_MISMATCH",
                "回包中的 WailaID 与方块实体类型不一致",
                null,
                packetDetails(payload, "tile_id_mismatch"));
            return TelemetryHookDecision.PASS_THROUGH;
        }

        // 3. Resolve live TargetRef and write deeply immutable snapshot to WAILA_TELEMETRY tier.
        Optional<TargetRef> targetRefOpt = evidenceStore.resolveTelemetryTarget(activeDimensionId, pos, now);
        if (!targetRefOpt.isPresent()) {
            recordPerceptionEvent(DiagSeverity.WARN, "WAILA_PACKET_STALE", "无法确认回包对应的目标实例",
                null, packetDetails(payload, "target_changed"));
            return TelemetryHookDecision.PASS_THROUGH;
        }
        TargetRef targetRef = targetRefOpt.get();
        InFlightProbe active = this.inFlightProbe;
        boolean forProbe = active != null && active.targetRef.position().equals(pos);
        if (forProbe && (active != atReceipt || !active.targetRef.equals(targetRef)
            || now < active.dispatchedAtMonotonicNanos || verifiedAt >= active.timeoutAtMonotonicNanos)) {
            recordPerceptionEvent(DiagSeverity.WARN, "WAILA_PACKET_STALE", "回包不属于当前目标实例或探测时段",
                active.probeActionId, packetDetails(payload, "stale"));
            return TelemetryHookDecision.PASS_THROUGH;
        }
        if (atReceipt != null && atReceipt.targetRef.position().equals(pos) && atReceipt != active) {
            recordPerceptionEvent(DiagSeverity.INFO, "WAILA_PACKET_STALE", "探测已结束，忽略排队中的重复回包",
                atReceipt.probeActionId, packetDetails(payload, "duplicate"));
            return TelemetryHookDecision.PASS_THROUGH;
        }
        SnapshotStamp stamp = new SnapshotStamp(
            activeSessionId,
            activeDimensionId,
            TelemetrySource.WAILA_TELEMETRY,
            now,
            clock.clientTick(),
            evidenceStore.nextSnapshotVersion());
        TargetTelemetrySnapshot snapshot = WailaTelemetryParser.parse(targetRef, stamp, liveBlock, payload);
        TelemetryHookDecision hud = forProbe && active.activelyDispatched && worldAccess.isConfirmedOffCrosshair(pos)
            ? TelemetryHookDecision.SUPPRESS_HUD_UPDATE : TelemetryHookDecision.PASS_THROUGH;
        if (!evidenceStore.recordWailaTelemetry(snapshot)) {
            recordPerceptionEvent(DiagSeverity.INFO, "WAILA_PACKET_STALE", "目标已变化或已有更新的遥测，未采信回包",
                forProbe ? active.probeActionId : null, packetDetails(payload, "not_stored"));
            // Keep the original deadline while waiting for a reply that can be stored.
            return hud;
        }
        if (!verifiedPassiveReply && (!forProbe || !active.activelyDispatched)) {
            verifiedPassiveReply = true;
            recordPerceptionEvent(DiagSeverity.INFO, "WAILA_PASSIVE_VERIFIED",
                "本次会话首次核验并保存了 WAILA 被动回包，未上报的字段仍为未知",
                null, singletonMap("snapshotVersion", String.valueOf(stamp.version())));
        }

        if (forProbe) {
            this.inFlightProbe = null;
            publishContext();
            if (uncertainSend) {
                uncertainSend = false;
                return hud;
            }
            notifyCompletion(new ProbeCompletionEvent(
                active.probeActionId,
                active.sessionId,
                targetRef,
                ProbeCompletionState.COMPLETED_FRESH,
                "WAILA_VERIFIED",
                "已核对探测目标和回包",
                snapshot,
                now));
        }
        return hud;
    }

    @Override
    public void onClientTick(long nowMonotonicNanos) {
        if (Thread.currentThread() != clientThread) {
            throw new IllegalStateException("Client tick on a foreign thread");
        }
        int lost = dropped.getAndSet(0);
        if (lost != 0) {
            recordPerceptionEvent(DiagSeverity.WARN, "WAILA_QUEUE_OVERFLOW", "遥测队列已满，部分回包未采信",
                null, singletonMap("count", String.valueOf(lost)));
        }
        int pending = inbox.size();
        for (int i = 0; i < pending; i++) {
            Incoming packet = inbox.poll();
            if (packet == null) {
                break;
            }
            if (packet.context.session.equals(activeSessionId)) {
                verifyPacket(packet.payload, packet.context.probe);
            } else {
                recordPerceptionEvent(DiagSeverity.INFO, "WAILA_SESSION_STALE", "忽略旧会话遥测", null,
                    packetDetails(packet.payload, "session_changed"));
            }
        }
        pruneRateWindow(nowMonotonicNanos);
        consumedPermitTokens.values().removeIf(expires -> expires < nowMonotonicNanos);
        lastTargetProbeNanos.values().removeIf(last -> nowMonotonicNanos - last >= config.targetProbeCooldownNanos());
        publishContext();
        InFlightProbe active = this.inFlightProbe;
        if (active != null && nowMonotonicNanos >= active.timeoutAtMonotonicNanos) {
            this.inFlightProbe = null;
            publishContext();
            recordPerceptionEvent(
                DiagSeverity.WARN,
                "PROBE_TIMEOUT",
                "等待 WAILA 回包超时",
                active.probeActionId,
                singletonMap("targetPos", active.targetRef.position().toString()));
            if (uncertainSend) {
                uncertainSend = false;
                return;
            }
            notifyCompletion(new ProbeCompletionEvent(
                active.probeActionId,
                active.sessionId,
                active.targetRef,
                ProbeCompletionState.TIMED_OUT,
                "PROBE_TIMEOUT",
                "探测超时，未收到可信回包",
                null,
                nowMonotonicNanos));
        }
    }

    @Override
    public void invalidateForSessionChange(SessionId newSessionId, DimensionId newDimensionId) {
        long now = clock.monotonicNanos();
        InFlightProbe cancelled = uncertainSend ? null : this.inFlightProbe;
        uncertainSend = false;
        this.inFlightProbe = null;
        verifiedPassiveReply = false;
        this.activeSessionId = newSessionId;
        this.activeDimensionId = newDimensionId;
        this.discardWindowUntilMonotonicNanos = now + config.sessionDiscardWindowNanos();
        this.lastTargetProbeNanos.clear();
        this.consumedPermitTokens.clear();
        publishContext();

        if (cancelled != null) {
            notifyCompletion(new ProbeCompletionEvent(
                cancelled.probeActionId,
                cancelled.sessionId,
                cancelled.targetRef,
                ProbeCompletionState.CANCELLED_SESSION_CHANGED,
                "SESSION_CHANGED",
                "会话或维度变更，已撤销探测",
                null,
                now));
        }
    }

    public boolean hasInFlightProbe() {
        return inFlightProbe != null;
    }

    public boolean isInDiscardWindow(long nowMonotonicNanos) {
        return nowMonotonicNanos < discardWindowUntilMonotonicNanos;
    }

    private void pruneRateWindow(long nowMonotonicNanos) {
        long cutoff = nowMonotonicNanos - config.probeRateWindowNanos();
        while (!recentProbeTimestamps.isEmpty() && recentProbeTimestamps.peekFirst().longValue() < cutoff) {
            recentProbeTimestamps.removeFirst();
        }
    }

    private void notifyCompletion(ProbeCompletionEvent event) {
        ProbeCompletionListener listener = this.completionListener;
        if (listener != null) {
            listener.onProbeCompleted(event);
        }
    }

    private void recordPerceptionEvent(
        DiagSeverity severity,
        String reasonCode,
        String message,
        ActionId actionId,
        Map<String, String> details) {
        if (diagnosticsSink == null) {
            return;
        }
        try {
            long seq = ++eventSequence;
            DiagnosticsEvent.Builder builder = DiagnosticsEvent.builder(
                "perception-waila-" + seq,
                "platform-perception",
                DiagCategory.PERCEPTION_EVENT,
                severity)
                .sequenceNumber(seq)
                .epochMillis(clock.epochMillis())
                .monotonicNanos(clock.monotonicNanos())
                .clientTick(clock.clientTick())
                .reasonCode(reasonCode)
                .message(message)
                .details(details);
            if (activeSessionId != null) {
                builder.sessionId(activeSessionId);
            }
            if (activeDimensionId != null) {
                builder.dimensionId(activeDimensionId);
            }
            if (actionId != null) {
                builder.actionId(actionId);
            }
            diagnosticsSink.record(builder.build());
        } catch (RuntimeException ignored) {
            // Diagnostics failure must never destabilize perception or packet handling.
        }
    }

    private static Map<String, String> packetDetails(TelemetryPacketPayload payload, String stage) {
        Map<String, String> map = new LinkedHashMap<String, String>(4);
        map.put("stage", stage);
        map.put("wailaPos", "(" + payload.x() + ", " + payload.y() + ", " + payload.z() + ")");
        return map;
    }

    private static Map<String, String> singletonMap(String k, String v) {
        Map<String, String> map = new LinkedHashMap<String, String>(1);
        map.put(k, v);
        return map;
    }

    private static final class Incoming {
        private final PacketContext context;
        private final TelemetryPacketPayload payload;

        Incoming(PacketContext context, TelemetryPacketPayload payload) {
            this.context = context;
            this.payload = payload;
        }
    }

    private static final class PacketContext {
        private final SessionId session;
        private final InFlightProbe probe;
        private final boolean offCrosshair;

        PacketContext(SessionId session, InFlightProbe probe, boolean offCrosshair) {
            this.session = session;
            this.probe = probe;
            this.offCrosshair = offCrosshair;
        }

        TelemetryHookDecision decision(TelemetryPacketPayload packet) {
            if (probe == null || !probe.activelyDispatched || !probe.tileTypeId.equals(packet.tileTypeId())
                || packet.receivedAtMonotonicNanos() < probe.dispatchedAtMonotonicNanos
                || packet.receivedAtMonotonicNanos() >= probe.timeoutAtMonotonicNanos) {
                return TelemetryHookDecision.PASS_THROUGH;
            }
            BlockPos3 target = probe.targetRef.position();
            return target.x() == packet.x() && target.y() == packet.y() && target.z() == packet.z()
                && offCrosshair
                ? TelemetryHookDecision.SUPPRESS_HUD_UPDATE : TelemetryHookDecision.PASS_THROUGH;
        }
    }

    private static final class InFlightProbe {

        private final ActionId probeActionId;
        private final SessionId sessionId;
        private final TargetRef targetRef;
        private final long dispatchedAtMonotonicNanos;
        private final long timeoutAtMonotonicNanos;
        private final boolean activelyDispatched;
        private final String tileTypeId;

        private InFlightProbe(
            ActionId probeActionId,
            SessionId sessionId,
            TargetRef targetRef,
            long dispatchedAtMonotonicNanos,
            long timeoutAtMonotonicNanos,
            boolean activelyDispatched,
            String tileTypeId) {
            this.tileTypeId = tileTypeId;
            this.probeActionId = probeActionId;
            this.sessionId = sessionId;
            this.targetRef = targetRef;
            this.dispatchedAtMonotonicNanos = dispatchedAtMonotonicNanos;
            this.timeoutAtMonotonicNanos = timeoutAtMonotonicNanos;
            this.activelyDispatched = activelyDispatched;
        }
    }
}
