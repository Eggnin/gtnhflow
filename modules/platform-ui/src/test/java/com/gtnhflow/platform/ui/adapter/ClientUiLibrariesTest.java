package com.gtnhflow.platform.ui.adapter;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

import org.junit.jupiter.api.Test;

import com.gtnhflow.api.publicapi.ui.UiItemDrop.Source;
import com.gtnhflow.api.publicapi.model.ItemKey;
import com.gtnhflow.api.publicapi.model.NbtDigest;

class ClientUiLibrariesTest {
    @Test
    void failedProvidersAreDisabledIndependentlyAndReportedOnlyOncePerScreen() {
        List<String> failures = new ArrayList<>();
        ClientUiLibraries bridge = new ClientUiLibraries((id, error) -> failures.add(id),
            id -> "modularui2".equals(id) ? "incompatible" : null);
        ItemKey key = new ItemKey("sample:test", 0);
        assertFalse(bridge.drawItem(new ItemKey("sample:test", 1, new NbtDigest("k", "v")), 0, 0, 16));
        assertTrue(failures.isEmpty());
        for (int i = 0; i < 20; i++) {
            assertFalse(bridge.drawItem(key, 0, 0, 16));
            assertFalse(bridge.read(Source.CATALOG, 0).isPresent());
        }
        assertEquals(Arrays.asList("UI_ITEM_RENDERER_UNAVAILABLE", "UI_VIEWER_DRAG_UNAVAILABLE"), failures);
    }

    @Test
    void missingSymbolsAndWrongThreadNeverReachTheGame() {
        List<String> failures = new ArrayList<>();
        ClientUiLibraries bridge = new ClientUiLibraries((id, error) -> failures.add(id),
            id -> { throw new NoClassDefFoundError(); });
        CompletionException error = assertThrows(CompletionException.class,
            () -> CompletableFuture.supplyAsync(() -> bridge.read(Source.BOOKMARKS, 0)).join());
        assertTrue(error.getCause() instanceof IllegalStateException);
        assertTrue(failures.isEmpty());
        assertFalse(bridge.read(Source.CATALOG, 0).isPresent());
        assertEquals(1, failures.size());
    }
}
