package com.gtnhflow.platform.perception.adapter;

import java.util.function.Function;
import java.util.function.Supplier;

import cpw.mods.fml.common.Loader;

/** Client-thread binding. A missing signature disables only its adapter, including late linkage errors. */
final class OptionalBridge<T> {

    private final String id;
    private T delegate;
    private PerceptionAdapterStatus status;

    OptionalBridge(String id, String modId, Supplier<T> factory) {
        this.id = id;
        try {
            if (!Loader.isModLoaded(modId)) {
                status = PerceptionAdapterStatus.unavailable(id, "MOD_NOT_LOADED", "未加载可选模组 " + modId);
                return;
            }
            delegate = factory.get();
            status = PerceptionAdapterStatus.available(id, modId);
        } catch (LinkageError | RuntimeException ex) {
            disable(ex, "ADAPTER_INIT_FAILED");
        }
    }

    PerceptionAdapterStatus status() {
        return status;
    }

    <R> R read(Function<T, R> reader, R unavailable) {
        if (delegate == null) {
            return unavailable;
        }
        try {
            return reader.apply(delegate);
        } catch (LinkageError | RuntimeException ex) {
            disable(ex, "ADAPTER_READ_FAILED");
            return unavailable;
        }
    }

    boolean send(Function<T, Boolean> sender) {
        if (delegate == null) {
            return false;
        }
        try {
            return sender.apply(delegate);
        } catch (LinkageError | RuntimeException ex) {
            disable(ex, "ADAPTER_SEND_FAILED");
            throw ex;
        }
    }

    private void disable(Throwable failure, String reason) {
        delegate = null;
        status = PerceptionAdapterStatus.unavailable(id,
            failure instanceof LinkageError ? "ADAPTER_SIGNATURE_MISMATCH" : reason,
            failure.getClass().getSimpleName() + ": " + failure.getMessage());
    }
}
