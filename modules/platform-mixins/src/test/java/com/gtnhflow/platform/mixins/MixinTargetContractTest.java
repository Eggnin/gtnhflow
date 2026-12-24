package com.gtnhflow.platform.mixins;

import java.io.InputStream;
import java.lang.reflect.Method;
import java.util.concurrent.atomic.AtomicInteger;

import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityClientPlayerMP;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.network.NetHandlerPlayClient;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.inventory.Container;
import net.minecraft.network.NetHandlerPlayServer;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.network.Packet;
import net.minecraft.network.play.server.S23PacketBlockChange;
import net.minecraft.network.play.server.S24PacketBlockAction;
import net.minecraft.network.play.server.S2DPacketOpenWindow;
import net.minecraft.network.play.server.S2FPacketSetSlot;
import net.minecraft.network.play.server.S30PacketWindowItems;
import net.minecraft.network.play.server.S32PacketConfirmTransaction;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.spongepowered.asm.lib.ClassReader;
import org.spongepowered.asm.lib.Opcodes;
import org.spongepowered.asm.lib.Type;
import org.spongepowered.asm.lib.tree.AbstractInsnNode;
import org.spongepowered.asm.lib.tree.ClassNode;
import org.spongepowered.asm.lib.tree.FieldInsnNode;
import org.spongepowered.asm.lib.tree.MethodInsnNode;
import org.spongepowered.asm.lib.tree.MethodNode;
import org.spongepowered.asm.lib.tree.VarInsnNode;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.gtnhflow.api.internal.hook.TelemetryHookDecision;
import com.gtnhflow.platform.mixins.early.MixinClientScreen;
import com.gtnhflow.platform.mixins.early.MixinEntityClientPlayerMP;
import com.gtnhflow.platform.mixins.early.MixinNetHandlerPlayClient;
import com.gtnhflow.platform.mixins.late.storage.MixinTerminalInventoryUpdate;
import com.gtnhflow.platform.mixins.late.waila.MixinWailaMessage0x02TENBTData;
import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;

import cpw.mods.fml.common.Mod;
import mcp.mobius.waila.Waila;
import mcp.mobius.waila.api.impl.DataAccessorCommon;
import mcp.mobius.waila.network.Message0x02TENBTData;

/** Optional injection must still match the pinned client. Inspect class files without starting the game. */
final class MixinTargetContractTest {

    @Test
    void clientTargetsResolveInPatchedMcAndInBothGeneratedRefmapContexts() throws Exception {
        JsonObject refmap = new Gson().fromJson(
            MixinLoaderAndConfigTest.readResource("/mixins.gtnhflow.refmap.json"), JsonObject.class);
        JsonObject mappings = refmap.getAsJsonObject("mappings");
        Assertions.assertEquals(mappings, refmap.getAsJsonObject("data").getAsJsonObject("searge"));
        Assertions.assertEquals(3, mappings.entrySet().size());

        Inject display = MixinClientScreen.class.getDeclaredMethod("gtnhflow$onDisplayGuiScreen",
            GuiScreen.class, CallbackInfo.class).getAnnotation(Inject.class);
        assertTarget(mappings, MixinClientScreen.class, Minecraft.class, display, "func_147108_a", "FIELD");
        At write = display.at()[0];
        Assertions.assertEquals(Opcodes.PUTFIELD, write.opcode());
        Assertions.assertEquals(0, write.ordinal());
        String screenMixin = Type.getInternalName(MixinClientScreen.class);
        Assertions.assertEquals("Lnet/minecraft/client/Minecraft;field_71462_r:Lnet/minecraft/client/gui/GuiScreen;",
            mappings.getAsJsonObject(screenMixin).get(write.target()).getAsString());
        String shadows = MixinLoaderAndConfigTest.readResource("/mixins.gtnhflow.srg");
        Assertions.assertTrue(shadows.contains("FD: " + screenMixin + "/currentScreen " + screenMixin + "/field_71462_r"));
        Assertions.assertTrue(shadows.contains("FD: " + screenMixin + "/thePlayer " + screenMixin + "/field_71439_g"));

        Inject close = MixinEntityClientPlayerMP.class.getDeclaredMethod("gtnhflow$onCloseScreenNoPacket",
            CallbackInfo.class).getAnnotation(Inject.class);
        assertTarget(mappings, MixinEntityClientPlayerMP.class, EntityClientPlayerMP.class,
            close, "func_92015_f", "HEAD");
        assertPacketTarget(mappings, "onOutgoingPacket", Packet.class, "func_147297_a", "HEAD");
        assertPacketTarget(mappings, "onOpenWindow", S2DPacketOpenWindow.class, "func_147265_a", "RETURN");
        assertPacketTarget(mappings, "onWindowItems", S30PacketWindowItems.class, "func_147241_a", "HEAD");
        assertPacketTarget(mappings, "afterBlockChange", S23PacketBlockChange.class, "func_147234_a", "RETURN");
        assertPacketTarget(mappings, "afterBlockAction", S24PacketBlockAction.class, "func_147261_a", "RETURN");
        assertPacketTarget(mappings, "onSetSlot", S2FPacketSetSlot.class, "func_147266_a", "HEAD");
        assertAppliedTarget(mappings, "afterWindowItems", S30PacketWindowItems.class, "func_147241_a",
            "func_75131_a", -1, 2);
        assertAppliedTarget(mappings, "afterInventorySlot", S2FPacketSetSlot.class, "func_147266_a",
            "func_75141_a", -1, 2);
        assertAppliedTarget(mappings, "afterSetSlot", S2FPacketSetSlot.class, "func_147266_a",
            "func_70437_b", -1, 1);
        assertPacketTarget(mappings, "onConfirmTransaction", S32PacketConfirmTransaction.class, "func_147239_a", "RETURN");
    }

    private static void assertAppliedTarget(JsonObject mappings, String callback, Class<?> packet,
        String srg, String targetSrg, int ordinal, int calls) throws Exception {
        assertPacketTarget(mappings, callback, packet, srg, "INVOKE");
        Inject inject = MixinNetHandlerPlayClient.class.getDeclaredMethod("gtnhflow$" + callback,
            packet, CallbackInfo.class).getAnnotation(Inject.class);
        At at = inject.at()[0];
        Assertions.assertEquals(At.Shift.AFTER, at.shift());
        Assertions.assertEquals(ordinal, at.ordinal());
        String mixin = Type.getInternalName(MixinNetHandlerPlayClient.class);
        Assertions.assertTrue(mappings.getAsJsonObject(mixin).get(at.target()).getAsString().contains(";" + targetSrg + "("));
        int count = 0;
        for (AbstractInsnNode instruction : target(NetHandlerPlayClient.class, inject.method()[0]).instructions) {
            if (instruction instanceof MethodInsnNode) {
                MethodInsnNode call = (MethodInsnNode) instruction;
                if (at.target().equals("L" + call.owner + ";" + call.name + call.desc)) count++;
            }
        }
        Assertions.assertEquals(calls, count);
    }

    private static void assertPacketTarget(JsonObject mappings, String callback, Class<?> packet, String srg,
        String location) throws Exception {
        Inject inject = MixinNetHandlerPlayClient.class.getDeclaredMethod("gtnhflow$" + callback,
            packet, CallbackInfo.class).getAnnotation(Inject.class);
        assertTarget(mappings, MixinNetHandlerPlayClient.class, NetHandlerPlayClient.class,
            inject, srg, location);
    }

    @Test
    void chestDisplayPrecedesTheFirstWindowIdWriteInPatchedClient() throws Exception {
        MethodNode open = target(NetHandlerPlayClient.class,
            "handleOpenWindow(Lnet/minecraft/network/play/server/S2DPacketOpenWindow;)V");
        boolean displayed = false;
        for (AbstractInsnNode insn : open.instructions) {
            if (insn instanceof MethodInsnNode && "displayGUIChest".equals(((MethodInsnNode) insn).name)) {
                displayed = true;
            }
            if (insn.getOpcode() == Opcodes.PUTFIELD && "windowId".equals(((FieldInsnNode) insn).name)) {
                Assertions.assertTrue(displayed);
                return;
            }
        }
        Assertions.fail("Missing windowId assignment");
    }

    @Test
    void patchedServerSendsWindowAndContentsInsideTheUseBeforeBothBlockCorrections() throws Exception {
        assertCallOrder(NetHandlerPlayServer.class,
            "processPlayerBlockPlacement(Lnet/minecraft/network/play/client/C08PacketPlayerBlockPlacement;)V",
            "activateBlockOrUseItem", "S23PacketBlockChange.<init>", "sendPacket", "S23PacketBlockChange.<init>",
            "sendPacket");
        assertCallOrder(EntityPlayerMP.class, "displayGUIChest(Lnet/minecraft/inventory/IInventory;)V",
            "S2DPacketOpenWindow.<init>", "sendPacket", "ContainerChest.<init>", "addCraftingToCrafters");
        assertCallOrder(Container.class, "addCraftingToCrafters(Lnet/minecraft/inventory/ICrafting;)V",
            "sendContainerAndContentsToPlayer", "detectAndSendChanges");
        assertCallOrder(EntityPlayerMP.class,
            "sendContainerAndContentsToPlayer(Lnet/minecraft/inventory/Container;Ljava/util/List;)V",
            "S30PacketWindowItems.<init>", "sendPacket", "S2FPacketSetSlot.<init>", "sendPacket");
    }

    private static void assertCallOrder(Class<?> owner, String method, String... order) throws Exception {
        int next = 0;
        for (AbstractInsnNode instruction : target(owner, method).instructions) {
            if (!(instruction instanceof MethodInsnNode)) continue;
            MethodInsnNode call = (MethodInsnNode) instruction;
            String name = "<init>".equals(call.name) ? call.owner.substring(call.owner.lastIndexOf('/') + 1)
                + "." + call.name : call.name;
            if (order[next].equals(name) && ++next == order.length) return;
        }
        Assertions.fail(method + " missing " + order[next]);
    }

    @Test
    void forgeCancellationReturnsAndReplacementUpdatesArgumentBeforeOnlyScreenWrite() throws Exception {
        MethodNode display = target(Minecraft.class, "displayGuiScreen(Lnet/minecraft/client/gui/GuiScreen;)V");
        int cancelledReturn = -1;
        int replacement = -1;
        int writes = 0;
        int focusChanges = 0;
        for (AbstractInsnNode insn : display.instructions) {
            if (insn instanceof MethodInsnNode && "setIngameNotInFocus".equals(((MethodInsnNode)insn).name)) {
                Assertions.assertEquals(1, writes, "the cancellable screen write must precede mouse release");
                focusChanges++;
            }
            if (insn.getOpcode() == Opcodes.RETURN && writes == 0) {
                cancelledReturn = display.instructions.indexOf(insn);
            }
            if (insn instanceof FieldInsnNode) {
                FieldInsnNode field = (FieldInsnNode) insn;
                if (field.getOpcode() == Opcodes.GETFIELD && field.owner.endsWith("/GuiOpenEvent")
                    && "gui".equals(field.name)) {
                    replacement = display.instructions.indexOf(insn);
                    Assertions.assertEquals(Opcodes.ASTORE, insn.getNext().getOpcode());
                    Assertions.assertEquals(1, ((VarInsnNode) insn.getNext()).var);
                }
                if (field.getOpcode() == Opcodes.PUTFIELD && "currentScreen".equals(field.name)) {
                    Assertions.assertTrue(cancelledReturn >= 0 && replacement > cancelledReturn);
                    writes++;
                }
            }
        }
        Assertions.assertEquals(1, writes);
        Assertions.assertEquals(1, focusChanges);
    }

    @Test
    void terminalUpdateInterceptsOnlyTheLocalScreenReferenceBeforePostUpdate() throws Exception {
        ModifyVariable hook = MixinTerminalInventoryUpdate.class
            .getDeclaredMethod("gtnhflow$inventoryReceiver", GuiScreen.class).getAnnotation(ModifyVariable.class);
        Assertions.assertEquals("STORE", hook.at().value());
        Assertions.assertEquals(0, hook.ordinal());
        Assertions.assertEquals(0, hook.require());
        Assertions.assertFalse(hook.remap());
        ClassNode packet = new ClassNode();
        try (InputStream bytes = getClass().getResourceAsStream("/appeng/core/sync/packets/PacketMEInventoryUpdate.class")) {
            Assertions.assertNotNull(bytes);
            new ClassReader(bytes).accept(packet, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        }
        MethodNode method = packet.methods.stream().filter(m -> hook.method()[0].equals(m.name))
            .findFirst().orElseThrow(AssertionError::new);
        int slot = -1;
        boolean loaded = false;
        for (AbstractInsnNode insn : method.instructions) {
            if (insn instanceof FieldInsnNode && "currentScreen".equals(((FieldInsnNode) insn).name)) {
                Assertions.assertEquals(Opcodes.GETFIELD, insn.getOpcode());
                Assertions.assertEquals(Opcodes.ASTORE, insn.getNext().getOpcode());
                slot = ((VarInsnNode) insn.getNext()).var;
            }
            if (insn.getOpcode() == Opcodes.ALOAD && ((VarInsnNode) insn).var == slot) loaded = true;
            if (insn instanceof MethodInsnNode) {
                MethodInsnNode call = (MethodInsnNode) insn;
                if (call.owner.endsWith("/GuiMEMonitorable") && "postUpdate".equals(call.name)) {
                    Assertions.assertTrue(loaded);
                    return;
                }
            }
        }
        Assertions.fail("AE2 monitor update no longer uses the GUI receiver");
    }

    @Test
    void wailaWrapsOnlyTheTypedHandlersSingleHudWrite() throws Exception {
        Mod mod = Waila.class.getAnnotation(Mod.class);
        Assertions.assertEquals(GtnhFlowLateMixinLoader.WAILA_MOD_ID, mod.modid());
        Assertions.assertEquals(GtnhFlowLateMixinLoader.WAILA_VERSION, mod.version());
        WrapWithCondition wrap = hudHandler().getAnnotation(WrapWithCondition.class);
        Assertions.assertEquals(0, wrap.require());
        Assertions.assertFalse(wrap.remap());
        Assertions.assertEquals("INVOKE", wrap.at()[0].value());
        Assertions.assertEquals(0, wrap.at()[0].ordinal());
        MethodNode method = target(Message0x02TENBTData.class, wrap.method()[0]);
        Assertions.assertEquals(0, method.access & (Opcodes.ACC_BRIDGE | Opcodes.ACC_STATIC));
        int writes = 0;
        for (AbstractInsnNode insn : method.instructions) {
            if (insn.getOpcode() == Opcodes.INVOKEVIRTUAL) {
                MethodInsnNode call = (MethodInsnNode) insn;
                String selector = "L" + call.owner + ";" + call.name + call.desc;
                if (wrap.at()[0].target().equals(selector)) {
                    writes++;
                }
            }
        }
        Assertions.assertEquals(1, writes);
        Assertions.assertEquals(void.class, DataAccessorCommon.class.getMethod("setNBTData", NBTTagCompound.class)
            .getReturnType());
    }

    @Test
    void actualConditionAllowsUnboundInvalidExceptionalAndPassivePackets() throws Exception {
        Method handler = hudHandler();
        handler.setAccessible(true);
        Object mixin = new MixinWailaMessage0x02TENBTData() {};
        NBTTagCompound packet = new NBTTagCompound();
        packet.setInteger("WailaX", 0);
        packet.setInteger("WailaY", 64);
        packet.setInteger("WailaZ", -3);
        packet.setString("WailaID", "tile");
        AtomicInteger failures = new AtomicInteger();
        PlatformMixinHookBinding binding = new PlatformMixinHookBinding(event -> failures.incrementAndGet());
        try {
            Assertions.assertEquals(Boolean.TRUE, handler.invoke(mixin, null, packet));
            binding.bindTelemetryHook(payload -> TelemetryHookDecision.PASS_THROUGH);
            Assertions.assertEquals(Boolean.TRUE, handler.invoke(mixin, null, packet));
            binding.bindTelemetryHook(payload -> TelemetryHookDecision.SUPPRESS_HUD_UPDATE);
            Assertions.assertEquals(Boolean.FALSE, handler.invoke(mixin, null, packet));
            Assertions.assertEquals(Boolean.TRUE, handler.invoke(mixin, null, new NBTTagCompound()));
            binding.bindTelemetryHook(payload -> { throw new IllegalArgumentException(); });
            Assertions.assertEquals(Boolean.TRUE, handler.invoke(mixin, null, packet));
            Assertions.assertEquals(2, failures.get());
        } finally {
            binding.unbindAll();
        }
    }

    @Test
    void terminalPacketAppliesBothEmptyAndOccupiedHandsOnTheClient() throws Exception {
        ClassNode packet = new ClassNode();
        try (InputStream bytes = getClass().getResourceAsStream("/appeng/core/sync/packets/PacketInventoryAction.class")) {
            Assertions.assertNotNull(bytes);
            new ClassReader(bytes).accept(packet, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        }
        Assertions.assertTrue(packet.fields.stream().anyMatch(f -> "action".equals(f.name)
            && "Lappeng/helpers/InventoryAction;".equals(f.desc) && (f.access & Opcodes.ACC_FINAL) != 0));
        MethodNode client = packet.methods.stream().filter(m -> "clientPacketData".equals(m.name))
            .findFirst().orElseThrow(AssertionError::new);
        int writes = 0;
        boolean updateHand = false;
        for (AbstractInsnNode instruction : client.instructions) {
            if (instruction instanceof FieldInsnNode) {
                FieldInsnNode field = (FieldInsnNode) instruction;
                updateHand |= "appeng/helpers/InventoryAction".equals(field.owner) && "UPDATE_HAND".equals(field.name);
            } else if (instruction instanceof MethodInsnNode) {
                MethodInsnNode call = (MethodInsnNode) instruction;
                if ("net/minecraft/entity/player/InventoryPlayer".equals(call.owner)
                    && "setItemStack".equals(call.name)) writes++;
            }
        }
        Assertions.assertTrue(updateHand);
        Assertions.assertEquals(2, writes);
    }

    private static Method hudHandler() throws Exception {
        return MixinWailaMessage0x02TENBTData.class.getDeclaredMethod("gtnhflow$allowHudWrite",
            DataAccessorCommon.class, NBTTagCompound.class);
    }

    private static void assertTarget(JsonObject mappings, Class<?> mixin, Class<?> owner,
        Inject inject, String srgName, String at) throws Exception {
        Assertions.assertEquals(mixin == MixinClientScreen.class, inject.cancellable());
        Assertions.assertEquals(0, inject.require());
        Assertions.assertEquals(at, inject.at()[0].value());
        String selector = inject.method()[0];
        MethodNode method = target(owner, selector);
        String mapped = "L" + Type.getInternalName(owner) + ";" + srgName + method.desc;
        Assertions.assertEquals(mapped, mappings.getAsJsonObject(Type.getInternalName(mixin)).get(selector).getAsString());
    }

    private static MethodNode target(Class<?> owner, String selector) throws Exception {
        ClassNode node = new ClassNode();
        try (InputStream bytes = owner.getResourceAsStream("/" + Type.getInternalName(owner) + ".class")) {
            Assertions.assertNotNull(bytes);
            new ClassReader(bytes).accept(node, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        }
        return node.methods.stream().filter(method -> selector.equals(method.name + method.desc)).findFirst()
            .orElseThrow(() -> new AssertionError(owner.getName() + "." + selector));
    }
}
