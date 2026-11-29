package mchorse.bbs_mod.camera.clips.misc;

import mchorse.bbs_mod.camera.Camera;
import mchorse.bbs_mod.camera.data.Point;
import mchorse.bbs_mod.camera.data.Position;
import mchorse.bbs_mod.forms.entities.IEntity;
import mchorse.bbs_mod.ui.film.controller.ActorCamera;
import mchorse.bbs_mod.utils.MathUtils;
import mchorse.bbs_mod.utils.clips.Clip;
import mchorse.bbs_mod.utils.clips.ClipContext;
import org.joml.Vector3f;

public class FirstPersonClientClip extends FirstPersonClip
{
    @Override
    protected void applyClip(ClipContext context, Position position)
    {
        FirstPersonRenderState.Frame frame = FirstPersonRenderState.resolve(this, context);

        if (frame == null || frame.actor == null)
        {
            return;
        }

        FirstPersonRenderState.recordFrame(context, frame);

        IEntity actor = frame.actor;
        Camera camera = new Camera();
        int mode = frame.effectiveMode;

        if (mode == MODE_FIRST)
        {
            ActorCamera.firstPerson(camera, actor, context.transition);
        }
        else
        {
            ActorCamera.thirdPerson(camera, actor, context.transition, mode == MODE_THIRD_BACK);
        }

        /* Smoothly ease sneak/swim/glide eye height transitions instead of single-tick snapping */
        float eyeDelta = FirstPersonRenderState.computeSmoothEyeDelta(actor, frame.replay, frame.baseTick, context.transition);

        if (eyeDelta != 0F)
        {
            camera.position.y += eyeDelta;
        }

        float rollDeg = frame.replay != null
            ? frame.replay.keyframes.roll.interpolate(frame.replayTick).floatValue()
            : actor.getRoll();

        /* Offset is in the camera's own orthonormal frame: x right, y up, z forward */
        Point offset = this.offset.get();

        if (offset.x != 0 || offset.y != 0 || offset.z != 0)
        {
            Vector3f forward = camera.getLookDirection();

            if (forward.lengthSquared() > 1.0E-8F)
            {
                forward.normalize();
            }
            else
            {
                forward.set(0F, 0F, 1F);
            }

            Vector3f right = new Vector3f(forward).cross(0F, 1F, 0F);

            if (right.lengthSquared() > 1.0E-8F)
            {
                right.normalize();
            }
            else
            {
                float yaw = camera.rotation.y;

                right.set((float) Math.cos(yaw), 0F, (float) Math.sin(yaw));
            }

            Vector3f up = new Vector3f(right).cross(forward);

            if (up.lengthSquared() > 1.0E-8F)
            {
                up.normalize();
            }
            else
            {
                up.set(0F, 1F, 0F);
            }

            if (rollDeg != 0F)
            {
                float rad = MathUtils.toRad(rollDeg);

                right.rotateAxis(rad, forward.x, forward.y, forward.z);
                up.rotateAxis(rad, forward.x, forward.y, forward.z);
            }

            camera.position.x += right.x * offset.x + up.x * offset.y + forward.x * offset.z;
            camera.position.y += right.y * offset.x + up.y * offset.y + forward.y * offset.z;
            camera.position.z += right.z * offset.x + up.z * offset.y + forward.z * offset.z;
        }

        position.set(camera);
        position.angle.roll = rollDeg;
        position.angle.fov = frame.fov;
    }

    @Override
    protected Clip create()
    {
        return new FirstPersonClientClip();
    }
}
