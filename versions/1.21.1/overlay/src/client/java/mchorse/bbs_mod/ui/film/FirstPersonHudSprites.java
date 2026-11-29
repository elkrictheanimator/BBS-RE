package mchorse.bbs_mod.ui.film;

import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.util.Identifier;
import org.joml.Matrix4fStack;

/**
 * Version-specific HUD sprite helper (1.21.1 uses Identifier.ofVanilla GUI sprite atlas).
 */
public class FirstPersonHudSprites
{
    public static void runWithIdentityModelView(Runnable action)
    {
        Matrix4fStack mv = RenderSystem.getModelViewStack();

        mv.pushMatrix();
        mv.identity();
        RenderSystem.applyModelViewMatrix();

        try
        {
            action.run();
        }
        finally
        {
            mv.popMatrix();
            RenderSystem.applyModelViewMatrix();
        }
    }
    private static final Identifier HOTBAR = Identifier.ofVanilla("hud/hotbar");
    private static final Identifier HOTBAR_SELECTION = Identifier.ofVanilla("hud/hotbar_selection");
    private static final Identifier HOTBAR_OFFHAND_LEFT = Identifier.ofVanilla("hud/hotbar_offhand_left");
    private static final Identifier CROSSHAIR = Identifier.ofVanilla("hud/crosshair");

    private static final Identifier HEART_CONTAINER = Identifier.ofVanilla("hud/heart/container");
    private static final Identifier HEART_CONTAINER_BLINKING = Identifier.ofVanilla("hud/heart/container_blinking");
    private static final Identifier HEART_FULL = Identifier.ofVanilla("hud/heart/full");
    private static final Identifier HEART_HALF = Identifier.ofVanilla("hud/heart/half");

    private static final Identifier ARMOR_EMPTY = Identifier.ofVanilla("hud/armor_empty");
    private static final Identifier ARMOR_HALF = Identifier.ofVanilla("hud/armor_half");
    private static final Identifier ARMOR_FULL = Identifier.ofVanilla("hud/armor_full");

    private static final Identifier FOOD_EMPTY = Identifier.ofVanilla("hud/food_empty");
    private static final Identifier FOOD_HALF = Identifier.ofVanilla("hud/food_half");
    private static final Identifier FOOD_FULL = Identifier.ofVanilla("hud/food_full");

    private static final Identifier XP_BG = Identifier.ofVanilla("hud/experience_bar_background");
    private static final Identifier XP_PROGRESS = Identifier.ofVanilla("hud/experience_bar_progress");

    public static void drawHotbar(DrawContext ctx, int x, int y)
    {
        ctx.drawGuiTexture(HOTBAR, x, y, 182, 22);
    }

    public static void drawHotbarSelection(DrawContext ctx, int x, int y)
    {
        ctx.drawGuiTexture(HOTBAR_SELECTION, x, y, 24, 23);
    }

    public static void drawOffhandLeft(DrawContext ctx, int x, int y)
    {
        ctx.drawGuiTexture(HOTBAR_OFFHAND_LEFT, x, y, 29, 24);
    }

    public static void drawCrosshair(DrawContext ctx, int x, int y)
    {
        ctx.drawGuiTexture(CROSSHAIR, x, y, 15, 15);
    }

    public static void drawHeartContainer(DrawContext ctx, int x, int y, boolean blinking)
    {
        ctx.drawGuiTexture(blinking ? HEART_CONTAINER_BLINKING : HEART_CONTAINER, x, y, 9, 9);
    }

    public static void drawHeart(DrawContext ctx, int x, int y, boolean half)
    {
        ctx.drawGuiTexture(half ? HEART_HALF : HEART_FULL, x, y, 9, 9);
    }

    public static void drawArmor(DrawContext ctx, int x, int y, int state)
    {
        Identifier sprite = state == 2 ? ARMOR_FULL : (state == 1 ? ARMOR_HALF : ARMOR_EMPTY);

        ctx.drawGuiTexture(sprite, x, y, 9, 9);
    }

    public static void drawFood(DrawContext ctx, int x, int y, int state)
    {
        Identifier sprite = state == 2 ? FOOD_FULL : (state == 1 ? FOOD_HALF : FOOD_EMPTY);

        ctx.drawGuiTexture(sprite, x, y, 9, 9);
    }

    public static void drawXpBar(DrawContext ctx, int x, int y, int filledWidth)
    {
        ctx.drawGuiTexture(XP_BG, x, y, 182, 5);

        if (filledWidth > 0)
        {
            ctx.drawGuiTexture(XP_PROGRESS, 182, 5, 0, 0, x, y, filledWidth, 5);
        }
    }
}
