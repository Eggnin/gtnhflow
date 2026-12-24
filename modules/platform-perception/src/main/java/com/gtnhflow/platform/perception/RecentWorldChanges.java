package com.gtnhflow.platform.perception;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

import com.gtnhflow.api.publicapi.model.BlockPos3;

/**
 * Client-thread receipt checks for one session. A packet can be timestamped on Netty before
 * a replacement but enqueued afterwards, even at a coordinate never resolved by perception.
 */
final class RecentWorldChanges {

    private static final int MAX_BLOCKS = 4096;
    private static final int MAX_CHUNKS = 1024;
    private final Map<BlockPos3, Long> blocks = new LinkedHashMap<>(16, 0.75f, true);
    private final Map<Long, Long> chunks = new LinkedHashMap<>(16, 0.75f, true);
    // Keep conservative timestamps for evicted chunks. A collision can reject an old
    // packet, but eviction must never turn a known replacement into a fresh observation.
    private final long[] overflow = new long[1024];

    RecentWorldChanges() {
        clear();
    }

    void clear() {
        blocks.clear();
        chunks.clear();
        Arrays.fill(overflow, Long.MIN_VALUE);
    }

    void blockChanged(BlockPos3 pos, long now) {
        blocks.put(pos, now);
        if (blocks.size() > MAX_BLOCKS) {
            BlockPos3 oldest = blocks.keySet().iterator().next();
            chunkChanged(oldest.x() >> 4, oldest.z() >> 4, blocks.remove(oldest));
        }
    }

    void chunkChanged(int x, int z, long now) {
        chunks.merge(chunkKey(x, z), now, Math::max);
        if (chunks.size() > MAX_CHUNKS) {
            long oldest = chunks.keySet().iterator().next();
            int index = bucket(oldest);
            overflow[index] = Math.max(overflow[index], chunks.remove(oldest));
        }
    }

    boolean changedSince(BlockPos3 pos, long receipt) {
        long chunk = chunkKey(pos.x() >> 4, pos.z() >> 4);
        return blocks.getOrDefault(pos, Long.MIN_VALUE) >= receipt
            || chunks.getOrDefault(chunk, Long.MIN_VALUE) >= receipt
            || overflow[bucket(chunk)] >= receipt;
    }

    private static long chunkKey(int x, int z) {
        return ((long) x << 32) | (z & 0xffffffffL);
    }

    private static int bucket(long chunk) {
        return ((int) (chunk >> 32) * 31 + (int) chunk) & 1023;
    }
}
