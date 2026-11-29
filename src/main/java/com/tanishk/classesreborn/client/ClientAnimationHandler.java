package com.tanishk.classesreborn.client;

// NOTE: these package names are taken from Player Animation Library 1.1.x. If one does not resolve,
// delete that import line and let your IDE re-import the class (Alt+Enter / Ctrl+.).
import com.zigythebird.playeranim.animation.PlayerAnimationController;
import com.zigythebird.playeranim.api.PlayerAnimationAccess;
import com.zigythebird.playeranim.api.PlayerAnimationFactory;
import com.zigythebird.playeranimcore.enums.PlayState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;

public final class ClientAnimationHandler {
    public static final ResourceLocation LAYER_ID =
            ResourceLocation.fromNamespaceAndPath("classesreborn", "skill_layer");

    private ClientAnimationHandler() {
    }

    /** Must be called inside FMLClientSetupEvent#enqueueWork on NeoForge. */
    public static void registerLayer() {
        PlayerAnimationFactory.ANIMATION_DATA_FACTORY.registerFactory(
                LAYER_ID,
                1500, // gameplay animation priority
                player -> new PlayerAnimationController(player, (controller, state, animSetter) -> PlayState.STOP)
        );
    }

    public static void play(int entityId, String animationName) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return;

        Entity entity = mc.level.getEntity(entityId);
        if (!(entity instanceof AbstractClientPlayer player)) return;

        if (PlayerAnimationAccess.getPlayerAnimationLayer(player, LAYER_ID) instanceof PlayerAnimationController controller) {
            controller.triggerAnimation(ResourceLocation.fromNamespaceAndPath("classesreborn", animationName));
        }
    }
}