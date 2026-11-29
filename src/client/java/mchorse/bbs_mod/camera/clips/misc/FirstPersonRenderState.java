package mchorse.bbs_mod.camera.clips.misc;

import mchorse.bbs_mod.BBSModClient;
import mchorse.bbs_mod.camera.clips.CameraClipContext;
import mchorse.bbs_mod.camera.controller.CameraWorkCameraController;
import mchorse.bbs_mod.camera.controller.ICameraController;
import mchorse.bbs_mod.client.BBSRendering;
import mchorse.bbs_mod.cubic.animation.ItemUsePose;
import mchorse.bbs_mod.film.BaseFilmController;
import mchorse.bbs_mod.film.Film;
import mchorse.bbs_mod.film.replays.Replay;
import mchorse.bbs_mod.film.replays.ReplayItemUse;
import mchorse.bbs_mod.forms.entities.EntityState;
import mchorse.bbs_mod.forms.entities.IEntity;
import mchorse.bbs_mod.ui.dashboard.UIDashboard;
import mchorse.bbs_mod.ui.film.UIFilmPanel;
import mchorse.bbs_mod.ui.film.controller.UIFilmController;
import mchorse.bbs_mod.ui.framework.UIBaseMenu;
import mchorse.bbs_mod.ui.framework.UIScreen;
import mchorse.bbs_mod.utils.MathUtils;
import mchorse.bbs_mod.utils.clips.ClipContext;

import java.util.List;

/**
 * Per-frame resolved POV state for {@link FirstPersonClientClip}, shared by the camera clip,
 * actor body visibility filter, first-person hand renderer, and recorded HUD overlay.
 */
public class FirstPersonRenderState
{
    public static final String CLIP_DATA_KEY = "firstPersonFrame";

    private static Frame activeFrame;

    public static class Frame
    {
        public IEntity actor;
        public Replay replay;
        public Film film;
        public int baseTick;
        public float replayTick;
        public float transition;
        public int effectiveMode;
        public boolean showHand;
        public boolean showHud;
        public boolean showStatusBars;
        public float fov;
    }

    public static void clearActiveFrame()
    {
        activeFrame = null;
    }

    public static void recordFrame(ClipContext context, Frame frame)
    {
        if (context == null || frame == null)
        {
            return;
        }

        Frame holder = context.clipData.get(CLIP_DATA_KEY, Frame::new);

        holder.actor = frame.actor;
        holder.replay = frame.replay;
        holder.film = frame.film;
        holder.baseTick = frame.baseTick;
        holder.replayTick = frame.replayTick;
        holder.transition = frame.transition;
        holder.effectiveMode = frame.effectiveMode;
        holder.showHand = frame.showHand;
        holder.showHud = frame.showHud;
        holder.showStatusBars = frame.showStatusBars;
        holder.fov = frame.fov;

        if (!BBSRendering.isIrisShadowPass() && isPrimaryCameraContext(context))
        {
            activeFrame = holder;
        }
    }

    private static boolean isPrimaryCameraContext(ClipContext context)
    {
        ICameraController current = BBSModClient.getCameraController().getCurrent();

        if (current instanceof CameraWorkCameraController work && work.getContext() == context)
        {
            if (isEditorContextSuppressed(context))
            {
                return false;
            }

            return true;
        }

        UIBaseMenu menu = UIScreen.getCurrentMenu();

        if (menu instanceof UIDashboard dashboard && dashboard.getPanels().panel instanceof UIFilmPanel panel)
        {
            return panel.getRunner().getContext() == context && panel.getController().getPovMode() == UIFilmController.CAMERA_MODE_CAMERA;
        }

        return false;
    }

    public static boolean isEditorContextSuppressed(ClipContext context)
    {
        UIBaseMenu menu = UIScreen.getCurrentMenu();

        if (menu instanceof UIDashboard dashboard && dashboard.getPanels() != null && dashboard.getPanels().panel instanceof UIFilmPanel panel)
        {
            if (panel.getRunner() != null && panel.getController() != null
                && panel.getRunner().getContext() == context
                && panel.getController().getPovMode() != UIFilmController.CAMERA_MODE_CAMERA)
            {
                return true;
            }
        }

        return false;
    }

    public static Frame get(ClipContext context)
    {
        if (context == null || context.clipData == null || isEditorContextSuppressed(context))
        {
            return null;
        }

        Frame frame = context.clipData.peek(CLIP_DATA_KEY);

        return frame != null && frame.actor != null ? frame : null;
    }

    public static boolean hasCustomHand(ClipContext context)
    {
        try
        {
            return get(context) != null;
        }
        catch (Throwable ignored)
        {
            return false;
        }
    }

    public static boolean hasCustomHud(ClipContext context)
    {
        try
        {
            Frame frame = get(context);

            return frame != null && frame.showHud;
        }
        catch (Throwable ignored)
        {
            return false;
        }
    }

    public static boolean shouldHideEntity(Replay replay, IEntity entity)
    {
        if (BBSRendering.isIrisShadowPass() || activeFrame == null || activeFrame.effectiveMode != FirstPersonClip.MODE_FIRST)
        {
            return false;
        }

        if (entity != null && activeFrame.actor == entity)
        {
            return true;
        }

        return replay != null && activeFrame.replay == replay;
    }

    public static Frame resolve(FirstPersonClientClip clip, ClipContext context)
    {
        List<IEntity> entities = clip.getEntities(context);
        IEntity actor = entities.isEmpty() ? null : entities.get(0);
        Film film = null;
        Replay replay = null;

        CameraClipContext cameraContext = context instanceof CameraClipContext cc ? cc : null;

        /* 1. Try Film Editor context first */
        UIBaseMenu menu = UIScreen.getCurrentMenu();

        if (menu instanceof UIDashboard dashboard && dashboard.getPanels().panel instanceof UIFilmPanel panel && panel.getData() != null)
        {
            if (panel.getRunner().getContext() == context)
            {
                film = panel.getData();

                if (actor == null && cameraContext != null)
                {
                    Replay fpReplay = film.getFirstPersonReplay();

                    if (fpReplay != null)
                    {
                        actor = cameraContext.entities.get(fpReplay.getId());
                    }

                    if (actor == null && !cameraContext.entities.isEmpty())
                    {
                        actor = cameraContext.entities.values().iterator().next();
                    }
                }

                if (actor != null && cameraContext != null)
                {
                    for (Replay candidate : film.replays.getList())
                    {
                        if (cameraContext.entities.get(candidate.getId()) == actor)
                        {
                            replay = candidate;

                            break;
                        }
                    }
                }
            }
        }

        /* 2. Try playing WorldFilmControllers */
        if (film == null && BBSModClient.getFilms() != null)
        {
            for (BaseFilmController controller : BBSModClient.getFilms().getControllers())
            {
                if (controller.film == null)
                {
                    continue;
                }

                boolean matchesClips = context.clips != null && controller.film.camera == context.clips;
                boolean matchesActor = actor != null && controller.getEntities().containsValue(actor);

                if (matchesClips || matchesActor)
                {
                    film = controller.film;

                    if (actor == null)
                    {
                        Replay fpReplay = film.getFirstPersonReplay();

                        if (fpReplay != null)
                        {
                            actor = cameraContext != null ? cameraContext.entities.get(fpReplay.getId()) : null;

                            if (actor == null)
                            {
                                actor = controller.getEntities().get(fpReplay.getId());
                            }
                        }

                        if (actor == null && cameraContext != null && !cameraContext.entities.isEmpty())
                        {
                            actor = cameraContext.entities.values().iterator().next();
                        }

                        if (actor == null && !controller.getEntities().isEmpty())
                        {
                            actor = controller.getEntities().values().iterator().next();
                        }
                    }

                    for (Replay candidate : film.replays.getList())
                    {
                        IEntity camEntity = cameraContext == null ? null : cameraContext.entities.get(candidate.getId());
                        IEntity ctrlEntity = controller.getEntities().get(candidate.getId());

                        if (actor != null && (camEntity == actor || ctrlEntity == actor))
                        {
                            replay = candidate;

                            break;
                        }
                    }

                    break;
                }
            }
        }

        /* 3. Final fallback to first entity in camera context */
        if (actor == null && cameraContext != null && !cameraContext.entities.isEmpty())
        {
            actor = cameraContext.entities.values().iterator().next();
        }

        if (actor == null)
        {
            return null;
        }

        int baseTick = replay != null ? replay.getTick(context.ticks) : context.ticks;
        float replayTick = baseTick + context.transition;
        int effectiveMode = clip.mode.get();

        if (clip.recordedPerspective.get() && replay != null)
        {
            effectiveMode = replay.keyframes.getRecordedPerspective(replayTick, effectiveMode);
        }

        effectiveMode = MathUtils.clamp(effectiveMode, FirstPersonClip.MODE_FIRST, FirstPersonClip.MODE_THIRD_FRONT);

        float fov = clip.fov.get();

        if (clip.dynamicFov.get() && replay != null)
        {
            fov = applyDynamicFov(fov, replay, baseTick, context.transition, replayTick);
        }

        Frame frame = new Frame();

        frame.actor = actor;
        frame.replay = replay;
        frame.film = film;
        frame.baseTick = baseTick;
        frame.replayTick = replayTick;
        frame.transition = context.transition;
        frame.effectiveMode = effectiveMode;
        frame.showHand = clip.showHand.get() && effectiveMode == FirstPersonClip.MODE_FIRST;
        frame.showHud = clip.showHud.get();
        frame.showStatusBars = clip.showStatusBars.get();
        frame.fov = fov;

        return frame;
    }

    /**
     * Smoothly eases eye-height changes across sneaking/swimming/gliding transitions the same way
     * vanilla's {@code Camera.updateEyeHeight()} eases by 0.5 per tick, returning the delta from
     * {@code actor.getEyeHeight()} so custom morph eye heights remain intact.
     */
    public static float computeSmoothEyeDelta(IEntity actor, Replay replay, int baseTick, float transition)
    {
        if (replay == null || actor == null)
        {
            return 0F;
        }

        float currentInstant = targetPoseEyeHeight(replay, baseTick);
        float eased = targetPoseEyeHeight(replay, baseTick - 8);
        float prevEased = eased;

        for (int t = baseTick - 7; t <= baseTick; t++)
        {
            prevEased = eased;
            eased += (targetPoseEyeHeight(replay, t) - eased) * 0.5F;
        }

        float smooth = prevEased + (eased - prevEased) * transition;

        return smooth - currentInstant;
    }

    private static float targetPoseEyeHeight(Replay replay, int tick)
    {
        boolean gliding = EntityState.isOn(replay.keyframes.state(EntityState.GLIDING).interpolate(tick));
        boolean swimming = EntityState.isOn(replay.keyframes.state(EntityState.SWIMMING).interpolate(tick));

        if (gliding || swimming)
        {
            return 0.4F;
        }

        boolean sneaking = EntityState.isOn(replay.keyframes.state(EntityState.SNEAKING).interpolate(tick));

        return sneaking ? 1.27F : 1.62F;
    }

    private static float applyDynamicFov(float baseFov, Replay replay, int baseTick, float transition, float replayTick)
    {
        /* Smooth sprint FOV boost (vanilla eases FOV multiplier by 0.5 per tick toward +10%) */
        float easedMult = sprintTargetMultiplier(replay, baseTick - 6);
        float prevMult = easedMult;

        for (int t = baseTick - 5; t <= baseTick; t++)
        {
            prevMult = easedMult;
            easedMult += (sprintTargetMultiplier(replay, t) - easedMult) * 0.5F;
        }

        float mult = prevMult + (easedMult - prevMult) * transition;

        /* Bow draw zoom */
        ItemUsePose.Use mainUse = ReplayItemUse.compute(replay, replayTick, true);
        ItemUsePose.Use offUse = mainUse != null ? null : ReplayItemUse.compute(replay, replayTick, false);
        ItemUsePose.Use active = mainUse != null ? mainUse : offUse;

        if (active != null && active.action() != null && "BOW".equals(active.action().name()))
        {
            float pull = Math.min(1F, active.elapsed() / 20F);

            mult *= 1F - (pull * pull) * 0.15F;
        }

        return MathUtils.clamp(baseFov * mult, 10F, 170F);
    }

    private static float sprintTargetMultiplier(Replay replay, int tick)
    {
        return EntityState.isOn(replay.keyframes.state(EntityState.SPRINTING).interpolate(tick)) ? 1.10F : 1.0F;
    }
}
