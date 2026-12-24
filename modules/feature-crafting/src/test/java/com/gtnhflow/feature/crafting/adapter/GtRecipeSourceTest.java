package com.gtnhflow.feature.crafting.adapter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

import org.junit.jupiter.api.Test;

import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsEvent;

class GtRecipeSourceTest {

    @Test
    void optionalModAbsentOnTestClasspathDisablesOnlyThisSource() {
        List<DiagnosticsEvent> events = new ArrayList<>();
        assertFalse(new GtRecipeSource().snapshot(1000, events::add).isPresent());
        assertEquals("RECIPE_SOURCE_UNAVAILABLE", events.get(0).reasonCode());
    }

    @Test
    void refusesWorkerBeforeAccessingMod() {
        GtRecipeSource source = new GtRecipeSource();
        CompletionException failure = assertThrows(CompletionException.class,
            () -> CompletableFuture.runAsync(() -> source.snapshot(10, event -> { throw new AssertionError(); })).join());
        assertEquals(IllegalStateException.class, failure.getCause().getClass());
    }
}
