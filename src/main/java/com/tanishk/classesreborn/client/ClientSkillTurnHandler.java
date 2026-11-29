package com.tanishk.classesreborn.client;

import net.minecraft.client.Minecraft;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderFrameEvent;

@EventBusSubscriber(value = Dist.CLIENT)
public final class ClientSkillTurnHandler {
    private static int targetEntityId = -1;
    private static long startMillis = 0L;
    private static long durationMillis = 220L;
    private static float startYaw = 0f;
    private static float startPitch = 0f;

    public static void startSmoothTurn(int entityId, long delayMs, long turnDurationMs) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;
        targetEntityId = entityId;
        startMillis = System.currentTimeMillis() + delayMs;
        durationMillis = Math.max(1L, turnDurationMs);
        startYaw = mc.player.getYRot();
        startPitch = mc.player.getXRot();
    }

    @SubscribeEvent
    public static void onRenderFrame(RenderFrameEvent.Pre event) {
        if (targetEntityId < 0) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) {
            targetEntityId = -1;
            return;
        }

        long now = System.currentTimeMillis();
        if (now < startMillis) {
            // Keep start angles synced right up until the turn begins
            startYaw = mc.player.getYRot();
            startPitch = mc.player.getXRot();
            return;
        }

        Entity target = mc.level.getEntity(targetEntityId);
        if (target == null || !target.isAlive()) {
            targetEntityId = -1;
            return;
        }

        Vec3 diff = target.getEyePosition().subtract(mc.player.getEyePosition());
        double horiz = Math.sqrt(diff.x * diff.x + diff.z * diff.z);
        float targetYaw = (float) (Math.toDegrees(Math.atan2(diff.z, diff.x)) - 90.0);
        float targetPitch = (float) -Math.toDegrees(Math.atan2(diff.y, horiz));

        float t = Mth.clamp((float) (now - startMillis) / durationMillis, 0.0f, 1.0f);
        // Cubic smoothstep for butter-smooth acceleration and deceleration
        float smooth = t * t * (3.0f - 2.0f * t);

        float yaw = startYaw + Mth.wrapDegrees(targetYaw - startYaw) * smooth;
        float pitch = Mth.clamp(startPitch + (targetPitch - startPitch) * smooth, -90.0f, 90.0f);

        mc.player.setYRot(yaw);
        mc.player.setXRot(pitch);
        mc.player.yRotO = yaw;
        mc.player.xRotO = pitch;

        if (t >= 1.0f) {
            targetEntityId = -1;
        }
    }
}