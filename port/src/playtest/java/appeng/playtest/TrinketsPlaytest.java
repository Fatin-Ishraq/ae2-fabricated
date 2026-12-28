package appeng.playtest;

import static appeng.playtest.Ae2Playtest.closeScreen;
import static appeng.playtest.Ae2Playtest.onClient;
import static appeng.playtest.Ae2Playtest.onServer;
import static appeng.playtest.Ae2Playtest.player;
import static appeng.playtest.Ae2Playtest.screenshot;
import static appeng.playtest.Ae2Playtest.waitTicks;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

import com.mojang.blaze3d.platform.InputConstants;

import org.lwjgl.glfw.GLFW;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.GlobalPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

import dev.emi.trinkets.SurvivalTrinketSlot;

import appeng.api.config.Actionable;
import appeng.api.features.HotkeyAction;
import appeng.api.ids.AEComponents;
import appeng.api.networking.GridHelper;
import appeng.api.stacks.AEItemKey;
import appeng.blockentity.storage.DriveBlockEntity;
import appeng.core.definitions.AEBlocks;
import appeng.core.definitions.AEItems;
import appeng.core.network.serverbound.HotkeyPacket;
import appeng.integration.modules.trinkets.TrinketsIntegration;
import appeng.items.tools.powered.powersink.AEBasePoweredItem;
import appeng.me.helpers.BaseActionSource;
import appeng.menu.AEBaseMenu;
import appeng.menu.me.common.MEStorageMenu;
import appeng.platform.network.PacketDistributor;

/**
 * Uses wireless terminals and a portable cell from the hand and from the Trinkets belt and pouch slots, in creative and
 * survival mode: {@code ./gradlew runPlaytest -PwithTrinkets -PplaytestSteps=trinkets}. Moves the items by clicking in
 * the inventory screen, because creative mode lets the client decide what is in a slot. The pouch slot comes from the
 * playtest's own data, a copy of the one that Scout adds.
 */
final class TrinketsPlaytest {
    private static final Logger LOG = LoggerFactory.getLogger("AE2 Trinkets playtest");

    private static final List<String> PROBLEMS = new ArrayList<>();

    private TrinketsPlaytest() {
    }

    static void run() {
        var accessPoint = onServer(TrinketsPlaytest::buildNetwork);
        waitTicks(60);
        onServer(srv -> GridHelper.getNodeHost(srv.overworld(), accessPoint.below()).getGridNode(Direction.UP).getGrid()
                .getStorageService().getInventory().insert(AEItemKey.of(Items.COBBLESTONE), 64, Actionable.MODULATE,
                        new BaseActionSource()));

        for (var mode : List.of(GameType.CREATIVE, GameType.SURVIVAL)) {
            Map<String, ItemStack> items = onServer(srv -> {
                var result = new LinkedHashMap<String, ItemStack>();
                result.put("terminal", charged(AEItems.WIRELESS_TERMINAL.get()));
                result.put("crafting_terminal", charged(AEItems.WIRELESS_CRAFTING_TERMINAL.get()));
                result.put("portable_cell", charged(AEItems.PORTABLE_ITEM_CELL1K.get()));
                var target = GlobalPos.of(srv.overworld().dimension(), accessPoint);
                result.get("terminal").set(AEComponents.WIRELESS_LINK_TARGET, target);
                result.get("crafting_terminal").set(AEComponents.WIRELESS_LINK_TARGET, target);
                return result;
            });
            items.forEach((name, stack) -> useItem(mode, name, stack));
            swapItems(mode, items.get("terminal"), items.get("crafting_terminal"));
        }

        if (!PROBLEMS.isEmpty()) {
            throw new IllegalStateException(PROBLEMS.size() + " problems:\n" + String.join("\n", PROBLEMS));
        }
    }

    private static void useItem(GameType mode, String name, ItemStack stack) {
        var test = mode.getName() + "_" + name;
        var hotkey = name.equals("portable_cell") ? HotkeyAction.PORTABLE_ITEM_CELL : HotkeyAction.WIRELESS_TERMINAL;
        reset(mode, stack);

        onClient(mc -> {
            KeyMapping.click(InputConstants.Type.MOUSE.getOrCreate(GLFW.GLFW_MOUSE_BUTTON_RIGHT));
            return null;
        });
        waitTicks(40);
        checkOpen(test, "hand");

        for (var slotName : List.of("belt", "pouch")) {
            var accessorySlot = accessorySlot(slotName);
            openInventory();
            click(TrinketsPlaytest::isFirstHotbarSlot);
            click(accessorySlot);
            checkInSync(test, "after putting it in the " + slotName);
            closeScreen();

            pressHotkey(hotkey);
            checkOpen(test, slotName);

            openInventory();
            click(accessorySlot);
            click(TrinketsPlaytest::isFirstHotbarSlot);
            checkInSync(test, "after taking it out of the " + slotName);
            click(TrinketsPlaytest::isFirstHotbarSlot);
            click(accessorySlot);
            click(accessorySlot);
            click(TrinketsPlaytest::isFirstHotbarSlot);
            checkInSync(test, "after putting it in the " + slotName + " and taking it out in one go");
            closeScreen();

            pressHotkey(hotkey);
            checkOpen(test, "hotbar_after_" + slotName);
        }
    }

    /**
     * Swaps the terminal in the belt for another one, without closing the inventory in between.
     */
    private static void swapItems(GameType mode, ItemStack first, ItemStack second) {
        var test = mode.getName() + "_swap";
        reset(mode, first);
        openInventory();
        click(TrinketsPlaytest::isFirstHotbarSlot);
        click(accessorySlot("belt"));
        onServer(srv -> {
            player(srv).getInventory().setItem(0, second.copy());
            return null;
        });
        waitTicks(20);
        click(TrinketsPlaytest::isFirstHotbarSlot);
        click(accessorySlot("belt"));
        click(TrinketsPlaytest::isFirstHotbarSlot);
        checkInSync(test, "after swapping");
        closeScreen();
        pressHotkey(HotkeyAction.WIRELESS_TERMINAL);
        checkOpen(test, "belt");
    }

    /**
     * Leaves the player with only the given item, looking at the sky.
     */
    private static void reset(GameType mode, ItemStack stack) {
        closeScreen();
        onServer(srv -> {
            var player = player(srv);
            player.setGameMode(mode);
            player.getInventory().clearContent();
            for (var slot : player.inventoryMenu.slots) {
                if (slot instanceof SurvivalTrinketSlot) {
                    slot.set(ItemStack.EMPTY);
                }
            }
            player.getInventory().setItem(0, stack.copy());
            player.teleportTo(srv.overworld(), 0.5, srv.overworld().getMinBuildHeight() + 4, 93.5, Set.of(), 0, -90);
            return null;
        });
        onClient(mc -> {
            mc.player.getInventory().selected = 0;
            return null;
        });
        waitTicks(20);
    }

    private static void pressHotkey(String hotkey) {
        onClient(mc -> {
            PacketDistributor.sendToServer(new HotkeyPacket(hotkey));
            return null;
        });
        waitTicks(40);
    }

    private static void checkOpen(String test, String from) {
        var result = onClient(mc -> {
            if (!(mc.player.containerMenu instanceof AEBaseMenu) || mc.screen == null) {
                return "did not open, screen is " + mc.screen;
            }
            if (mc.player.containerMenu instanceof MEStorageMenu menu && !test.contains("portable_cell")) {
                if (!menu.getLinkStatus().connected()) {
                    return "opened, but is not connected: " + menu.getLinkStatus().statusDescription();
                }
                if (menu.getClientRepo().getAllEntries().isEmpty()) {
                    return "opened, but shows no items";
                }
            }
            return "";
        });
        report(test + ": open from the " + from, result);
        screenshot(test + "_" + from);
        closeScreen();
    }

    private static void checkInSync(String test, String when) {
        waitTicks(20);
        var client = onClient(mc -> describe(mc.player));
        var server = onServer(srv -> describe(player(srv)));
        report(test + ": slots " + when, client.equals(server) ? "" : "client " + client + ", server " + server);
    }

    private static void report(String what, String problem) {
        LOG.info("{}: {}", what, problem.isEmpty() ? "OK" : "PROBLEM: " + problem);
        if (!problem.isEmpty()) {
            PROBLEMS.add(what + ": " + problem);
        }
    }

    private static String describe(Player player) {
        return "hotbar " + player.getInventory().getItem(0) + ", accessories "
                + TrinketsIntegration.getSlots(player).stream().filter(stack -> !stack.isEmpty()).toList();
    }

    private static void openInventory() {
        onClient(mc -> {
            // In creative mode, this opens the creative inventory instead
            mc.setScreen(new InventoryScreen(mc.player));
            if (mc.screen instanceof CreativeModeInventoryScreen screen) {
                var tab = CreativeModeTabs.allTabs().stream().filter(t -> t.getType() == CreativeModeTab.Type.INVENTORY)
                        .findFirst().orElseThrow();
                call(CreativeModeInventoryScreen.class, screen, "selectTab", new Class<?>[] { CreativeModeTab.class },
                        tab);
            }
            return null;
        });
        waitTicks(10);
    }

    private static void click(Predicate<Slot> filter) {
        onClient(mc -> {
            var screen = (AbstractContainerScreen<?>) mc.screen;
            for (var slot : List.copyOf(screen.getMenu().slots)) {
                if (filter.test(unwrap(slot))) {
                    var owner = screen instanceof CreativeModeInventoryScreen ? CreativeModeInventoryScreen.class
                            : AbstractContainerScreen.class;
                    call(owner, screen, "slotClicked",
                            new Class<?>[] { Slot.class, int.class, int.class, ClickType.class },
                            slot, slot.index, 0, ClickType.PICKUP);
                    return null;
                }
            }
            throw new IllegalStateException("No such slot in " + screen);
        });
        waitTicks(10);
    }

    private static boolean isFirstHotbarSlot(Slot slot) {
        return slot.container == Minecraft.getInstance().player.getInventory() && slot.getContainerSlot() == 0;
    }

    private static Predicate<Slot> accessorySlot(String name) {
        return slot -> slot instanceof SurvivalTrinketSlot trinketSlot && trinketSlot.getType().getName().equals(name);
    }

    /**
     * The creative inventory wraps the slots of the normal one.
     */
    private static Slot unwrap(Slot slot) {
        for (Class<?> type = slot.getClass(); type != Slot.class; type = type.getSuperclass()) {
            if (type.getName().endsWith("$SlotWrapper")) {
                try {
                    var target = type.getDeclaredField("target");
                    target.setAccessible(true);
                    return (Slot) target.get(slot);
                } catch (ReflectiveOperationException e) {
                    throw new IllegalStateException(e);
                }
            }
        }
        return slot;
    }

    private static void call(Class<?> owner, Object target, String name, Class<?>[] types, Object... args) {
        try {
            var method = owner.getDeclaredMethod(name, types);
            method.setAccessible(true);
            method.invoke(target, args);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private static ItemStack charged(AEBasePoweredItem item) {
        var stack = new ItemStack(item);
        item.injectAEPower(stack, item.getAEMaxPower(stack), Actionable.MODULATE);
        return stack;
    }

    /**
     * @return The position of the access point.
     */
    private static BlockPos buildNetwork(MinecraftServer server) {
        var level = server.overworld();
        var pos = new BlockPos(0, level.getMinBuildHeight() + 4, 90);
        level.setBlockAndUpdate(pos, AEBlocks.CREATIVE_ENERGY_CELL.block().defaultBlockState());
        level.setBlockAndUpdate(pos.east(), AEBlocks.DRIVE.block().defaultBlockState());
        ((DriveBlockEntity) level.getBlockEntity(pos.east())).getInternalInventory().setItemDirect(0,
                AEItems.ITEM_CELL_1K.stack());
        level.setBlockAndUpdate(pos.above(), AEBlocks.WIRELESS_ACCESS_POINT.block().defaultBlockState()
                .setValue(BlockStateProperties.FACING, Direction.UP));
        return pos.above();
    }
}
