package kitmacro;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.minecraft.block.entity.ChestBlockEntity;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import net.minecraft.item.Items;
import net.minecraft.screen.GenericContainerScreenHandler;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.text.Text;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;
import org.lwjgl.glfw.GLFW;

public class KitMacro implements ClientModInitializer {
    // Settings you can change
    private static final String COMMAND = "kit claim lakerek"; // no leading slash
    private static final long INTERVAL_MS = 16 * 60 * 1000L + 3000L; // 3s spare for cooldown lag
    private static final int WAIT_FOR_KIT = 40;   // ticks (20 = 1 second)
    private static final int CLICK_DELAY = 4;     // ticks between shift-clicks
    private static final int CHEST_TIMEOUT = 60;  // ticks

    private enum State { WAITING, KIT, OPENING, MOVING, CLEARING }

    private KeyBinding toggle;
    private boolean running;
    private State state = State.WAITING;
    private long nextRun;
    private int timer;
    private int slot;

    @Override
    public void onInitializeClient() {
        toggle = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.kitmacro.toggle", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_F9, "category.kitmacro"));
        ClientTickEvents.END_CLIENT_TICK.register(this::tick);
    }

    private void tick(MinecraftClient client) {
        if (client.player == null || client.interactionManager == null) {
            running = false; // left the world or server
            return;
        }
        while (toggle.wasPressed()) {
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
                    client.player.networkHandler.sendChatCommand(COMMAND);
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
                Vec3d top = Vec3d.ofCenter(chest).add(0, 0.4, 0);
                client.interactionManager.interactBlock(client.player, Hand.MAIN_HAND,
                        new BlockHitResult(top, Direction.UP, chest, false));
                timer = CHEST_TIMEOUT;
                state = State.OPENING;
            }
            case OPENING -> {
                if (client.player.currentScreenHandler instanceof GenericContainerScreenHandler handler) {
                    slot = handler.getRows() * 9; // first slot of your own inventory
                    timer = 10;
                    state = State.MOVING;
                } else if (--timer <= 0) {
                    say(client, "Chest did not open");
                    state = State.WAITING;
                }
            }
            case MOVING -> {
                if (!(client.player.currentScreenHandler instanceof GenericContainerScreenHandler handler)) {
                    state = State.WAITING; // you closed the chest
                    return;
                }
                if (--timer > 0) return;
                while (slot < handler.slots.size()
                        && !handler.getSlot(slot).getStack().isOf(Items.ENCHANTED_GOLDEN_APPLE)) {
                    slot++;
                }
                if (slot < handler.slots.size()) {
                    client.interactionManager.clickSlot(handler.syncId, slot, 0,
                            SlotActionType.QUICK_MOVE, client.player);
                    slot++;
                    timer = CLICK_DELAY;
                } else {
                    client.player.closeHandledScreen();
                    timer = 20; // let the server update your inventory
                    state = State.CLEARING;
                }
            }
            case CLEARING -> {
                if (--timer > 0) return;
                // /clear deletes everything, so skip it if any e-gapps are left
                if (client.player.getInventory().count(Items.ENCHANTED_GOLDEN_APPLE) == 0) {
                    client.player.networkHandler.sendChatCommand("clear");
                } else {
                    say(client, "E-gapps still in inventory (chest full?), skipped /clear");
                }
                state = State.WAITING;
            }
        }
    }

    private BlockPos nearestChest(MinecraftClient client) {
        Vec3d eyes = client.player.getEyePos();
        BlockPos best = null;
        double bestDistance = 4.5 * 4.5; // normal reach
        for (BlockPos pos : BlockPos.iterateOutwards(client.player.getBlockPos(), 5, 5, 5)) {
            if (!(client.world.getBlockEntity(pos) instanceof ChestBlockEntity)) continue;
            double distance = eyes.squaredDistanceTo(Vec3d.ofCenter(pos));
            if (distance <= bestDistance) {
                bestDistance = distance;
                best = pos.toImmutable();
            }
        }
        return best;
    }

    private void say(MinecraftClient client, String message) {
        client.player.sendMessage(Text.literal(message), true);
    }
}
