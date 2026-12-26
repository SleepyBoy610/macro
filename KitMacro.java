package kitmacro;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

public class KitMacro implements ClientModInitializer {
    // Settings you can change
    private static final String COMMAND = "kit claim lakerek"; // no leading slash
    private static final long INTERVAL_MS = 16 * 60 * 1000L + 3000L; // 3s spare for cooldown lag
    private static final int WAIT_FOR_KIT = 40;   // ticks (20 = 1 second)
    private static final int CLICK_DELAY = 4;     // ticks between shift-clicks
    private static final int CHEST_TIMEOUT = 60;  // ticks

    private enum State { WAITING, KIT, OPENING, MOVING, CLEARING }

    private KeyMapping toggle;
    private boolean running;
    private State state = State.WAITING;
    private long nextRun;
    private int timer;
    private int slot;

    @Override
    public void onInitializeClient() {
        toggle = KeyMappingHelper.registerKeyMapping(new KeyMapping(
                "key.kitmacro.toggle", InputConstants.Type.KEYBOARD, InputConstants.KEY_F9,
                KeyMapping.Category.register(Identifier.fromNamespaceAndPath("kitmacro", "main"))));
        ClientTickEvents.END_CLIENT_TICK.register(this::tick);
    }

    private void tick(Minecraft client) {
        if (client.player == null || client.gameMode == null) {
            running = false; // left the world or server
            return;
        }
        while (toggle.consumeClick()) {
            running = !running;
            state = State.WAITING;
            nextRun = System.currentTimeMillis(); // first claim right away
            say(client, running ? "Kit macro ON" : "Kit macro OFF");
        }
        if (!running) return;

        switch (state) {
            case WAITING -> {
                if (System.currentTimeMillis() >= nextRun) {
                    nextRun = System.currentTimeMillis() + INTERVAL_MS;
                    client.player.connection.sendCommand(COMMAND);
                    timer = WAIT_FOR_KIT;
                    state = State.KIT;
                }
            }
            case KIT -> {
                if (--timer > 0) return;
                BlockPos chest = nearestChest(client);
                if (chest == null) {
                    say(client, "No chest in reach");
                    state = State.WAITING;
                    return;
                }
                Vec3 top = Vec3.atCenterOf(chest).add(0, 0.4, 0);
                client.gameMode.useItemOn(client.player, InteractionHand.MAIN_HAND,
                        new BlockHitResult(top, Direction.UP, chest, false));
                timer = CHEST_TIMEOUT;
                state = State.OPENING;
            }
            case OPENING -> {
                if (client.player.containerMenu instanceof ChestMenu handler) {
                    slot = handler.getRowCount() * 9; // first slot of your own inventory
                    timer = 10;
                    state = State.MOVING;
                } else if (--timer <= 0) {
                    say(client, "Chest did not open");
                    state = State.WAITING;
                }
            }
            case MOVING -> {
                if (!(client.player.containerMenu instanceof ChestMenu handler)) {
                    state = State.WAITING; // you closed the chest
                    return;
                }
                if (--timer > 0) return;
                while (slot < handler.slots.size()
                        && !handler.getSlot(slot).getItem().is(Items.ENCHANTED_GOLDEN_APPLE)) {
                    slot++;
                }
                if (slot < handler.slots.size()) {
                    client.gameMode.handleContainerInput(handler.containerId, slot, 0,
                            ContainerInput.QUICK_MOVE, client.player);
                    slot++;
                    timer = CLICK_DELAY;
                } else {
                    client.player.closeContainer();
                    timer = 20; // let the server update your inventory
                    state = State.CLEARING;
                }
            }
            case CLEARING -> {
                if (--timer > 0) return;
                // /clear deletes everything, so skip it if any e-gapps are left
                if (client.player.getInventory().countItem(Items.ENCHANTED_GOLDEN_APPLE) == 0) {
                    client.player.connection.sendCommand("clear");
                } else {
                    say(client, "E-gapps still in inventory (chest full?), skipped /clear");
                }
                state = State.WAITING;
            }
        }
    }

    private BlockPos nearestChest(Minecraft client) {
        Vec3 eyes = client.player.getEyePosition();
        BlockPos best = null;
        double bestDistance = 4.5 * 4.5; // normal reach
        for (BlockPos pos : BlockPos.withinManhattan(client.player.blockPosition(), 5, 5, 5)) {
            if (!(client.level.getBlockEntity(pos) instanceof ChestBlockEntity)) continue;
            double distance = eyes.distanceToSqr(Vec3.atCenterOf(pos));
            if (distance <= bestDistance) {
                bestDistance = distance;
                best = pos.immutable();
            }
        }
        return best;
    }

    private void say(Minecraft client, String message) {
        client.player.sendOverlayMessage(Component.literal(message));
    }
}
