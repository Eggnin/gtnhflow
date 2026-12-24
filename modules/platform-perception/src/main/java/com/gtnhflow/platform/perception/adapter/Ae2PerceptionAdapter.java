package com.gtnhflow.platform.perception.adapter;

import java.util.Optional;

import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.World;
import net.minecraftforge.common.util.ForgeDirection;

import com.gtnhflow.api.publicapi.model.BlockPos3;

import appeng.api.implementations.tiles.IMEChest;
import appeng.api.parts.IPart;
import appeng.api.storage.ITerminalHost;
import appeng.parts.reporting.AbstractPartTerminal;
import appeng.tile.networking.TileCableBus;

/**
 * Isolated instance-scoped AE2 perception adapter (GTNH 2.9.2 AE2 rv3-beta).
 *
 * <p>Identifies ME terminal cable-bus blocks and adjacent ME Storage Bus attachments. Because AE2
 * clients do not receive authoritative server grid IDs on cable buses, {@link #provenNetworkId}
 * returns empty whenever network identity cannot be positively proven so unknown networks are
 * never blindly merged or summed (specs/platform-perception.md §3.1).
 */
public final class Ae2PerceptionAdapter {

    public static final String ADAPTER_ID = "ae2";

    private final OptionalBridge<LiveAe2Bridge> bridge;

    public Ae2PerceptionAdapter() {
        bridge = new OptionalBridge<>(ADAPTER_ID, "appliedenergistics2", LiveAe2Bridge::new);
    }

    public PerceptionAdapterStatus status() {
        return bridge.status();
    }

    public boolean isAvailable() {
        return status().available();
    }

    public boolean isTerminalHost(TileEntity te) {
        return terminalToken(te) != 0L;
    }

    public Optional<com.gtnhflow.api.publicapi.model.BlockFace> terminalSide(TileEntity tile) {
        return bridge.read(live -> live.side(tile), Optional.empty());
    }

    long terminalToken(TileEntity tile) {
        return tile == null || tile.isInvalid() ? 0L : bridge.read(live -> live.terminalToken(tile), 0L);
    }

    /**
     * Returns a proven AE2 network identifier ONLY if client-side inspection can positively prove
     * grid identity; otherwise returns empty to prevent unsound cross-terminal merging or summing.
     */
    public Optional<String> provenNetworkId(TileEntity te) {
        // Pure client TileCableBus instances do not have an authoritative server IGrid identity.
        return Optional.empty();
    }

    /**
     * Checks whether any loaded immediate neighbor of {@code pos} carries an AE2 Storage Bus part
     * pointing toward {@code pos}, indicating that this container's stock may also appear inside an
     * AE2 terminal view.
     */
    public boolean hasAdjacentStorageBus(World world, BlockPos3 pos) {
        if (!isAvailable() || world == null || pos == null) {
            return false;
        }
        return bridge.read(live -> live.detectAdjacentStorageBus(world, pos), false);
    }

    private static final class LiveAe2Bridge {

        private final ComponentIdentities identities = new ComponentIdentities();

        private LiveAe2Bridge() {
            TileCableBus.class.getName();
            AbstractPartTerminal.class.getName();
        }

        private long terminalToken(TileEntity te) {
            // Binding the concrete powered tile would also load optional power integrations.
            if (te instanceof IMEChest && te instanceof ITerminalHost) {
                return identities.token(0, te);
            }
            if (!(te instanceof TileCableBus)) {
                return 0L;
            }
            TileCableBus bus = (TileCableBus) te;
            long token = 0L;
            for (ForgeDirection side : ForgeDirection.VALID_DIRECTIONS) {
                IPart part = bus.getPart(side);
                if (part instanceof AbstractPartTerminal) {
                    // A temporary VIEW grant is block-scoped. Never extend it to a second port.
                    if (token != 0L) return 0L;
                    token = identities.token(side.ordinal() + 1, part);
                }
            }
            return token;
        }

        private Optional<com.gtnhflow.api.publicapi.model.BlockFace> side(TileEntity tile) {
            if (tile instanceof TileCableBus && terminalToken(tile) != 0L) {
                for (ForgeDirection side : ForgeDirection.VALID_DIRECTIONS) {
                    if (((TileCableBus)tile).getPart(side) instanceof AbstractPartTerminal) {
                        return Optional.of(com.gtnhflow.api.publicapi.model.BlockFace.values()[side.ordinal()]);
                    }
                }
            }
            return Optional.empty();
        }

        private boolean detectAdjacentStorageBus(World world, BlockPos3 pos) {
            for (ForgeDirection dir : ForgeDirection.VALID_DIRECTIONS) {
                int nx = pos.x() + dir.offsetX;
                int ny = pos.y() + dir.offsetY;
                int nz = pos.z() + dir.offsetZ;
                if (!Mc1710WorldProbeAccess.loaded(world, nx, nz)) {
                    continue;
                }
                TileEntity neighbor = world.getTileEntity(nx, ny, nz);
                if (!(neighbor instanceof TileCableBus)) {
                    continue;
                }
                IPart facingBack = ((TileCableBus) neighbor).getPart(dir.getOpposite());
                if (facingBack != null && facingBack.getClass().getSimpleName().contains("StorageBus")) {
                    return true;
                }
            }
            return false;
        }
    }
}
