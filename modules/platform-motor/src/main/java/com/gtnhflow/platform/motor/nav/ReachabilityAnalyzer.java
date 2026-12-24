package com.gtnhflow.platform.motor.nav;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import com.gtnhflow.api.publicapi.model.BlockFace;
import com.gtnhflow.api.publicapi.model.BlockPos3;
import com.gtnhflow.api.publicapi.perception.FaceObstructionState;
import com.gtnhflow.platform.motor.MotorPlayerController;
import com.gtnhflow.platform.motor.MotorReasonCodes;
import com.gtnhflow.platform.motor.MotorWorldTopology;

/**
 * Eye-position line-of-sight, face selection, chest lid clearance, and reachability analyzer
 * (specs/platform-motor.md §1, M05).
 *
 * <p>Guarantees:
 * <ul>
 *   <li>Verifies unobstructed eye-line reach rather than raw Euclidean distance.</li>
 *   <li>Distinguishes normal chests from trapped chests so mismatched neighbors are never merged
 *       into a double chest (M05).</li>
 *   <li>Checks upper lid clearance for single and paired double chests.</li>
 *   <li>Reports exact start, target, closest reachable position, height delta, and all 6 face
 *       obstruction states when unreachable or blocked.</li>
 * </ul>
 */
public final class ReachabilityAnalyzer {

    public static final double DEFAULT_REACH_MARGIN = 0.35D;
    public static final int HIGH_ALTITUDE_THRESHOLD = 3;

    private static final BlockFace[] HORIZONTAL_FACES = {
        BlockFace.NORTH, BlockFace.SOUTH, BlockFace.WEST, BlockFace.EAST
    };

    public static final class ChestGeometry {

        private final MotorWorldTopology.ChestKind chestKind;
        private final BlockPos3 primaryPos;
        private final BlockPos3 partnerPos;
        private final boolean lidClear;

        public ChestGeometry(
            MotorWorldTopology.ChestKind chestKind,
            BlockPos3 primaryPos,
            BlockPos3 partnerPos,
            boolean lidClear) {
            this.chestKind = chestKind;
            this.primaryPos = primaryPos;
            this.partnerPos = partnerPos;
            this.lidClear = lidClear;
        }

        public MotorWorldTopology.ChestKind chestKind() {
            return chestKind;
        }

        public BlockPos3 primaryPos() {
            return primaryPos;
        }

        public Optional<BlockPos3> partnerPos() {
            return Optional.ofNullable(partnerPos);
        }

        public boolean isDoubleChest() {
            return partnerPos != null;
        }

        public boolean isLidClear() {
            return lidClear;
        }
    }

    public static final class ReachabilityReport {

        private final boolean reachableNow;
        private final boolean pathAvailable;
        private final String reasonCode;
        private final String message;
        private final BlockPos3 startPosition;
        private final BlockPos3 targetPosition;
        private final BlockPos3 closestPosition;
        private final int heightDelta;
        private final BlockFace selectedFace;
        private final Map<BlockFace, FaceObstructionState> faceObstructions;
        private final ChestGeometry chestGeometry;
        private final PathResult pathResult;

        public ReachabilityReport(
            boolean reachableNow,
            boolean pathAvailable,
            String reasonCode,
            String message,
            BlockPos3 startPosition,
            BlockPos3 targetPosition,
            BlockPos3 closestPosition,
            int heightDelta,
            BlockFace selectedFace,
            Map<BlockFace, FaceObstructionState> faceObstructions,
            ChestGeometry chestGeometry,
            PathResult pathResult) {
            this.reachableNow = reachableNow;
            this.pathAvailable = pathAvailable;
            this.reasonCode = reasonCode == null ? "" : reasonCode;
            this.message = message == null ? "" : message;
            this.startPosition = Objects.requireNonNull(startPosition, "startPosition");
            this.targetPosition = Objects.requireNonNull(targetPosition, "targetPosition");
            this.closestPosition = Objects.requireNonNull(closestPosition, "closestPosition");
            this.heightDelta = heightDelta;
            this.selectedFace = selectedFace;
            EnumMap<BlockFace, FaceObstructionState> copy =
                new EnumMap<BlockFace, FaceObstructionState>(BlockFace.class);
            if (faceObstructions != null) {
                copy.putAll(faceObstructions);
            }
            this.faceObstructions = Collections.unmodifiableMap(copy);
            this.chestGeometry = chestGeometry;
            this.pathResult = pathResult;
        }

        public boolean reachableNow() {
            return reachableNow;
        }

        public boolean pathAvailable() {
            return pathAvailable;
        }

        public String reasonCode() {
            return reasonCode;
        }

        public String message() {
            return message;
        }

        public BlockPos3 startPosition() {
            return startPosition;
        }

        public BlockPos3 targetPosition() {
            return targetPosition;
        }

        public BlockPos3 closestPosition() {
            return closestPosition;
        }

        public int heightDelta() {
            return heightDelta;
        }

        public Optional<BlockFace> selectedFace() {
            return Optional.ofNullable(selectedFace);
        }

        public Map<BlockFace, FaceObstructionState> faceObstructions() {
            return faceObstructions;
        }

        public ChestGeometry chestGeometry() {
            return chestGeometry;
        }

        public Optional<PathResult> pathResult() {
            return Optional.ofNullable(pathResult);
        }

        public Map<String, String> toMeasuredValues() {
            Map<String, String> measured = new java.util.LinkedHashMap<String, String>();
            measured.put("startPos", startPosition.toString());
            measured.put("targetPos", targetPosition.toString());
            measured.put("closestPos", closestPosition.toString());
            measured.put("heightDelta", String.valueOf(heightDelta));
            if (selectedFace != null) {
                measured.put("selectedFace", selectedFace.name());
            }
            if (chestGeometry != null && chestGeometry.chestKind() != MotorWorldTopology.ChestKind.NONE) {
                measured.put("chestKind", chestGeometry.chestKind().name());
                measured.put("doubleChest", String.valueOf(chestGeometry.isDoubleChest()));
                measured.put("lidClear", String.valueOf(chestGeometry.isLidClear()));
                if (chestGeometry.partnerPos().isPresent()) {
                    measured.put("chestPartnerPos", chestGeometry.partnerPos().get().toString());
                }
            }
            for (BlockFace face : BlockFace.values()) {
                FaceObstructionState st = faceObstructions.get(face);
                if (st != null) {
                    measured.put("face." + face.name(), st.name());
                }
            }
            return Collections.unmodifiableMap(measured);
        }
    }

    /**
     * Inspects chest pairing and lid clearance. Normal chests only pair with adjacent normal
     * chests; trapped chests only pair with adjacent trapped chests (M05).
     */
    public ChestGeometry inspectChestGeometry(MotorWorldTopology topology, BlockPos3 target) {
        MotorWorldTopology.ChestKind kind = topology.chestKindAt(target.x(), target.y(), target.z());
        if (kind == MotorWorldTopology.ChestKind.NONE) {
            return new ChestGeometry(MotorWorldTopology.ChestKind.NONE, target, null, true);
        }
        BlockPos3 partner = null;
        boolean neighborsKnown = true;
        for (BlockFace face : HORIZONTAL_FACES) {
            BlockPos3 adj = target.offset(face);
            if (!topology.isLoaded(adj.x(), adj.z())) {
                neighborsKnown = false;
                continue;
            }
            MotorWorldTopology.ChestKind adjKind = topology.chestKindAt(adj.x(), adj.y(), adj.z());
            if (adjKind == kind) {
                if (partner != null) {
                    neighborsKnown = false;
                }
                partner = adj;
            }
        }
        boolean primaryLidClear = !topology.blocksChestLidAt(target.x(), target.y() + 1, target.z());
        boolean partnerLidClear = partner == null
            || !topology.blocksChestLidAt(partner.x(), partner.y() + 1, partner.z());
        return new ChestGeometry(kind, target, partner, neighborsKnown && primaryLidClear && partnerLidClear);
    }

    /**
     * Measures all 6 faces of {@code target}.
     */
    public Map<BlockFace, FaceObstructionState> inspectSixFaces(MotorWorldTopology topology, BlockPos3 target) {
        EnumMap<BlockFace, FaceObstructionState> faces =
            new EnumMap<BlockFace, FaceObstructionState>(BlockFace.class);
        for (BlockFace face : BlockFace.values()) {
            faces.put(face, topology.faceObstruction(target, face));
        }
        return faces;
    }

    /**
     * Evaluates direct interaction reachability from the player's current eye position (used by
     * G06 for atomic actions like {@code OPEN_CONTAINER} / {@code RIGHT_CLICK_BLOCK}).
     */
    public ReachabilityReport evaluateDirectInteraction(
        MotorWorldTopology topology,
        BlockPos3 playerFeet,
        MotorPlayerController.Vec3d playerEye,
        BlockPos3 target,
        BlockFace preferredFace,
        double reachDistance,
        boolean requireOpenLid) {
        Objects.requireNonNull(topology, "topology");
        Objects.requireNonNull(playerFeet, "playerFeet");
        Objects.requireNonNull(playerEye, "playerEye");
        Objects.requireNonNull(target, "target");

        int heightDelta = target.y() - playerFeet.y();
        Map<BlockFace, FaceObstructionState> faces = inspectSixFaces(topology, target);
        ChestGeometry chest = inspectChestGeometry(topology, target);

        if (!topology.isLoaded(target.x(), target.z()) || !topology.isLoaded(playerFeet.x(), playerFeet.z())) {
            return new ReachabilityReport(
                false,
                false,
                MotorReasonCodes.NAV_UNLOADED_CHUNK,
                "Target chunk is unloaded at " + target,
                playerFeet,
                target,
                playerFeet,
                heightDelta,
                null,
                faces,
                chest,
                null);
        }

        if (requireOpenLid && chest.chestKind() != MotorWorldTopology.ChestKind.NONE && !chest.isLidClear()) {
            return new ReachabilityReport(
                false,
                false,
                MotorReasonCodes.NAV_CHEST_LID_BLOCKED,
                "Chest lid space directly above " + target
                    + (chest.partnerPos().isPresent() ? " / " + chest.partnerPos().get() : "")
                    + " is obstructed",
                playerFeet,
                target,
                playerFeet,
                heightDelta,
                null,
                faces,
                chest,
                null);
        }

        if (areAllSixFacesBlocked(faces)) {
            return new ReachabilityReport(
                false,
                false,
                MotorReasonCodes.NAV_ALL_FACES_BLOCKED,
                "All 6 faces of target " + target + " are obstructed",
                playerFeet,
                target,
                playerFeet,
                heightDelta,
                null,
                faces,
                chest,
                null);
        }

        BlockFace hitFace = findVisibleFaceFromEye(topology, playerEye, target, preferredFace, faces, reachDistance);
        if (hitFace != null) {
            return new ReachabilityReport(
                true,
                true,
                "",
                "Target reachable with unobstructed line-of-sight on face " + hitFace,
                playerFeet,
                target,
                playerFeet,
                heightDelta,
                hitFace,
                faces,
                chest,
                null);
        }

        double distToCenter = playerEye.distanceTo(target.x() + 0.5D, target.y() + 0.5D, target.z() + 0.5D);
        String code = distToCenter > reachDistance + 0.5D
            ? MotorReasonCodes.NAV_OUT_OF_REACH
            : MotorReasonCodes.NAV_NO_LOS;
        String msg = distToCenter > reachDistance + 0.5D
            ? "Target " + target + " is out of reach (dist=" + format2(distToCenter) + ", reach=" + format2(reachDistance) + ")"
            : "No unobstructed eye line-of-sight to target " + target;

        return new ReachabilityReport(
            false,
            false,
            code,
            msg,
            playerFeet,
            target,
            playerFeet,
            heightDelta,
            null,
            faces,
            chest,
            null);
    }

    /**
     * Plans a complete legal path from {@code playerFeet} to an eye-LOS vantage tile for
     * {@code target} (or exact destination when {@code exactDestination} is true).
     */
    public ReachabilityReport planNavigationToTarget(
        MotorWorldTopology topology,
        BlockPos3 playerFeet,
        MotorPlayerController.Vec3d playerEye,
        BlockPos3 target,
        BlockFace preferredFace,
        double rawReach,
        boolean allowFlight,
        boolean exactDestination,
        boolean requireOpenLid,
        Map<Long, Map<Long, Double>> blockedStepCosts) {
        Objects.requireNonNull(topology, "topology");
        Objects.requireNonNull(playerFeet, "playerFeet");
        Objects.requireNonNull(playerEye, "playerEye");
        Objects.requireNonNull(target, "target");

        Map<BlockFace, FaceObstructionState> faces = inspectSixFaces(topology, target);
        ChestGeometry chest = inspectChestGeometry(topology, target);
        int baseHeightDelta = target.y() - playerFeet.y();

        if (!topology.isLoaded(target.x(), target.z()) || !topology.isLoaded(playerFeet.x(), playerFeet.z())) {
            return new ReachabilityReport(
                false,
                false,
                MotorReasonCodes.NAV_UNLOADED_CHUNK,
                "Start or target chunk is unloaded",
                playerFeet,
                target,
                playerFeet,
                baseHeightDelta,
                null,
                faces,
                chest,
                null);
        }

        if (!exactDestination) {
            if (requireOpenLid && chest.chestKind() != MotorWorldTopology.ChestKind.NONE && !chest.isLidClear()) {
                return new ReachabilityReport(
                    false,
                    false,
                    MotorReasonCodes.NAV_CHEST_LID_BLOCKED,
                    "Chest lid space above " + target + " is obstructed",
                    playerFeet,
                    target,
                    playerFeet,
                    baseHeightDelta,
                    null,
                    faces,
                    chest,
                    null);
            }

            if (areAllSixFacesBlocked(faces)) {
                return new ReachabilityReport(
                    false,
                    false,
                    MotorReasonCodes.NAV_ALL_FACES_BLOCKED,
                    "All 6 faces of target " + target + " are blocked; stopping immediately",
                    playerFeet,
                    target,
                    playerFeet,
                    baseHeightDelta,
                    null,
                    faces,
                    chest,
                    null);
            }

            double safeReach = safeReach(rawReach);
            BlockFace currentVisible = findVisibleFaceFromEye(topology, playerEye, target, preferredFace, faces, safeReach);
            if (currentVisible != null) {
                PathResult trivial = new PathResult(
                    Collections.singletonList(playerFeet),
                    Collections.<MoveType>emptyList(),
                    NavigationGoal.exact(playerFeet),
                    true,
                    false,
                    false,
                    playerFeet,
                    1);
                return new ReachabilityReport(
                    true,
                    true,
                    "",
                    "Already within unobstructed eye-line reach on face " + currentVisible,
                    playerFeet,
                    target,
                    playerFeet,
                    baseHeightDelta,
                    currentVisible,
                    faces,
                    chest,
                    trivial);
            }

            List<VantageCandidate> vantages = findRankedVantages(
                topology,
                playerFeet,
                target,
                preferredFace,
                faces,
                safeReach,
                allowFlight);
            if (vantages.isEmpty()) {
                String code = isHighAltitudeUnreachable(target, playerFeet, allowFlight, topology)
                    ? MotorReasonCodes.NAV_HIGH_ALTITUDE
                    : MotorReasonCodes.NAV_ALL_FACES_BLOCKED;
                String msg = code.equals(MotorReasonCodes.NAV_HIGH_ALTITUDE)
                    ? "Target " + target + " is suspended " + baseHeightDelta
                        + " blocks above reachable ground with no legal climb/flight access"
                    : "No legal standable vantage with eye line-of-sight to " + target;
                return new ReachabilityReport(
                    false,
                    false,
                    code,
                    msg,
                    playerFeet,
                    target,
                    playerFeet,
                    baseHeightDelta,
                    null,
                    faces,
                    chest,
                    null);
            }

            List<BlockPos3> standPositions = new ArrayList<BlockPos3>(vantages.size());
            for (VantageCandidate vc : vantages) {
                standPositions.add(vc.standPos);
            }
            NavigationGoal goal = NavigationGoal.vantageSet(target, standPositions);
            AStarPathFinder finder = new AStarPathFinder(playerFeet, goal, topology, allowFlight);
            PathResult result = finder.calculate(AStarPathFinder.DEFAULT_MAX_NODES, blockedStepCosts);

            if (result.reachedGoal()) {
                BlockFace bestFace = faceForVantage(vantages, result.destination());
                return new ReachabilityReport(
                    false,
                    true,
                    "",
                    "Found legal path of " + result.length() + " waypoints to vantage " + result.destination(),
                    playerFeet,
                    target,
                    result.destination(),
                    target.y() - result.destination().y(),
                    bestFace,
                    faces,
                    chest,
                    result);
            }

            return buildUnreachableReport(playerFeet, target, result, faces, chest, allowFlight, topology);
        }

        // Exact destination navigation mode
        NavigationGoal exactGoal = NavigationGoal.exact(target);
        AStarPathFinder finder = new AStarPathFinder(playerFeet, exactGoal, topology, allowFlight);
        PathResult result = finder.calculate(AStarPathFinder.DEFAULT_MAX_NODES, blockedStepCosts);
        if (result.reachedGoal()) {
            return new ReachabilityReport(
                playerFeet.equals(target),
                true,
                "",
                "Found legal exact path of " + result.length() + " waypoints to " + target,
                playerFeet,
                target,
                result.destination(),
                target.y() - result.destination().y(),
                preferredFace,
                faces,
                chest,
                result);
        }
        return buildUnreachableReport(playerFeet, target, result, faces, chest, allowFlight, topology);
    }

    private ReachabilityReport buildUnreachableReport(
        BlockPos3 start,
        BlockPos3 target,
        PathResult result,
        Map<BlockFace, FaceObstructionState> faces,
        ChestGeometry chest,
        boolean allowFlight,
        MotorWorldTopology topology) {
        BlockPos3 closest = result.closestPosition();
        int remainingHeightDelta = target.y() - closest.y();
        String code;
        String msg;
        if (result.touchedUnloadedChunk() && !result.exhaustedSearch()) {
            code = MotorReasonCodes.NAV_UNLOADED_CHUNK;
            msg = "Navigation stopped at unloaded chunk boundary before reaching " + target;
        } else if (isHighAltitudeUnreachable(target, closest, allowFlight, topology)) {
            code = MotorReasonCodes.NAV_HIGH_ALTITUDE;
            msg = "Target " + target + " is suspended " + remainingHeightDelta
                + " blocks above closest reachable point " + closest;
        } else if (result.touchedUnloadedChunk()) {
            code = MotorReasonCodes.NAV_UNLOADED_CHUNK;
            msg = "Navigation could not reach " + target + " within loaded chunks (closest=" + closest + ")";
        } else {
            code = MotorReasonCodes.NAV_PATH_BLOCKED;
            msg = "No legal path from " + start + " to " + target + " (closest=" + closest + ")";
        }
        return new ReachabilityReport(
            false,
            false,
            code,
            msg,
            start,
            target,
            closest,
            remainingHeightDelta,
            null,
            faces,
            chest,
            result);
    }

    private static boolean isHighAltitudeUnreachable(
        BlockPos3 target,
        BlockPos3 closest,
        boolean allowFlight,
        MotorWorldTopology topology) {
        boolean canFly = allowFlight && topology.canPlayerLegallyFly();
        return !canFly && (target.y() - closest.y()) >= HIGH_ALTITUDE_THRESHOLD;
    }

    private static boolean areAllSixFacesBlocked(Map<BlockFace, FaceObstructionState> faces) {
        for (BlockFace face : BlockFace.values()) {
            FaceObstructionState state = faces.get(face);
            if (state == FaceObstructionState.CLEAR) {
                return false;
            }
        }
        return true;
    }

    static double safeReach(double limit) {
        return Math.max(0.0D, limit - DEFAULT_REACH_MARGIN);
    }

    public static BlockFace findVisibleFaceFromEye(
        MotorWorldTopology topology,
        MotorPlayerController.Vec3d eye,
        BlockPos3 target,
        BlockFace preferredFace,
        Map<BlockFace, FaceObstructionState> faces,
        double maxReach) {
        if (!Double.isFinite(maxReach) || maxReach <= 0) {
            return null;
        }
        if (preferredFace != null) {
            if (faces.get(preferredFace) == FaceObstructionState.CLEAR
                && topology.hasLineOfSightToFace(eye.x(), eye.y(), eye.z(), target, preferredFace, maxReach)) {
                return preferredFace;
            }
            return null;
        }

        BlockFace best = null;
        double bestDist = Double.POSITIVE_INFINITY;
        for (BlockFace face : BlockFace.values()) {
            if (faces.get(face) != FaceObstructionState.CLEAR) {
                continue;
            }
            if (!topology.hasLineOfSightToFace(eye.x(), eye.y(), eye.z(), target, face, maxReach)) {
                continue;
            }
            double fx = target.x() + 0.5D + face.dx() * 0.5D;
            double fy = target.y() + 0.5D + face.dy() * 0.5D;
            double fz = target.z() + 0.5D + face.dz() * 0.5D;
            double dist = eye.distanceTo(fx, fy, fz);
            if (dist < bestDist) {
                bestDist = dist;
                best = face;
            }
        }
        return best;
    }

    private List<VantageCandidate> findRankedVantages(
        MotorWorldTopology topology,
        BlockPos3 playerFeet,
        BlockPos3 target,
        BlockFace preferredFace,
        Map<BlockFace, FaceObstructionState> faces,
        double safeReach,
        boolean allowFlight) {
        int rad = (int) Math.min(16, Math.ceil(safeReach));
        List<VantageCandidate> list = new ArrayList<VantageCandidate>();
        boolean canFly = allowFlight && topology.canPlayerLegallyFly();

        for (int dx = -rad; dx <= rad; dx++) {
            for (int dz = -rad; dz <= rad; dz++) {
                if (dx * dx + dz * dz > rad * rad + 1) {
                    continue;
                }
                for (int dy = -rad - 1; dy <= rad; dy++) {
                    int sx = target.x() + dx;
                    int sy = target.y() + dy;
                    int sz = target.z() + dz;
                    if (sy < 1 || sy > 253) {
                        continue;
                    }
                    if (!topology.isLoaded(sx, sz)) {
                        continue;
                    }
                    if (sx == target.x() && sz == target.z() && (sy == target.y() || sy + 1 == target.y())) {
                        continue;
                    }
                    boolean standable = isStandableCell(topology, sx, sy, sz, canFly);
                    if (!standable) {
                        continue;
                    }
                    double feetY = topology.standSurfaceY(sx, sy, sz);
                    MotorPlayerController.Vec3d eye =
                        new MotorPlayerController.Vec3d(sx + 0.5D, feetY + 1.62D, sz + 0.5D);
                    BlockFace visible = findVisibleFaceFromEye(topology, eye, target, preferredFace, faces, safeReach);
                    if (visible == null) {
                        continue;
                    }
                    BlockPos3 pos = new BlockPos3(sx, sy, sz);
                    double score = Math.sqrt(pos.distanceSquaredTo(playerFeet))
                        + 0.35D * Math.sqrt(pos.distanceSquaredTo(target));
                    if (preferredFace != null && visible == preferredFace) {
                        score -= 0.5D;
                    }
                    list.add(new VantageCandidate(pos, visible, score));
                }
            }
        }

        Collections.sort(list, new Comparator<VantageCandidate>() {

            @Override
            public int compare(VantageCandidate a, VantageCandidate b) {
                return Double.compare(a.score, b.score);
            }
        });
        if (list.size() > 16) {
            return list.subList(0, 16);
        }
        return list;
    }

    private static boolean isStandableCell(MotorWorldTopology topology, int x, int y, int z, boolean canFly) {
        if (topology.isDangerous(x, y, z) || topology.isDangerous(x, y + 1, z)) {
            return false;
        }
        if (!topology.canWalkThrough(x, y, z) || !topology.canWalkThrough(x, y + 1, z)) {
            return false;
        }
        if (topology.isDoorOrGate(x, y, z) || topology.isDoorOrGate(x, y + 1, z)) {
            return false;
        }
        if (topology.canWalkOn(x, y - 1, z) && !topology.isDangerous(x, y - 1, z)) {
            return true;
        }
        return canFly && !topology.isDangerous(x, y - 1, z);
    }

    private static BlockFace faceForVantage(List<VantageCandidate> vantages, BlockPos3 standPos) {
        for (VantageCandidate vc : vantages) {
            if (vc.standPos.equals(standPos)) {
                return vc.visibleFace;
            }
        }
        return vantages.isEmpty() ? null : vantages.get(0).visibleFace;
    }

    private static String format2(double value) {
        return String.format(java.util.Locale.ROOT, "%.2f", Double.valueOf(value));
    }

    private static final class VantageCandidate {

        final BlockPos3 standPos;
        final BlockFace visibleFace;
        final double score;

        VantageCandidate(BlockPos3 standPos, BlockFace visibleFace, double score) {
            this.standPos = standPos;
            this.visibleFace = visibleFace;
            this.score = score;
        }
    }
}
