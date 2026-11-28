package mchorse.bbs_mod.ui.film;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.systems.VertexSorter;
import mchorse.bbs_mod.camera.clips.misc.FirstPersonClip;
import mchorse.bbs_mod.camera.clips.misc.FirstPersonRenderState;
import mchorse.bbs_mod.client.BBSRendering;
import mchorse.bbs_mod.film.Film;
import mchorse.bbs_mod.film.replays.Replay;
import mchorse.bbs_mod.film.replays.ReplayItemUse;
import mchorse.bbs_mod.film.replays.ReplayKeyframes;
import mchorse.bbs_mod.forms.entities.IEntity;
import mchorse.bbs_mod.ui.framework.elements.utils.Batcher2D;
import mchorse.bbs_mod.utils.MathUtils;
import mchorse.bbs_mod.utils.clips.ClipContext;
import mchorse.bbs_mod.utils.colors.Colors;
import mchorse.bbs_mod.utils.keyframes.KeyframeChannel;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.item.ArmorItem;
import net.minecraft.item.ItemStack;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;

/**
 * Renders the target replay's recorded hotbar (all 9 slots + selected slot + offhand + stack counts
 * + durability + selected item name), crosshair, and optional HP/Armor/Hunger/XP bars into the
 * active world/preview/export framebuffer via {@link FrameOverlays}.
 */
public class FirstPersonHudRenderer
{
    private static boolean loggedError;

    public static void render(MatrixStack unusedStack, Batcher2D unusedBatcher, ClipContext context)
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
                com.mojang.logging.LogUtils.getLogger().error("[BBS POV] Failed to render first-person HUD", t);
            }
        }
    }

    private static void renderInternal(ClipContext context)
    {
        FirstPersonRenderState.Frame frame = FirstPersonRenderState.get(context);

        if (frame == null || !frame.showHud || BBSRendering.isIrisShadowPass())
        {
            return;
        }

        MinecraftClient mc = MinecraftClient.getInstance();

        if (mc.world == null || mc.textRenderer == null)
        {
            return;
        }

        net.minecraft.client.gl.Framebuffer fb = mc.getFramebuffer();
        int guiW;
        int guiH;

        if (BBSRendering.isCustomSize())
        {
            int targetW = Math.max(1, BBSRendering.getVideoWidth());
            int targetH = Math.max(1, BBSRendering.getVideoHeight());
            int scale = computeHudScale(targetW, targetH);

            guiW = Math.max(200, Math.round(targetW / (float) scale));
            guiH = Math.max(120, Math.round(targetH / (float) scale));
        }
        else
        {
            guiW = Math.max(200, mc.getWindow().getScaledWidth());
            guiH = Math.max(120, mc.getWindow().getScaledHeight());
        }

        Matrix4f savedProj = new Matrix4f(RenderSystem.getProjectionMatrix());
        Matrix4f ortho = new Matrix4f().ortho(0F, guiW, guiH, 0F, -1000F, 3000F);
        final int finalGuiW = guiW;
        final int finalGuiH = guiH;

        FirstPersonHudSprites.runWithIdentityModelView(() ->
        {
            RenderSystem.setProjectionMatrix(ortho, VertexSorter.BY_Z);
            RenderSystem.disableDepthTest();
            RenderSystem.depthFunc(GL11.GL_LEQUAL);
            RenderSystem.disableCull();
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            RenderSystem.setShaderColor(1F, 1F, 1F, 1F);

            DrawContext ctx = new DrawContext(mc, mc.getBufferBuilders().getEntityVertexConsumers());

            try
            {
                Replay replay = frame.replay;
                IEntity actor = frame.actor;
                Film film = frame.film;
                float replayTick = frame.replayTick;
                int selectedSlot = replay != null ? replay.keyframes.getSelectedSlot(replayTick) : MathUtils.clamp(actor.getSelectedSlot(), 0, 8);

                /* 1. Crosshair in 1st person */
                if (frame.effectiveMode == FirstPersonClip.MODE_FIRST)
                {
                    RenderSystem.enableBlend();
                    RenderSystem.defaultBlendFunc();
                    FirstPersonHudSprites.drawCrosshair(ctx, (finalGuiW - 15) / 2, (finalGuiH - 15) / 2);
                }

                /* 2. 9-slot Hotbar + Selected Slot Highlight + Off-Hand Slot */
                int hotbarX = finalGuiW / 2 - 91;
                int hotbarY = finalGuiH - 22;

                ItemStack offHandStack = getOffHandStack(replay, actor, replayTick);

                RenderSystem.enableBlend();
                RenderSystem.defaultBlendFunc();
                FirstPersonHudSprites.drawHotbar(ctx, hotbarX, hotbarY);
                FirstPersonHudSprites.drawHotbarSelection(ctx, hotbarX - 1 + selectedSlot * 20, hotbarY - 1);

                if (!offHandStack.isEmpty())
                {
                    FirstPersonHudSprites.drawOffhandLeft(ctx, hotbarX - 29, hotbarY - 1);
                }

                /* 3. Optional Status Bars (HP, Armor, Hunger, XP) */
                if (frame.showStatusBars)
                {
                    renderStatusBars(ctx, mc.textRenderer, film, replay, actor, finalGuiW, finalGuiH, replayTick);
                }

                ctx.draw();

                /* 4. Hotbar & Offhand Item Icons + Counts + Durability Bars */
                for (int slot = 0; slot < ReplayKeyframes.HOTBAR_SIZE; slot++)
                {
                    ItemStack stack = getSlotStack(replay, actor, slot, selectedSlot, replayTick);

                    if (!stack.isEmpty())
                    {
                        int itemX = hotbarX + 3 + slot * 20;
                        int itemY = hotbarY + 3;

                        ctx.drawItem(stack, itemX, itemY);
                        ctx.drawItemInSlot(mc.textRenderer, stack, itemX, itemY);
                    }
                }

                if (!offHandStack.isEmpty())
                {
                    int offX = hotbarX - 26;
                    int offY = hotbarY + 3;

                    ctx.drawItem(offHandStack, offX, offY);
                    ctx.drawItemInSlot(mc.textRenderer, offHandStack, offX, offY);
                }

                /* 5. Selected item tooltip fade above hotbar when switching slots */
                renderSelectedItemTooltip(ctx, mc.textRenderer, replay, actor, selectedSlot, frame.baseTick, replayTick, finalGuiW, finalGuiH, frame.showStatusBars);

                ctx.draw();
            }
            catch (Throwable ignored)
            {}
            finally
            {
                RenderSystem.setShaderColor(1F, 1F, 1F, 1F);
                RenderSystem.enableDepthTest();
                RenderSystem.setProjectionMatrix(savedProj, VertexSorter.BY_DISTANCE);
            }
        });
    }

    private static int computeHudScale(int targetW, int targetH)
    {
        int scale = 1;

        while (scale < 4 && targetW / (scale + 1) >= 320 && targetH / (scale + 1) >= 200)
        {
            scale += 1;
        }

        /* At 1080p, scale 3 (640x360) matches standard YouTube/cinematic Minecraft HUD proportions cleanly */
        if (targetH >= 1000 && targetH < 1400 && scale > 3)
        {
            scale = 3;
        }

        return scale;
    }

    private static void renderStatusBars(DrawContext ctx, TextRenderer font, Film film, Replay replay, IEntity actor, int guiW, int guiH, float replayTick)
    {
        float hp = film != null ? MathUtils.clamp(film.hp.get(), 0F, 20F) : 20F;
        int food = film != null ? MathUtils.clamp(Math.round(film.hunger.get()), 0, 20) : 20;
        int xpLevel = film != null ? Math.max(0, film.xpLevel.get()) : 0;
        float xpProgress = film != null ? MathUtils.clamp(film.xpProgress.get(), 0F, 1F) : 0F;
        int armor = computeArmorPoints(replay, actor, replayTick);
        int hurtTimer = replay != null ? replay.keyframes.damage.interpolate(replayTick).intValue() : actor.getHurtTimer();
        boolean blinking = hurtTimer > 0 && (hurtTimer / 3) % 2 == 1;

        int leftX = guiW / 2 - 91;
        int rightX = guiW / 2 + 91;
        int xpY = guiH - 29;
        int barsY = guiH - 39;

        /* XP Bar & Level */
        int filledXp = (int) (xpProgress * 183F);

        FirstPersonHudSprites.drawXpBar(ctx, leftX, xpY, MathUtils.clamp(filledXp, 0, 182));

        if (xpLevel > 0)
        {
            String lvl = String.valueOf(xpLevel);
            int tx = (guiW - font.getWidth(lvl)) / 2;
            int ty = guiH - 35;

            ctx.drawText(font, lvl, tx + 1, ty, 0xFF000000, false);
            ctx.drawText(font, lvl, tx - 1, ty, 0xFF000000, false);
            ctx.drawText(font, lvl, tx, ty + 1, 0xFF000000, false);
            ctx.drawText(font, lvl, tx, ty - 1, 0xFF000000, false);
            ctx.drawText(font, lvl, tx, ty, 0xFF80FF20, false);
        }

        /* Hearts (10 hearts = 20 HP) */
        int hpInt = Math.round(hp);

        for (int i = 0; i < 10; i++)
        {
            int hx = leftX + i * 8;

            FirstPersonHudSprites.drawHeartContainer(ctx, hx, barsY, blinking);

            if (i * 2 + 1 < hpInt)
            {
                FirstPersonHudSprites.drawHeart(ctx, hx, barsY, false);
            }
            else if (i * 2 + 1 == hpInt)
            {
                FirstPersonHudSprites.drawHeart(ctx, hx, barsY, true);
            }
        }

        /* Armor above hearts when > 0 */
        if (armor > 0)
        {
            int armorY = barsY - 10;

            for (int i = 0; i < 10; i++)
            {
                int ax = leftX + i * 8;
                int state = i * 2 + 1 < armor ? 2 : (i * 2 + 1 == armor ? 1 : 0);

                FirstPersonHudSprites.drawArmor(ctx, ax, armorY, state);
            }
        }

        /* Hunger drumsticks on right */
        for (int i = 0; i < 10; i++)
        {
            int fx = rightX - i * 8 - 9;
            int state = i * 2 + 1 < food ? 2 : (i * 2 + 1 == food ? 1 : 0);

            FirstPersonHudSprites.drawFood(ctx, fx, barsY, state);
        }
    }

    private static int computeArmorPoints(Replay replay, IEntity actor, float replayTick)
    {
        int total = 0;
        EquipmentSlot[] slots = {EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET};

        for (EquipmentSlot slot : slots)
        {
            ItemStack stack = ItemStack.EMPTY;

            if (replay != null)
            {
                KeyframeChannel<ItemStack> channel = replay.keyframes.getEquipmentChannel(slot);

                if (channel != null && !channel.isEmpty())
                {
                    stack = ReplayItemUse.itemAt(channel, replayTick);
                }
            }

            if (stack.isEmpty() && actor != null)
            {
                ItemStack eq = actor.getEquipmentStack(slot);

                if (eq != null)
                {
                    stack = eq;
                }
            }

            if (!stack.isEmpty() && stack.getItem() instanceof ArmorItem armorItem)
            {
                total += armorItem.getProtection();
            }
        }

        return MathUtils.clamp(total, 0, 20);
    }

    private static void renderSelectedItemTooltip(
        DrawContext ctx,
        TextRenderer font,
        Replay replay,
        IEntity actor,
        int selectedSlot,
        int baseTick,
        float replayTick,
        int guiW,
        int guiH,
        boolean statusBars
    )
    {
        if (replay == null)
        {
            return;
        }

        ItemStack current = getSlotStack(replay, actor, selectedSlot, selectedSlot, replayTick);

        if (current.isEmpty())
        {
            return;
        }

        /* Show selected item name for 40 ticks (last 10 ticks fading out) after a slot/item change */
        int changeTick = -1;

        for (int t = baseTick; t > baseTick - 40 && t > 0; t--)
        {
            int prevSlot = replay.keyframes.getSelectedSlot(t - 1);
            ItemStack prevStack = getSlotStack(replay, actor, prevSlot, prevSlot, t - 1);

            if (prevSlot != selectedSlot || !ItemStack.areItemsEqual(current, prevStack))
            {
                changeTick = t;

                break;
            }
        }

        if (changeTick < 0)
        {
            return;
        }

        float age = replayTick - changeTick;

        if (age < 0F || age >= 40F)
        {
            return;
        }

        float alpha = age < 30F ? 1F : (40F - age) / 10F;
        int a = MathUtils.clamp((int) (alpha * 255F), 0, 255);

        if (a <= 8)
        {
            return;
        }

        String name = current.getName().getString();
        int tx = (guiW - font.getWidth(name)) / 2;
        int ty = guiH - (statusBars ? 59 : 38);

        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        ctx.drawTextWithShadow(font, name, tx, ty, (a << 24) | 0xFFFFFF);
    }

    private static ItemStack getSlotStack(Replay replay, IEntity actor, int slot, int selectedSlot, float replayTick)
    {
        if (replay != null && slot >= 0 && slot < replay.keyframes.hotbar.size())
        {
            KeyframeChannel<ItemStack> channel = replay.keyframes.hotbar.get(slot);

            if (!channel.isEmpty())
            {
                return ReplayItemUse.itemAt(channel, replayTick);
            }
        }

        if (actor != null)
        {
            ItemStack hotbar = actor.getHotbarStack(slot);

            if (hotbar != null && !hotbar.isEmpty())
            {
                return hotbar;
            }

            if (slot == selectedSlot)
            {
                ItemStack main = actor.getEquipmentStack(EquipmentSlot.MAINHAND);

                if (main != null)
                {
                    return main;
                }
            }
        }

        return ItemStack.EMPTY;
    }

    private static ItemStack getOffHandStack(Replay replay, IEntity actor, float replayTick)
    {
        if (replay != null && !replay.keyframes.offHand.isEmpty())
        {
            return ReplayItemUse.itemAt(replay.keyframes.offHand, replayTick);
        }

        if (actor != null)
        {
            ItemStack off = actor.getEquipmentStack(EquipmentSlot.OFFHAND);

            if (off != null)
            {
                return off;
            }
        }

        return ItemStack.EMPTY;
    }
}
