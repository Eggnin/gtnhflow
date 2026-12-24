package com.gtnhflow.platform.motor.container;

import java.util.BitSet;
import java.util.List;

import com.gtnhflow.api.publicapi.model.BlockFace;
import com.gtnhflow.api.publicapi.model.BlockPos3;
import com.gtnhflow.api.publicapi.model.SlotPresence;
import com.gtnhflow.api.publicapi.model.SlotSnapshot;

/**
 * A single 1.7.10 block-use response. S2D has no position. The server sends the window and
 * initial contents inside activateBlockOrUseItem, then the S23 pair (clicked block, neighbour
 * in the clicked direction). That pair is sent even on denial. The independent lid events
 * must also report a new, exclusive user for every physical half before we can use the GUI.
 * This is correlation under the vanilla handler contract, not a position field on S2D.
 * No observation is kept across attempts, and an unexpected packet cannot restart this sequence.
 */
public final class ChestOpenSequence {
    private enum Phase { USE, DISPLAY, WINDOW, CONTENTS, CURSOR, SLOTS, NEIGHBOUR, LIDS, READY, FAILED }

    private final BlockPos3 target;
    private final BlockPos3 partner;
    private final BlockFace face;
    private final int block;
    private final int metadata;
    private final int size;
    private final BitSet echoed = new BitSet();
    private Phase phase = Phase.USE;
    private long last = Long.MIN_VALUE;
    private int id;
    private BlockPos3 returned;
    private boolean primaryOpen;
    private boolean partnerOpen;

    public ChestOpenSequence(BlockPos3 target, BlockPos3 partner, BlockFace face, int block, int metadata) {
        if (target == null || face == null || block <= 0 || partner != null
            && (target.y() != partner.y() || target.manhattanDistanceTo(partner) != 1)) {
            throw new IllegalArgumentException("无效的箱体或开窗面");
        }
        this.target = target;
        this.partner = partner;
        this.face = face;
        this.block = block;
        this.metadata = metadata;
        size = partner == null ? 27 : 54;
    }

    private void accept(boolean valid, Phase next, long now) {
        phase = valid && phase != Phase.FAILED && now >= last ? next : Phase.FAILED;
        last = now;
    }

    void use(BlockPos3 pos, int side, long now) {
        accept(phase == Phase.USE && target.equals(pos) && side == face.ordinal(), Phase.DISPLAY, now);
    }

    void display(int initialId, long now) {
        accept(phase == Phase.DISPLAY && initialId == 0, Phase.WINDOW, now);
    }

    void window(int windowId, int type, int slots, boolean live, long now) {
        accept(phase == Phase.WINDOW && live && windowId > 0 && windowId <= 100 && type == 0 && slots == size,
            Phase.CONTENTS, now);
        id = windowId;
    }

    void contents(int windowId, int count, long now) {
        accept(phase == Phase.CONTENTS && id == windowId && count == size + 36, Phase.CURSOR, now);
    }

    void cursor(boolean empty, long now) {
        accept(phase == Phase.CURSOR && empty, Phase.SLOTS, now);
    }

    void slot(int windowId, int slot, long now) {
        // Container.addCraftingToCrafters calls detectAndSendChanges in increasing slot order.
        accept(phase == Phase.SLOTS && windowId == id && slot >= echoed.length() && slot < size + 36, Phase.SLOTS, now);
        if (!failed()) echoed.set(slot);
    }

    void blockState(BlockPos3 pos, int receivedBlock, int meta, long now) {
        if (phase == Phase.SLOTS) {
            accept(target.equals(pos) && receivedBlock == block && metadata == meta, Phase.NEIGHBOUR, now);
            if (!failed()) returned = pos;
        } else if (phase == Phase.NEIGHBOUR) {
            accept(target.offset(face).equals(pos), Phase.LIDS, now);
        } else if (target.equals(pos) || pos.equals(partner) || target.offset(face).equals(pos)) {
            phase = Phase.FAILED;
        }
    }

    void blockAction(BlockPos3 pos, int receivedBlock, int action, int users, long now) {
        boolean first = target.equals(pos);
        if (!first && !pos.equals(partner)) {
            // A competing local chest open makes an otherwise identical window ambiguous.
            if (receivedBlock == block && action == 1 && users > 0 && target.distanceSquaredTo(pos) <= 144) {
                phase = Phase.FAILED;
            }
            return;
        }
        accept(phase == Phase.LIDS && receivedBlock == block && action == 1 && users == 1
            && !(first ? primaryOpen : partnerOpen), Phase.LIDS, now);
        if (failed()) return;
        if (first) primaryOpen = true;
        else partnerOpen = true;
        if (primaryOpen && (partner == null || partnerOpen)) phase = Phase.READY;
    }

    boolean matchesInitialSlots(List<SlotSnapshot> storage, List<SlotSnapshot> bag, long now) {
        if (phase != Phase.READY || now < last || storage.size() != size
            || !SlotDeltaVerifier.completeInventory(bag)) return false;
        BitSet present = new BitSet();
        for (int index = 0; index < size; index++) {
            SlotSnapshot slot = storage.get(index);
            if (!slot.isKnown() || slot.slotIndex() != index) return false;
            if (slot.presence() != SlotPresence.EMPTY) present.set(index);
        }
        for (SlotSnapshot slot : bag) {
            if (slot.presence() != SlotPresence.EMPTY) present.set(size + (slot.slotIndex() + 27) % 36);
        }
        return present.nextSetBit(0) >= 0 && present.nextSetBit(0) < size && present.equals(echoed);
    }

    int id() { return id; }
    int count() { return size + 36; }
    boolean failed() { return phase == Phase.FAILED; }
    public boolean awaitingWindow(int slots) { return phase == Phase.WINDOW && slots == size; }
    public BlockPos3 returnedPosition() { return phase == Phase.READY ? returned : null; }
}
