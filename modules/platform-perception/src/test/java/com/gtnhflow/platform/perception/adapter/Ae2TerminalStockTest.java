package com.gtnhflow.platform.perception.adapter;

import static org.junit.jupiter.api.Assertions.*;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.Test;

import com.gtnhflow.api.publicapi.id.DimensionId;
import com.gtnhflow.api.publicapi.id.ResourceKey;
import com.gtnhflow.api.publicapi.id.SessionId;
import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.model.BlockPos3;
import com.gtnhflow.api.publicapi.model.FluidKey;
import com.gtnhflow.api.publicapi.model.FluidSlotSnapshot;
import com.gtnhflow.api.publicapi.model.ItemKey;
import com.gtnhflow.api.publicapi.model.NbtDigest;
import com.gtnhflow.api.publicapi.model.SlotSnapshot;

import appeng.api.storage.data.IAEFluidStack;
import appeng.api.storage.data.IAEItemStack;

final class Ae2TerminalStockTest {

    private final Ae2TerminalStock stock = new Ae2TerminalStock();
    private final Object window = new Object();
    private final List<List<SlotSnapshot>> items = new ArrayList<>();
    private final List<List<FluidSlotSnapshot>> fluids = new ArrayList<>();

    private static TargetRef target(int version) {
        DimensionId dim = new DimensionId(0);
        return new TargetRef(new SessionId("active"), dim, new BlockPos3(7, 64, 9), null, version,
            new ResourceKey("test", dim, "terminal"));
    }

    /** The real stack interfaces fail this test on mutations or reading any count other than stock. */
    private static <T> T row(Class<T> type, AtomicLong quantity) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] { type },
            (proxy, method, args) -> {
                if ("getStackSize".equals(method.getName())) return quantity.get();
                throw new AssertionError("Unexpected terminal access " + method.getName());
            }));
    }

    private void publish(List<SlotSnapshot> itemRows, List<FluidSlotSnapshot> fluidRows) {
        items.add(itemRows);
        fluids.add(fluidRows);
    }

    @Test
    void preservesLongCountsAndExactKeysAndIgnoresVirtualOrUnidentifiedRows() {
        assertTrue(stock.due(window));
        IAEItemStack first = row(IAEItemStack.class, new AtomicLong(Long.MAX_VALUE));
        IAEItemStack other = row(IAEItemStack.class, new AtomicLong(3));
        IAEItemStack virtual = row(IAEItemStack.class, new AtomicLong(0));
        IAEItemStack negative = row(IAEItemStack.class, new AtomicLong(-1));
        IAEItemStack unknown = row(IAEItemStack.class, new AtomicLong(9));
        IAEFluidStack water = row(IAEFluidStack.class, new AtomicLong(5_000_000_000L));
        ItemKey plain = new ItemKey("test:item", 7);
        ItemKey tagged = new ItemKey("test:item", 7, new NbtDigest("hash", "tag"));
        FluidKey fluid = new FluidKey("water");

        stock.sample(Arrays.asList(first, other, virtual, negative, unknown, first), Collections.singletonList(water),
            stack -> {
                assertNotSame(virtual, stack);
                assertNotSame(negative, stack);
                return stack == unknown ? Optional.empty() : Optional.of(stack == first ? plain : tagged);
            }, stack -> Optional.of(fluid), this::publish);

        assertEquals(Arrays.asList(SlotSnapshot.occupied(0, plain, Long.MAX_VALUE),
            SlotSnapshot.occupied(1, tagged, 3), SlotSnapshot.unknown(2)), items.get(0));
        assertEquals(Arrays.asList(FluidSlotSnapshot.occupied(0, fluid, 5_000_000_000L, 0),
            FluidSlotSnapshot.unknown(1)), fluids.get(0));
        assertThrows(UnsupportedOperationException.class, () -> items.get(0).clear());
    }

    @Test
    void reorderIsNotANewSampleAndLossOfAllRowsDoesNotProveAnEmptyNetwork() {
        assertTrue(stock.due(window));
        AtomicLong quantity = new AtomicLong(8);
        IAEItemStack first = row(IAEItemStack.class, quantity);
        IAEItemStack second = row(IAEItemStack.class, new AtomicLong(1));
        stock.sample(Arrays.asList(first, second), Collections.emptyList(),
            stack -> Optional.of(new ItemKey("test:item", stack == first ? 0 : 1)),
            unused -> fail(), this::publish);
        for (int i = 1; i < 10; i++) assertFalse(stock.due(window));
        assertTrue(stock.due(window));
        stock.sample(Arrays.asList(second, first), Collections.emptyList(), unused -> fail(), unused -> fail(), this::publish);
        assertEquals(1, items.size());

        quantity.set(2);
        stock.sample(Arrays.asList(first, second), Collections.emptyList(), unused -> fail(), unused -> fail(), this::publish);
        assertEquals(8, items.get(0).get(0).count());
        assertEquals(2, items.get(1).get(0).count());
        stock.sample(Collections.emptyList(), Collections.emptyList(), unused -> fail(), unused -> fail(), this::publish);
        assertEquals(Collections.singletonList(SlotSnapshot.unknown(0)), items.get(2));
        assertEquals(Collections.singletonList(FluidSlotSnapshot.unknown(0)), fluids.get(2));
        stock.unavailable(this::publish);
        assertEquals(3, items.size());
    }

    @Test
    void largeRepoDecodesInBatchesButReadsAllCountsAtPublication() {
        List<IAEItemStack> rows = new ArrayList<>();
        Map<IAEItemStack, ItemKey> decoded = new IdentityHashMap<>();
        AtomicLong count = new AtomicLong(9);
        for (int i = 0; i <= Ae2TerminalStock.KEYS_PER_TICK; i++) {
            rows.add(row(IAEItemStack.class, count));
        }
        for (int pass = 0; pass < 2; pass++) {
            assertTrue(stock.due(window));
            stock.sample(rows, Collections.emptyList(), stack -> {
                ItemKey key = new ItemKey("test:item", decoded.size());
                assertNull(decoded.put(stack, key));
                return Optional.of(key);
            }, unused -> fail(), this::publish);
            if (pass == 0) {
                assertTrue(items.isEmpty());
                assertEquals(Ae2TerminalStock.KEYS_PER_TICK, decoded.size());
                count.set(5);
            }
        }
        assertEquals(rows.size() + 1, items.get(0).size());
        assertTrue(items.get(0).stream().filter(SlotSnapshot::isKnown).allMatch(s -> s.count() == 5));
        stock.reset();
        assertTrue(stock.due(window));
        stock.unavailable(this::publish);
        assertTrue(stock.due(new Object()));
        stock.unavailable(this::publish);
        assertEquals(3, items.size());
    }

    @Test
    void theSameWindowCannotMoveItsCacheToAReplacementTargetOrWindowId() {
        VisibleInventoryWindow visible = new VisibleInventoryWindow();
        assertFalse(visible.matches(window, 0, target(1)));
        assertTrue(visible.matches(window, 7, target(1)));
        assertTrue(visible.matches(window, 7, target(1)));
        assertFalse(visible.matches(window, 7, target(2)));
        assertFalse(visible.matches(window, 7, target(1)));
        Object replacement = new Object();
        assertTrue(visible.matches(replacement, 7, target(2)));
        assertFalse(visible.matches(replacement, 8, target(2)));
    }
}
