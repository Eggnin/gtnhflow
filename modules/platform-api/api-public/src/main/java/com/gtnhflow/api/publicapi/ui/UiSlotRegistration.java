package com.gtnhflow.api.publicapi.ui;

import java.util.Objects;

/**
 * Immutable slot registration descriptor submitted to {@link UiSlotRegistry}.
 */
public final class UiSlotRegistration {

    private final UiEntryKey key;
    private final UiSlotKind slotKind;
    private final String titleKey;
    private final int sortOrder;
    private final UiViewFactory viewFactory;

    public UiSlotRegistration(
        UiEntryKey key,
        UiSlotKind slotKind,
        String titleKey,
        int sortOrder,
        UiViewFactory viewFactory) {
        this.key = Objects.requireNonNull(key, "key");
        this.slotKind = Objects.requireNonNull(slotKind, "slotKind");
        this.titleKey = requireNonBlank(titleKey, "titleKey");
        this.sortOrder = sortOrder;
        this.viewFactory = Objects.requireNonNull(viewFactory, "viewFactory");
    }

    public UiEntryKey key() {
        return key;
    }

    public UiSlotKind slotKind() {
        return slotKind;
    }

    public String titleKey() {
        return titleKey;
    }

    public int sortOrder() {
        return sortOrder;
    }

    public UiViewFactory viewFactory() {
        return viewFactory;
    }

    private static String requireNonBlank(String value, String name) {
        Objects.requireNonNull(value, name);
        String trimmed = value.trim();
        if (trimmed.isEmpty()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return trimmed;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof UiSlotRegistration)) {
            return false;
        }
        UiSlotRegistration other = (UiSlotRegistration) o;
        return sortOrder == other.sortOrder
            && key.equals(other.key)
            && slotKind == other.slotKind
            && titleKey.equals(other.titleKey)
            && viewFactory.equals(other.viewFactory);
    }

    @Override
    public int hashCode() {
        return Objects.hash(key, slotKind, titleKey, sortOrder, viewFactory);
    }

    @Override
    public String toString() {
        return "UiSlotRegistration{key=" + key + ", slot=" + slotKind + ", order=" + sortOrder + "}";
    }
}
