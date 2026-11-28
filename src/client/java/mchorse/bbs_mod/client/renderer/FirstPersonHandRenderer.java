package mchorse.bbs_mod.client.renderer;

import com.mojang.authlib.GameProfile;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.systems.VertexSorter;
import mchorse.bbs_mod.actions.types.ActionClip;
import mchorse.bbs_mod.actions.types.AttackActionClip;
import mchorse.bbs_mod.actions.types.SwipeActionClip;
import mchorse.bbs_mod.camera.clips.misc.FirstPersonClip;
import mchorse.bbs_mod.camera.clips.misc.FirstPersonRenderState;
import mchorse.bbs_mod.client.BBSRendering;
import mchorse.bbs_mod.cubic.animation.ItemUsePose;
import mchorse.bbs_mod.film.replays.Replay;
import mchorse.bbs_mod.film.replays.ReplayItemUse;
import mchorse.bbs_mod.film.replays.ReplayKeyframes;
import mchorse.bbs_mod.forms.entities.EntityState;
import mchorse.bbs_mod.forms.entities.IEntity;
import mchorse.bbs_mod.forms.forms.Form;
import mchorse.bbs_mod.mixin.client.HeldItemRendererInvoker;
import mchorse.bbs_mod.morphing.IMorphProvider;
import mchorse.bbs_mod.morphing.Morph;
import mchorse.bbs_mod.settings.values.base.BaseValue;
import mchorse.bbs_mod.utils.MathUtils;
import mchorse.bbs_mod.utils.clips.Clip;
import mchorse.bbs_mod.utils.clips.ClipContext;
import mchorse.bbs_mod.utils.keyframes.KeyframeChannel;
import mchorse.bbs_mod.utils.keyframes.KeyframeSegment;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.OtherClientPlayerEntity;
import net.minecraft.client.render.LightmapTextureManager;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.render.item.HeldItemRenderer;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.client.world.ClientWorld;
import mchorse.bbs_mod.ui.film.FirstPersonHudSprites;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.util.Arm;
import net.minecraft.util.Hand;
import net.minecraft.util.UseAction;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.RotationAxis;
import net.minecraft.world.LightType;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

/**
 * Renders the target replay's first-person arms, custom {@link Form} arms, held items,
 * hotbar slot-switch dip, attack swing, and item-use poses inside {@link FirstPersonClientClip}
 * — for both the Film Editor preview, Video Export, and in-world Film playback.
 */
public class FirstPersonHandRenderer
{
    private static final UUID STAND_IN_UUID = UUID.nameUUIDFromBytes("BBSFirstPersonStandIn".getBytes(StandardCharsets.UTF_8));
    private static boolean loggedError;

    private static PovStandInPlayer standIn;

    public static void render(ClipContext context)
    {
        try
        {
            renderInternal(context);
        }
        catch (Throwable t)
        {
            if (!loggedError)
            {
                loggedError = true;
                com.mojang.logging.LogUtils.getLogger().error("[BBS POV] Failed to render first-person hand", t);
            }
        }
    }

    private static void renderInternal(ClipContext context)
    {
        FirstPersonRenderState.Frame frame = FirstPersonRenderState.get(context);

        if (frame == null || !frame.showHand || frame.effectiveMode != FirstPersonClip.MODE_FIRST || BBSRendering.isIrisShadowPass())
        {
            return;
        }

        MinecraftClient mc = MinecraftClient.getInstance();

        if (mc.world == null || mc.gameRenderer == null)
        {
            return;
        }

        IEntity actor = frame.actor;
        Replay replay = frame.replay;
        float transition = frame.transition;
        float replayTick = frame.replayTick;

        PovStandInPlayer player = getOrCreateStandIn(mc);

        if (player == null)
        {
            return;
        }

        /* Sync pose, equipment, active item use, and custom form arm onto the stand-in */
        double x = MathHelper.lerp(transition, actor.getPrevX(), actor.getX());
        double y = MathHelper.lerp(transition, actor.getPrevY(), actor.getY());
        double z = MathHelper.lerp(transition, actor.getPrevZ(), actor.getZ());
        float pitch = MathHelper.lerp(transition, actor.getPrevPitch(), actor.getPitch());
        float headYaw = MathHelper.lerp(transition, actor.getPrevHeadYaw(), actor.getHeadYaw());
        float bodyYaw = MathHelper.lerp(transition, actor.getPrevBodyYaw(), actor.getBodyYaw());

        player.setPos(x, y, z);
        player.prevX = x;
        player.prevY = y;
        player.prevZ = z;
        player.setPitch(pitch);
        player.prevPitch = pitch;
        player.setYaw(headYaw);
        player.prevYaw = headYaw;
        player.headYaw = headYaw;
        player.prevHeadYaw = headYaw;
        player.bodyYaw = bodyYaw;
        player.prevBodyYaw = bodyYaw;
        player.age = Math.max(0, frame.baseTick);
        player.setMainArm(mc.options != null ? mc.options.getMainArm().getValue() : Arm.RIGHT);

        if (mc.player != null)
        {
            player.copySkinPartsFrom(mc.player);
        }

        int selectedSlot = replay != null ? replay.keyframes.getSelectedSlot(replayTick) : MathUtils.clamp(actor.getSelectedSlot(), 0, 8);
        ItemStack mainStack = getRecordedMainStack(replay, actor, selectedSlot, replayTick);
        ItemStack offStack = getRecordedOffStack(replay, actor, replayTick);

        player.getInventory().selectedSlot = selectedSlot;

        for (int i = 0; i < ReplayKeyframes.HOTBAR_SIZE; i++)
        {
            ItemStack slotStack = i == selectedSlot ? mainStack : getRecordedSlotStack(replay, actor, i, replayTick);

            player.getInventory().main.set(i, slotStack);
        }

        player.getInventory().offHand.set(0, offStack);

        if (replay != null)
        {
            player.getInventory().armor.set(3, ReplayItemUse.itemAt(replay.keyframes.armorHead, replayTick));
            player.getInventory().armor.set(2, ReplayItemUse.itemAt(replay.keyframes.armorChest, replayTick));
            player.getInventory().armor.set(1, ReplayItemUse.itemAt(replay.keyframes.armorLegs, replayTick));
            player.getInventory().armor.set(0, ReplayItemUse.itemAt(replay.keyframes.armorFeet, replayTick));
        }

        ItemUsePose.Use mainUse = resolveItemUse(replay, replayTick, mainStack, true);
        ItemUsePose.Use offUse = mainUse != null ? null : resolveItemUse(replay, replayTick, offStack, false);

        if (mainUse != null)
        {
            player.configureUse(mainStack, Hand.MAIN_HAND, mainUse.elapsed());
        }
        else if (offUse != null)
        {
            player.configureUse(offStack, Hand.OFF_HAND, offUse.elapsed());
        }
        else
        {
            player.clearUse();
        }

        player.standInMorph.directForm = actor.getForm();

        float swingProgress = computeSwingProgress(replay, actor, replayTick, transition);
        float mainEquipProgress = computeEquipProgress(replay, frame.baseTick, replayTick);
        float offEquipProgress = computeOffhandEquipProgress(replay, frame.baseTick, replayTick);

        boolean renderMain = true;
        boolean renderOff = !offStack.isEmpty();

        /* Match vanilla HeldItemRenderer two-handed bow/crossbow hand selection */
        if (player.isUsingItem())
        {
            Hand activeHand = player.getActiveHand();
            ItemStack activeItem = player.getActiveItem();

            if (activeItem.getUseAction() == UseAction.BOW || activeItem.getUseAction() == UseAction.CROSSBOW)
            {
                renderMain = activeHand == Hand.MAIN_HAND;
                renderOff = activeHand == Hand.OFF_HAND;
            }
        }

        net.minecraft.client.gl.Framebuffer fb = mc.getFramebuffer();
        int targetW = BBSRendering.isCustomSize() ? BBSRendering.getVideoWidth() : fb.textureWidth;
        int targetH = BBSRendering.isCustomSize() ? BBSRendering.getVideoHeight() : fb.textureHeight;
        float aspect = (float) Math.max(1, targetW) / (float) Math.max(1, targetH);

        double eyeY = y + actor.getEyeHeight() + FirstPersonRenderState.computeSmoothEyeDelta(actor, replay, frame.baseTick, transition);
        BlockPos lightPos = BlockPos.ofFloored(x, eyeY, z);
        int blockLight = mc.world.getLightLevel(LightType.BLOCK, lightPos);
        int skyLight = mc.world.getLightLevel(LightType.SKY, lightPos);
        int packedLight = LightmapTextureManager.pack(blockLight, skyLight);

        Matrix4f savedProjection = new Matrix4f(RenderSystem.getProjectionMatrix());
        Matrix4f handProj = new Matrix4f().perspective(
            MathUtils.toRad(70F),
            aspect,
            0.05F,
            mc.gameRenderer.getViewDistance() * 4F
        );

        final boolean drawMain = renderMain;
        final boolean drawOff = renderOff;

        FirstPersonHudSprites.runWithIdentityModelView(() ->
        {
            RenderSystem.setProjectionMatrix(handProj, VertexSorter.BY_Z);

            try
            {
                GL11.glClear(GL11.GL_DEPTH_BUFFER_BIT);
                RenderSystem.enableDepthTest();
                RenderSystem.depthFunc(GL11.GL_LEQUAL);
                RenderSystem.enableCull();
                mc.gameRenderer.getLightmapTextureManager().enable();

                MatrixStack matrices = new MatrixStack();

                /* Hurt tilt */
                int hurtTime = actor.getHurtTimer();

                if (hurtTime > 0)
                {
                    float h = (hurtTime - transition) / 10F;

                    if (h > 0F)
                    {
                        float tilt = MathHelper.sin(h * h * h * h * (float) Math.PI);

                        matrices.multiply(RotationAxis.POSITIVE_Z.rotationDegrees(-tilt * 14F));
                    }
                }

                /* Subtle walk view-bobbing when grounded */
                boolean grounded = replay == null || EntityState.isOn(replay.keyframes.grounded.interpolate(replayTick));

                if (grounded)
                {
                    double dx = actor.getX() - actor.getPrevX();
                    double dz = actor.getZ() - actor.getPrevZ();
                    float speed = (float) Math.sqrt(dx * dx + dz * dz);

                    if (speed > 0.002F)
                    {
                        float bob = Math.min(0.1F, speed) * 0.65F;
                        float phase = replayTick * 0.6662F;

                        matrices.translate(MathHelper.sin(phase) * bob * 0.5F, -Math.abs(MathHelper.cos(phase) * bob), 0F);
                        matrices.multiply(RotationAxis.POSITIVE_Z.rotationDegrees(MathHelper.sin(phase) * bob * 3F));
                        matrices.multiply(RotationAxis.POSITIVE_X.rotationDegrees(Math.abs(MathHelper.cos(phase - 0.2F) * bob) * 5F));
                    }
                }

                HeldItemRenderer heldRenderer = mc.getEntityRenderDispatcher().getHeldItemRenderer();
                HeldItemRendererInvoker invoker = (HeldItemRendererInvoker) heldRenderer;
                VertexConsumerProvider.Immediate consumers = mc.getBufferBuilders().getEntityVertexConsumers();

                if (drawMain)
                {
                    invoker.bbs$renderFirstPersonItem(
                        player,
                        transition,
                        pitch,
                        Hand.MAIN_HAND,
                        swingProgress,
                        mainStack,
                        mainEquipProgress,
                        matrices,
                        consumers,
                        packedLight
                    );
                }

                if (drawOff)
                {
                    invoker.bbs$renderFirstPersonItem(
                        player,
                        transition,
                        pitch,
                        Hand.OFF_HAND,
                        0F,
                        offStack,
                        offEquipProgress,
                        matrices,
                        consumers,
                        packedLight
                    );
                }

                consumers.draw();
            }
            catch (Throwable ignored)
            {}
            finally
            {
                player.standInMorph.directForm = null;
                player.clearUse();

                mc.gameRenderer.getLightmapTextureManager().disable();
                RenderSystem.setProjectionMatrix(savedProjection, VertexSorter.BY_DISTANCE);
            }
        });
    }

    private static PovStandInPlayer getOrCreateStandIn(MinecraftClient mc)
    {
        GameProfile profile = mc.player != null ? mc.player.getGameProfile() : new GameProfile(STAND_IN_UUID, "Player");

        if (standIn == null || standIn.getWorld() != mc.world || !standIn.getGameProfile().equals(profile))
        {
            try
            {
                standIn = new PovStandInPlayer(mc.world, profile);
            }
            catch (Throwable t)
            {
                return null;
            }
        }

        return standIn;
    }

    private static ItemStack getRecordedSlotStack(Replay replay, IEntity actor, int slot, float replayTick)
    {
        if (replay != null && slot >= 0 && slot < replay.keyframes.hotbar.size())
        {
            KeyframeChannel<ItemStack> channel = replay.keyframes.hotbar.get(slot);

            if (!channel.isEmpty())
            {
                return ReplayItemUse.itemAt(channel, replayTick);
            }
        }

        ItemStack fallback = actor.getHotbarStack(slot);

        return fallback == null ? ItemStack.EMPTY : fallback;
    }

    private static ItemStack getRecordedMainStack(Replay replay, IEntity actor, int selectedSlot, float replayTick)
    {
        ItemStack slotStack = getRecordedSlotStack(replay, actor, selectedSlot, replayTick);

        if (!slotStack.isEmpty())
        {
            return slotStack;
        }

        ItemStack equipped = actor.getEquipmentStack(EquipmentSlot.MAINHAND);

        return equipped == null ? ItemStack.EMPTY : equipped;
    }

    private static ItemStack getRecordedOffStack(Replay replay, IEntity actor, float replayTick)
    {
        if (replay != null && !replay.keyframes.offHand.isEmpty())
        {
            return ReplayItemUse.itemAt(replay.keyframes.offHand, replayTick);
        }

        ItemStack equipped = actor.getEquipmentStack(EquipmentSlot.OFFHAND);

        return equipped == null ? ItemStack.EMPTY : equipped;
    }

    private static ItemUsePose.Use resolveItemUse(Replay replay, float replayTick, ItemStack stack, boolean mainHand)
    {
        if (replay == null || stack.isEmpty())
        {
            return null;
        }

        ItemUsePose.Use computed = ReplayItemUse.compute(replay, replayTick, mainHand);

        if (computed != null)
        {
            return computed;
        }

        /* Fallback to blazer_item_use string channel ("0,remaining,elapsed" / "1,remaining,elapsed") if recorded */
        BaseValue raw = replay.keyframes.get("blazer_item_use");

        if (raw instanceof KeyframeChannel<?> channel && !channel.isEmpty())
        {
            KeyframeSegment<?> seg = channel.find(replayTick);

            if (seg != null && seg.a.getValue() instanceof String s && !s.isEmpty())
            {
                String[] parts = s.split(",");

                if (parts.length == 3 && parts[0].equals(mainHand ? "0" : "1"))
                {
                    try
                    {
                        int remaining = Math.max(0, Integer.parseInt(parts[1]));
                        int elapsed = Math.max(0, Integer.parseInt(parts[2]));
                        UseAction action = stack.getUseAction();

                        if (action != UseAction.NONE)
                        {
                            float fractElapsed = elapsed + (replayTick - (float) Math.floor(replayTick));

                            return resolveUseRecord(action, fractElapsed, stack, Math.max(1F, elapsed + remaining));
                        }
                    }
                    catch (NumberFormatException ignored)
                    {}
                }
            }
        }

        return null;
    }

    private static ItemUsePose.Use resolveUseRecord(UseAction action, float elapsed, ItemStack stack, float window)
    {
        /* Construct via ReplayItemUse-compatible helper or reflection-free constructor?
         * Note: in 1.20.x Use has 4 args, in 1.21.1 Use has 5 args. Let's check constructors once. */
        try
        {
            java.lang.reflect.Constructor<?>[] ctors = ItemUsePose.Use.class.getDeclaredConstructors();

            for (java.lang.reflect.Constructor<?> ctor : ctors)
            {
                if (ctor.getParameterCount() == 4)
                {
                    return (ItemUsePose.Use) ctor.newInstance(action, elapsed, stack, window);
                }
                else if (ctor.getParameterCount() == 5)
                {
                    return (ItemUsePose.Use) ctor.newInstance(action, elapsed, stack, window, null);
                }
            }
        }
        catch (Throwable ignored)
        {}

        return null;
    }

    private static float computeSwingProgress(Replay replay, IEntity actor, float replayTick, float transition)
    {
        float best = actor.getHandSwingProgress(transition);

        if (replay == null)
        {
            return best;
        }

        final float swingDuration = 6F;

        for (Clip clip : replay.actions.get())
        {
            if (!(clip instanceof SwipeActionClip || clip instanceof AttackActionClip) || !clip.enabled.get())
            {
                continue;
            }

            ActionClip actionClip = (ActionClip) clip;
            int start = actionClip.tick.get();

            if (replayTick < start)
            {
                continue;
            }

            int freq = actionClip.frequency.get();

            if (freq <= 0)
            {
                float dt = replayTick - start;

                if (dt >= 0F && dt < swingDuration)
                {
                    best = Math.max(best, dt / swingDuration);
                }
            }
            else
            {
                int maxEnd = start + Math.max(1, actionClip.duration.get()) - 1;
                int k = (int) Math.floor((Math.min(replayTick, maxEnd) - start) / freq);
                float fire = start + k * freq;
                float dt = replayTick - fire;

                if (k >= 0 && dt >= 0F && dt < swingDuration)
                {
                    best = Math.max(best, dt / swingDuration);
                }
            }
        }

        return MathUtils.clamp(best, 0F, 1F);
    }

    private static float computeEquipProgress(Replay replay, int baseTick, float replayTick)
    {
        if (replay == null || replay.keyframes.selectedSlot.isEmpty())
        {
            return 0F;
        }

        int currentSlot = replay.keyframes.getSelectedSlot(baseTick);

        for (int t = baseTick; t > baseTick - 4 && t > 0; t--)
        {
            int prevSlot = replay.keyframes.getSelectedSlot(t - 1);

            if (prevSlot != currentSlot)
            {
                float elapsed = replayTick - t;

                return MathUtils.clamp(1F - elapsed / 4F, 0F, 1F);
            }
        }

        return 0F;
    }

    private static float computeOffhandEquipProgress(Replay replay, int baseTick, float replayTick)
    {
        if (replay == null || replay.keyframes.offHand.isEmpty())
        {
            return 0F;
        }

        ItemStack current = ReplayItemUse.itemAt(replay.keyframes.offHand, baseTick);

        for (int t = baseTick; t > baseTick - 4 && t > 0; t--)
        {
            ItemStack prev = ReplayItemUse.itemAt(replay.keyframes.offHand, t - 1);

            if (!ItemStack.areItemsEqual(current, prev))
            {
                float elapsed = replayTick - t;

                return MathUtils.clamp(1F - elapsed / 4F, 0F, 1F);
            }
        }

        return 0F;
    }

    private static class StandInMorph extends Morph
    {
        public Form directForm;

        public StandInMorph(PovStandInPlayer owner)
        {
            super(owner);
        }

        @Override
        public Form getForm()
        {
            return this.directForm;
        }
    }

    private static class PovStandInPlayer extends OtherClientPlayerEntity implements IMorphProvider
    {
        public final StandInMorph standInMorph;
        private boolean using;
        private Hand useHand = Hand.MAIN_HAND;
        private ItemStack useStack = ItemStack.EMPTY;
        private int useTimeLeft;

        public PovStandInPlayer(ClientWorld world, GameProfile profile)
        {
            super(world, profile);

            this.standInMorph = new StandInMorph(this);
        }

        public void configureUse(ItemStack stack, Hand hand, float elapsed)
        {
            if (stack == null || stack.isEmpty())
            {
                this.clearUse();

                return;
            }

            int maxUse = ItemUsePose.maxUseTime(stack, this);
            int left = Math.max(0, maxUse - (int) Math.floor(elapsed) - 1);

            this.using = true;
            this.useHand = hand;
            this.useStack = stack;
            this.useTimeLeft = left;
            this.activeItemStack = stack;
            this.itemUseTimeLeft = left;
            this.setLivingFlag(1, true);
        }

        public void clearUse()
        {
            this.using = false;
            this.useStack = ItemStack.EMPTY;
            this.useTimeLeft = 0;
            this.activeItemStack = ItemStack.EMPTY;
            this.itemUseTimeLeft = 0;
            this.setLivingFlag(1, false);
        }

        @Override
        public boolean isUsingItem()
        {
            return this.using && !this.useStack.isEmpty();
        }

        @Override
        public Hand getActiveHand()
        {
            return this.useHand;
        }

        @Override
        public ItemStack getActiveItem()
        {
            return this.using ? this.useStack : ItemStack.EMPTY;
        }

        @Override
        public int getItemUseTimeLeft()
        {
            return this.using ? this.useTimeLeft : 0;
        }

        public void copySkinPartsFrom(PlayerEntity source)
        {
            try
            {
                this.getDataTracker().set(PLAYER_MODEL_PARTS, source.getDataTracker().get(PLAYER_MODEL_PARTS));
            }
            catch (Throwable ignored)
            {}
        }

        @Override
        public Morph getMorph()
        {
            return this.standInMorph;
        }
    }
}
