package mchorse.bbs_mod.ui.film;

import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.Identifier;

/**
 * Version-specific HUD sprite helper (1.20.1 / 1.20.1-forge uses widgets.png & icons.png).
 */
public class FirstPersonHudSprites
{
    public static void runWithIdentityModelView(Runnable action)
    {
        MatrixStack mv = RenderSystem.getModelViewStack();

        mv.push();
        mv.peek().getPositionMatrix().identity();
        mv.peek().getNormalMatrix().identity();
        RenderSystem.applyModelViewMatrix();

        try
        {
            action.run();
        }
        finally
        {
            mv.pop();
            RenderSystem.applyModelViewMatrix();
        }
    }
    private static final Identifier WIDGETS = new Identifier("textures/gui/widgets.png");
    private static final Identifier ICONS = new Identifier("textures/gui/icons.png");

    public static void drawHotbar(DrawContext ctx, int x, int y)
    {
        ctx.drawTexture(WIDGETS, x, y, 0, 0, 182, 22);
    }

    public static void drawHotbarSelection(DrawContext ctx, int x, int y)
    {
        ctx.drawTexture(WIDGETS, x, y, 0, 22, 24, 24);
    }

    public static void drawOffhandLeft(DrawContext ctx, int x, int y)
    {
        ctx.drawTexture(WIDGETS, x, y, 24, 22, 29, 24);
    }

    public static void drawCrosshair(DrawContext ctx, int x, int y)
    {
        ctx.drawTexture(ICONS, x, y, 0, 0, 15, 15);
    }

    public static void drawHeartContainer(DrawContext ctx, int x, int y, boolean blinking)
    {
        ctx.drawTexture(ICONS, x, y, blinking ? 25 : 16, 0, 9, 9);
    }

    public static void drawHeart(DrawContext ctx, int x, int y, boolean half)
    {
        ctx.drawTexture(ICONS, x, y, half ? 61 : 52, 0, 9, 9);
    }

    public static void drawArmor(DrawContext ctx, int x, int y, int state)
    {
        int u = state == 2 ? 34 : (state == 1 ? 25 : 16);

        ctx.drawTexture(ICONS, x, y, u, 9, 9, 9);
    }

    public static void drawFood(DrawContext ctx, int x, int y, int state)
    {
        int u = state == 2 ? 52 : (state == 1 ? 61 : 16);

        ctx.drawTexture(ICONS, x, y, u, 27, 9, 9);
    }

    public static void drawXpBar(DrawContext ctx, int x, int y, int filledWidth)
    {
        ctx.drawTexture(ICONS, x, y, 0, 64, 182, 5);

        if (filledWidth > 0)
        {
            ctx.drawTexture(ICONS, x, y, 0, 69, filledWidth, 5);
        }
    }
}
