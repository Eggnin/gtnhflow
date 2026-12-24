package com.gtnhflow.platform.perception;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import com.gtnhflow.api.publicapi.action.AccessCapability;
import com.gtnhflow.api.publicapi.id.DimensionId;
import com.gtnhflow.api.publicapi.model.BlockPos3;
import com.gtnhflow.api.publicapi.service.ConfigSnapshot;

/**
 * Encodes and decodes {@link SpatialAccessPolicy} to/from immutable {@link ConfigSnapshot} maps
 * owned by {@code platform-runtime}'s {@code ConfigService} (namespace {@value #CONFIG_NAMESPACE}).
 *
 * <p>Malformed rule entries fail closed (never fail open) so corrupt configuration can never
 * accidentally grant access.
 */
public final class SpatialAccessPolicyCodec {

    public static final String CONFIG_NAMESPACE = "platform.spatial_access";
    public static final String RULE_KEY_PREFIX = "rule.";

    private SpatialAccessPolicyCodec() {}

    /**
     * Format per entry:
     * {@code rule.<ruleId> = <ALLOW|DENY>;<dimId>;<minX>,<minY>,<minZ>;<maxX>,<maxY>,<maxZ>;<endpointOrEmpty>;<CAP1|CAP2|ALL>}
     */
    public static Map<String, String> encodeEntries(SpatialAccessPolicy policy) {
        Objects.requireNonNull(policy, "policy");
        Map<String, String> out = new LinkedHashMap<String, String>();
        for (SpatialAccessRule rule : policy.rules()) {
            String key = RULE_KEY_PREFIX + rule.ruleId();
            String value = rule.effect().name()
                + ";" + rule.dimensionId().value()
                + ";" + formatPos(rule.minBound())
                + ";" + formatPos(rule.maxBound())
                + ";" + rule.endpointId().orElse("")
                + ";" + formatCapabilities(rule.capabilities());
            if (out.put(key, value) != null) {
                throw new IllegalArgumentException("Duplicate spatial rule: " + key);
            }
        }
        return out;
    }

    public static SpatialAccessPolicy decode(ConfigSnapshot snapshot) {
        if (snapshot == null || snapshot.entries().isEmpty()) {
            return SpatialAccessPolicy.empty();
        }
        List<SpatialAccessRule> parsed = new ArrayList<SpatialAccessRule>();
        for (Map.Entry<String, String> entry : snapshot.entries().entrySet()) {
            String key = entry.getKey();
            if (!key.startsWith(RULE_KEY_PREFIX)) {
                continue;
            }
            String ruleId = key.substring(RULE_KEY_PREFIX.length()).trim();
            if (ruleId.isEmpty()) {
                return SpatialAccessPolicy.failClosed("Empty ruleId in spatial access config");
            }
            String raw = entry.getValue();
            if (raw == null || raw.trim().isEmpty()) {
                return SpatialAccessPolicy.failClosed("Empty rule definition for " + ruleId);
            }
            try {
                parsed.add(parseRule(ruleId, raw));
            } catch (RuntimeException ex) {
                return SpatialAccessPolicy.failClosed(
                    "Invalid spatial rule '" + ruleId + "': " + ex.getMessage());
            }
        }
        return new SpatialAccessPolicy(parsed);
    }

    private static SpatialAccessRule parseRule(String ruleId, String raw) {
        String[] parts = raw.split(";", -1);
        if (parts.length != 6) {
            throw new IllegalArgumentException("Expected 6 semicolon-separated fields, got " + parts.length);
        }
        SpatialAccessRule.RuleEffect effect =
            SpatialAccessRule.RuleEffect.valueOf(parts[0].trim().toUpperCase(Locale.ROOT));
        DimensionId dim = new DimensionId(Integer.parseInt(parts[1].trim()));
        BlockPos3 min = parsePos(parts[2].trim());
        BlockPos3 max = parsePos(parts[3].trim());
        String endpoint = parts[4].trim();
        Set<AccessCapability> caps = parseCapabilities(parts[5].trim());
        return new SpatialAccessRule(
            ruleId,
            dim,
            effect,
            min,
            max,
            endpoint.isEmpty() ? null : endpoint,
            caps);
    }

    private static BlockPos3 parsePos(String raw) {
        String[] xyz = raw.split(",", -1);
        if (xyz.length != 3) {
            throw new IllegalArgumentException("Expected x,y,z position, got '" + raw + "'");
        }
        return new BlockPos3(
            Integer.parseInt(xyz[0].trim()),
            Integer.parseInt(xyz[1].trim()),
            Integer.parseInt(xyz[2].trim()));
    }

    private static Set<AccessCapability> parseCapabilities(String raw) {
        if ("ALL".equalsIgnoreCase(raw)) {
            return EnumSet.allOf(AccessCapability.class);
        }
        EnumSet<AccessCapability> caps = EnumSet.noneOf(AccessCapability.class);
        String[] tokens = raw.split("\\|", -1);
        for (String token : tokens) {
            String clean = token.trim().toUpperCase(Locale.ROOT);
            caps.add(AccessCapability.valueOf(clean));
        }
        return caps;
    }

    private static String formatPos(BlockPos3 pos) {
        return pos.x() + "," + pos.y() + "," + pos.z();
    }

    private static String formatCapabilities(Set<AccessCapability> caps) {
        if (caps.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (AccessCapability cap : caps) {
            if (sb.length() > 0) {
                sb.append('|');
            }
            sb.append(cap.name());
        }
        return sb.toString();
    }
}
