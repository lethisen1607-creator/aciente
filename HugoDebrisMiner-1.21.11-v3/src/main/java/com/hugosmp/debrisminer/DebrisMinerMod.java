package com.hugosmp.debrisminer;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.TitleScreen;
import net.minecraft.client.gui.screen.multiplayer.ConnectScreen;
import net.minecraft.client.gui.screen.multiplayer.MultiplayerScreen;
import net.minecraft.client.network.ServerAddress;
import net.minecraft.client.network.ServerInfo;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.render.RenderTickCounter;
import net.minecraft.client.util.InputUtil;
import net.minecraft.entity.ItemEntity;
import net.minecraft.item.Items;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.Hand;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import org.lwjgl.glfw.GLFW;

import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public class DebrisMinerMod implements ClientModInitializer {

    // Cau hinh tang dao Y = 14 hoac 15
    private static final int MIN_Y = 14;
    private static final int MAX_Y = 15;
    private static final int RADAR_RADIUS = 24;
    private static final int SCAN_RADIUS = 20;

    // Cau hinh dao quet Netherrack xung quanh (Anti-Xray EngineMode 1/2)
    // Khi dao vo 1 khoi Netherrack, server se gui goi tin cap nhat 6 khoi xung quanh no -> lam lo Ancient Debris bi giau!
    private static final int STRIP_CHECKER_STEP = 2; // Dao theo luoi cach nhau 2 block de moi nhat dao lam lo toi da 6 block xung quanh

    // Timers (20 ticks = 1 giay)
    private static final int WAIT_DROP_TICKS = 200;       // 10s cho do roi
    private static final int DIRECT_DIG_COOLDOWN = 40;    // 2s giua cac lan dao Ancient Debris truc tiep
    private static final int RELOG_COOLDOWN_TICKS = 200;  // 10s cooldown relog rieng cho quang muc tieu
    private static final int STUCK_LIMIT_TICKS = 600;     // 30s StuckWatchdog

    private static KeyBinding toggleKey;
    private boolean enabled = false;
    private String currentStatusText = "TAT (Nhan K de bat)";

    private final AutoShopAndRepairHandler maintenanceHandler = new AutoShopAndRepairHandler();
    private final Set<BlockPos> deferredOres = new HashSet<>();
    private final Set<BlockPos> excavatedNetherrack = new HashSet<>();

    private long tickCounter = 0;
    private BlockPos targetOre = null;
    private boolean sawTargetAsDebris = false;
    private boolean hasReloggedForCurrentOre = false;

    private long waitTargetUntil = 0;
    private long directDigCooldownUntil = 0;
    private long lastRelogTick = -RELOG_COOLDOWN_TICKS;
    private long stuckSinceTick = 0;
    private BlockPos lastStuckAnchor = null;

    // Thong tin server de auto-reconnect sau khi relog
    private ServerInfo savedServerInfo = null;
    private boolean pendingAutoReconnect = false;
    private int reconnectDelayTicks = 0;

    @Override
    public void onInitializeClient() {
        toggleKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.hugo-debris-miner.toggle",
                InputUtil.Type.KEYSYM,
                GLFW.GLFW_KEY_K,
                "category.hugo-debris-miner"
        ));

        ClientTickEvents.END_CLIENT_TICK.register(this::onClientTick);
        HudRenderCallback.EVENT.register(this::onHudRender);
    }

    private void onHudRender(DrawContext context, RenderTickCounter tickCounter) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.player == null || client.options.hudHidden) return;

        String hudLine = enabled
                ? "§6[HugoMiner Anti-Xray] §aBAT §7| §fY: " + client.player.getBlockY() + " §7| §e" + currentStatusText + " §8[K: Tat]"
                : "§6[HugoMiner Anti-Xray] §cTAT §8[Nhan K de Bat]";
        context.drawTextWithShadow(client.textRenderer, hudLine, 8, 8, 0xFFFFFF);
    }

    private void toggleMod(MinecraftClient client) {
        enabled = !enabled;
        releaseAllDigging(client);
        releaseMovementKeys(client);

        if (enabled) {
            currentStatusText = "Quet Netherrack Y=14..15";
            if (client.player != null) {
                stuckSinceTick = tickCounter;
                lastStuckAnchor = client.player.getBlockPos();
                client.player.playSound(SoundEvents.ENTITY_EXPERIENCE_ORB_PICKUP, 0.8f, 1.2f);
                client.player.sendMessage(
                        Text.literal("§6[HugoDebrisMiner] §aDA BAT §f(Che do dao Netherrack vuot Anti-Xray Y=14..15)"),
                        true
                );
            }
        } else {
            currentStatusText = "TAT";
            targetOre = null;
            waitTargetUntil = 0;
            pendingAutoReconnect = false;
            if (client.player != null) {
                client.player.playSound(SoundEvents.BLOCK_NOTE_BLOCK_BASS.value(), 0.8f, 0.8f);
                client.player.sendMessage(
                        Text.literal("§6[HugoDebrisMiner] §cDA TAT §f- Nhan §eK §fde bat lai."),
                        true
                );
            }
        }
    }

    private void onClientTick(MinecraftClient client) {
        while (toggleKey.wasPressed()) {
            toggleMod(client);
        }

        // Tu dong ket noi lai server sau khi Relog chong ghost block
        if (enabled && pendingAutoReconnect && client.world == null) {
            if (reconnectDelayTicks > 0) {
                reconnectDelayTicks--;
                return;
            }
            if (savedServerInfo != null) {
                pendingAutoReconnect = false;
                deferredOres.clear();
                ConnectScreen.connect(
                        new MultiplayerScreen(new TitleScreen()),
                        client,
                        ServerAddress.parse(savedServerInfo.address),
                        savedServerInfo,
                        false,
                        null
                );
            }
            return;
        }

        if (!enabled || client.player == null || client.world == null || client.interactionManager == null) {
            return;
        }

        tickCounter++;
        if (client.getCurrentServerEntry() != null) {
            savedServerInfo = client.getCurrentServerEntry();
        }

        // 0. Uu tien cao nhat: Tu mua khang lua, uong thuoc & mua binh XP sua cup
        if (maintenanceHandler.handleMaintenance(client)) {
            currentStatusText = "Auto Shop / Sua cup";
            releaseMovementKeys(client);
            return;
        }

        // 1. DroppedDebrisRadar: Phat hien Ancient Debris roi trong ban kinh 24 block -> khoa cung /rtp, ep nhat do
        ItemEntity droppedDebris = findDroppedDebris(client, RADAR_RADIUS);
        if (droppedDebris != null) {
            currentStatusText = "Dang nhat Ancient Debris";
            releaseAllDigging(client);
            waitTargetUntil = Math.max(waitTargetUntil, tickCounter + WAIT_DROP_TICKS);
            walkToward(client, droppedDebris.getX(), droppedDebris.getY(), droppedDebris.getZ(), false);
            return;
        }

        // 2. Theo doi quang muc tieu (xu ly Ghost Block rollback & vua vo quang)
        if (targetOre != null) {
            BlockState state = client.world.getBlockState(targetOre);
            boolean isDebrisNow = state.isOf(Blocks.ANCIENT_DEBRIS);
            boolean isAirNow = state.isAir();

            if (isDebrisNow) {
                sawTargetAsDebris = true;
                if (waitTargetUntil > tickCounter) {
                    waitTargetUntil = 0; // Huy cho do roi ngay khi bi rollback thanh dac
                }
            } else if (isAirNow && sawTargetAsDebris) {
                if (waitTargetUntil < tickCounter) {
                    waitTargetUntil = tickCounter + WAIT_DROP_TICKS;
                }
            }
        }

        if (tickCounter < waitTargetUntil) {
            currentStatusText = "Cho nhat do roi...";
            releaseAllDigging(client);
            if (targetOre != null) {
                walkToward(client, targetOre.getX() + 0.5, targetOre.getY(), targetOre.getZ() + 0.5, false);
            }
            return;
        }

        // 3. Quet xem quanh day da co vien Ancient Debris nao lo ra chua (nho dao Netherrack)
        if (targetOre == null || !client.world.getBlockState(targetOre).isOf(Blocks.ANCIENT_DEBRIS)) {
            targetOre = findNearestDebrisInLayer(client, SCAN_RADIUS, MIN_Y - 1, MAX_Y + 1);
            sawTargetAsDebris = (targetOre != null);
            hasReloggedForCurrentOre = false;
            if (targetOre != null) {
                stuckSinceTick = tickCounter;
                lastStuckAnchor = client.player.getBlockPos();
            }
        }

        // 4. Neu CHUA lo ra Ancient Debris -> Dao Netherrack xung quanh theo luoi quet (Strip & Poke)
        if (targetOre == null) {
            excavateNetherrackAround(client);
            return;
        }

        // 5. Khi DA THAY Ancient Debris -> Cap nhat dong ho ket & dao quang muc tieu
        updateStuckWatchdog(client);

        double distSq = client.player.squaredDistanceTo(
                targetOre.getX() + 0.5, targetOre.getY() + 0.5, targetOre.getZ() + 0.5
        );

        if (distSq <= 20.25) {
            currentStatusText = "Phat hien & Dao Ancient!";
            releaseMovementKeys(client);
            if (tickCounter >= directDigCooldownUntil) {
                digBlockSmooth(client, targetOre, true);
            }
        } else {
            currentStatusText = "Di chuyen toi Ancient";
            walkToward(client, targetOre.getX() + 0.5, targetOre.getY(), targetOre.getZ() + 0.5, true);
        }

        // 6. Xu ly ket 30s: Uu tien Relog tai cho truoc, chi /rtp neu da relog tai vien quang nay ma van ket them 30s
        if (tickCounter - stuckSinceTick >= STUCK_LIMIT_TICKS) {
            if (!hasReloggedForCurrentOre && tickCounter - lastRelogTick >= RELOG_COOLDOWN_TICKS) {
                currentStatusText = "Relog dong bo chunk...";
                hasReloggedForCurrentOre = true;
                lastRelogTick = tickCounter;
                stuckSinceTick = tickCounter;
                triggerRelog(client);
            } else {
                if (findDroppedDebris(client, RADAR_RADIUS) == null) {
                    currentStatusText = "Ket dia hinh -> /rtp";
                    releaseMovementKeys(client);
                    client.player.networkHandler.sendChatCommand("rtp");
                    resetStateAfterRtp(client);
                }
            }
        }
    }

    /**
     * Chien thuat vuot Anti-Xray:
     * 1. Uu tien dao vo cac khoi Netherrack / Blackstone / Basalt nam trong tam voi (ban kinh 4 block, tang Y = 13..16)
     *    theo luoi cach nhau 2 block (moi khoi vo ra se ep server cap nhat 6 khoi xung quanh no, lam lo Ancient Debris bi giau).
     * 2. Khi da dao het cac khoi trong tam voi ma khong lo quang -> tien thang 1 doan o tang Y = 14..15 de quet vung moi.
     */
    private void excavateNetherrackAround(MinecraftClient client) {
        int currentY = client.player.getBlockY();
        Direction facing = client.player.getHorizontalFacing();
        BlockPos playerPos = client.player.getBlockPos();

        // Kiem tra dung nham sat canh -> doi huong ngay
        BlockPos frontFeet = playerPos.offset(facing);
        BlockPos frontHead = frontFeet.up();
        if (client.world.getBlockState(frontFeet).isOf(Blocks.LAVA) ||
            client.world.getBlockState(frontHead).isOf(Blocks.LAVA)) {
            client.player.setYaw(client.player.getYaw() + 90.0f);
            releaseMovementKeys(client);
            return;
        }

        // Dieu chinh do cao ve dung tang Y = 14 hoac 15
        if (currentY > MAX_Y) {
            BlockPos below = playerPos.down();
            if (!client.world.getBlockState(below).isAir() && !client.world.getBlockState(below).isOf(Blocks.LAVA)) {
                currentStatusText = "Ha do cao ve Y=14..15";
                releaseMovementKeys(client);
                digBlockSmooth(client, below, false);
                return;
            }
        } else if (currentY < MIN_Y) {
            BlockPos above = playerPos.up(2);
            if (!client.world.getBlockState(above).isAir()) {
                currentStatusText = "Nang do cao len Y=14..15";
                releaseMovementKeys(client);
                digBlockSmooth(client, above, false);
                return;
            }
            client.options.jumpKey.setPressed(true);
            return;
        } else {
            client.options.jumpKey.setPressed(false);
        }

        // Buoc A: Tim khoi Netherrack / da Nether xung quanh trong tam voi (ban kinh 3.5 block, Y = 13..16) de dao lo quang
        BlockPos netherrackTarget = findNearbyRevealBlock(client, playerPos);
        if (netherrackTarget != null) {
            currentStatusText = "Dao Netherrack lo quang";
            releaseMovementKeys(client);
            digBlockSmooth(client, netherrackTarget, false);
            if (client.world.getBlockState(netherrackTarget).isAir()) {
                excavatedNetherrack.add(netherrackTarget);
            }
            return;
        }

        // Buoc B: Khi da dao sach Netherrack xung quanh ma chua thay quang -> dao ham tien toi
        currentStatusText = "Tien ham tim mach moi";
        if (!client.world.getBlockState(frontHead).isAir() && !client.world.getBlockState(frontHead).isOf(Blocks.LAVA)) {
            releaseMovementKeys(client);
            digBlockSmooth(client, frontHead, false);
        } else if (!client.world.getBlockState(frontFeet).isAir() && !client.world.getBlockState(frontFeet).isOf(Blocks.LAVA)) {
            releaseMovementKeys(client);
            digBlockSmooth(client, frontFeet, false);
        } else {
            client.options.forwardKey.setPressed(true);
            // Don bot bo nho neu di xa
            if (excavatedNetherrack.size() > 500) {
                excavatedNetherrack.clear();
            }
        }
    }

    private BlockPos findNearbyRevealBlock(MinecraftClient client, BlockPos center) {
        BlockPos best = null;
        double bestDist = Double.MAX_VALUE;

        // Quet xung quanh nguoi choi tu Y=13 den Y=16 (che phu ca tran va san cua tang 14-15)
        for (int y = MIN_Y - 1; y <= MAX_Y + 1; y++) {
            for (int x = -3; x <= 3; x++) {
                for (int z = -3; z <= 3; z++) {
                    // Dao theo luoi xen ke de toi uu toc do: chi can dao 1 block la lo 6 block ke ben
                    if ((Math.abs(x) + Math.abs(z) + Math.abs(y)) % STRIP_CHECKER_STEP != 0) {
                        continue;
                    }

                    BlockPos pos = new BlockPos(center.getX() + x, y, center.getZ() + z);
                    if (excavatedNetherrack.contains(pos)) continue;

                    // Khong dao block ngay duoi chan dang dung de tranh roi xuong dung nham
                    if (pos.getX() == center.getX() && pos.getZ() == center.getZ() && pos.getY() < center.getY()) {
                        continue;
                    }

                    BlockState state = client.world.getBlockState(pos);
                    if (!isRevealableNetherBlock(state)) continue;
                    if (hasAdjacentLava(client, pos)) continue; // Tranh dao thung tui dung nham

                    double distSq = client.player.squaredDistanceTo(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5);
                    if (distSq <= 16.0 && distSq < bestDist) {
                        bestDist = distSq;
                        best = pos;
                    }
                }
            }
        }
        return best;
    }

    private boolean isRevealableNetherBlock(BlockState state) {
        Block b = state.getBlock();
        return b == Blocks.NETHERRACK ||
               b == Blocks.BLACKSTONE ||
               b == Blocks.BASALT ||
               b == Blocks.SMOOTH_BASALT ||
               b == Blocks.SOUL_SAND ||
               b == Blocks.SOUL_SOIL ||
               b == Blocks.NETHER_QUARTZ_ORE ||
               b == Blocks.NETHER_GOLD_ORE ||
               b == Blocks.MAGMA_BLOCK;
    }

    private boolean hasAdjacentLava(MinecraftClient client, BlockPos pos) {
        for (Direction dir : Direction.values()) {
            if (client.world.getBlockState(pos.offset(dir)).isOf(Blocks.LAVA)) {
                return true;
            }
        }
        return false;
    }

    private BlockPos findNearestDebrisInLayer(MinecraftClient client, int radius, int minY, int maxY) {
        BlockPos origin = client.player.getBlockPos();
        BlockPos best = null;
        double bestDist = Double.MAX_VALUE;

        for (int y = minY; y <= maxY; y++) {
            for (int x = -radius; x <= radius; x++) {
                for (int z = -radius; z <= radius; z++) {
                    BlockPos pos = new BlockPos(origin.getX() + x, y, origin.getZ() + z);
                    if (deferredOres.contains(pos)) continue;
                    if (client.world.getBlockState(pos).isOf(Blocks.ANCIENT_DEBRIS)) {
                        double d = origin.getSquaredDistance(pos);
                        if (d < bestDist) {
                            bestDist = d;
                            best = pos;
                        }
                    }
                }
            }
        }
        return best;
    }

    private ItemEntity findDroppedDebris(MinecraftClient client, int radius) {
        Box box = client.player.getBoundingBox().expand(radius);
        List<ItemEntity> items = client.world.getEntitiesByClass(
                ItemEntity.class,
                box,
                entity -> entity.isAlive() && entity.getStack().isOf(Items.ANCIENT_DEBRIS)
        );
        return items.stream()
                .min(Comparator.comparingDouble(e -> e.squaredDistanceTo(client.player)))
                .orElse(null);
    }

    private void walkToward(MinecraftClient client, double targetX, double targetY, double targetZ, boolean digObstacles) {
        double dx = targetX - client.player.getX();
        double dz = targetZ - client.player.getZ();
        float yaw = (float) (MathHelper.atan2(dz, dx) * (180.0 / Math.PI)) - 90.0f;
        client.player.setYaw(yaw);

        Direction facing = client.player.getHorizontalFacing();
        BlockPos frontFeet = client.player.getBlockPos().offset(facing);
        BlockPos frontHead = frontFeet.up();

        if (digObstacles) {
            if (!client.world.getBlockState(frontHead).isAir() && !client.world.getBlockState(frontHead).isOf(Blocks.LAVA)) {
                client.options.forwardKey.setPressed(false);
                digBlockSmooth(client, frontHead, false);
                return;
            }
            if (!client.world.getBlockState(frontFeet).isAir() && !client.world.getBlockState(frontFeet).isOf(Blocks.LAVA)) {
                client.options.forwardKey.setPressed(false);
                digBlockSmooth(client, frontFeet, false);
                return;
            }
        }

        client.options.forwardKey.setPressed(true);
        if (client.player.horizontalCollision && client.player.isOnGround()) {
            client.options.jumpKey.setPressed(true);
        } else {
            client.options.jumpKey.setPressed(false);
        }
    }

    private void digBlockSmooth(MinecraftClient client, BlockPos pos, boolean isTargetDebris) {
        Vec3d center = Vec3d.ofCenter(pos);
        double dx = center.x - client.player.getX();
        double dy = center.y - client.player.getEyeY();
        double dz = center.z - client.player.getZ();
        double horizDist = Math.sqrt(dx * dx + dz * dz);

        float yaw = (float) (MathHelper.atan2(dz, dx) * (180.0 / Math.PI)) - 90.0f;
        float pitch = (float) -(MathHelper.atan2(dy, horizDist) * (180.0 / Math.PI));
        client.player.setYaw(yaw);
        client.player.setPitch(pitch);

        Direction side = Direction.getFacing(dx, dy, dz).getOpposite();
        if (client.interactionManager.updateBlockBreakingProgress(pos, side)) {
            client.player.swingHand(Hand.MAIN_HAND);
        }

        if (client.world.getBlockState(pos).isAir()) {
            if (isTargetDebris) {
                directDigCooldownUntil = tickCounter + DIRECT_DIG_COOLDOWN;
                waitTargetUntil = tickCounter + WAIT_DROP_TICKS;
            } else {
                excavatedNetherrack.add(pos);
            }
        }
    }

    private void updateStuckWatchdog(MinecraftClient client) {
        BlockPos currentPos = client.player.getBlockPos();
        if (lastStuckAnchor == null || currentPos.getSquaredDistance(lastStuckAnchor) > 4.0) {
            lastStuckAnchor = currentPos;
            stuckSinceTick = tickCounter;
        }
    }

    private void triggerRelog(MinecraftClient client) {
        releaseMovementKeys(client);
        pendingAutoReconnect = true;
        reconnectDelayTicks = 60;
        if (client.world != null) {
            client.world.disconnect();
        }
    }

    private void resetStateAfterRtp(MinecraftClient client) {
        if (targetOre != null) {
            deferredOres.add(targetOre);
        }
        targetOre = null;
        sawTargetAsDebris = false;
        hasReloggedForCurrentOre = false;
        waitTargetUntil = 0;
        excavatedNetherrack.clear();
        stuckSinceTick = tickCounter;
        lastStuckAnchor = client.player != null ? client.player.getBlockPos() : null;
    }

    private void releaseAllDigging(MinecraftClient client) {
        if (client.interactionManager != null) {
            client.interactionManager.cancelBlockBreaking();
        }
    }

    private void releaseMovementKeys(MinecraftClient client) {
        if (client.options != null) {
            client.options.forwardKey.setPressed(false);
            client.options.jumpKey.setPressed(false);
            client.options.useKey.setPressed(false);
        }
    }
}
