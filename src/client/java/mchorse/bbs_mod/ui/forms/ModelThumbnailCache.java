package mchorse.bbs_mod.ui.forms;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.systems.VertexSorter;
import mchorse.bbs_mod.BBSMod;
import mchorse.bbs_mod.BBSModClient;
import mchorse.bbs_mod.client.BBSRendering;
import mchorse.bbs_mod.cubic.model.ModelManager;
import mchorse.bbs_mod.cubic.model.ModelSetupQueue;
import mchorse.bbs_mod.forms.FormUtilsClient;
import mchorse.bbs_mod.forms.forms.ModelForm;
import mchorse.bbs_mod.forms.renderers.utils.RenderFrame;
import mchorse.bbs_mod.graphics.texture.Texture;
import mchorse.bbs_mod.resources.Link;
import mchorse.bbs_mod.ui.framework.UIContext;
import mchorse.bbs_mod.utils.PNGEncoder;
import mchorse.bbs_mod.utils.colors.Color;
import mchorse.bbs_mod.utils.colors.Colors;
import mchorse.bbs_mod.utils.pose.Transform;
import mchorse.bbs_mod.utils.resources.Pixels;
import net.minecraft.client.util.math.MatrixStack;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL30;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;

import java.io.File;
import java.io.FileInputStream;
import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.LinkedBlockingDeque;

/**
 * Persistent disk + GPU thumbnail cache for default {@link ModelForm} picker cells.
 *
 * <p>Eliminates both repeat 3D mesh rendering on integrated GPUs (Intel HD 520) and
 * repeat multi-megabyte {@code .bbs.json} parsing across game sessions: once a model's
 * 96x96 thumbnail is saved under {@code config/bbs/thumbnails/models/}, opening a folder
 * loads the tiny PNG off-thread in &lt;0.5 ms without ever parsing the 3D model.</p>
 */
public class ModelThumbnailCache
{
    public static final int THUMB_SIZE = 96;
    private static final String CACHE_VERSION = "v1";

    private static final int STATE_UNCHECKED = 0;
    private static final int STATE_CHECKING_DISK = 1;
    private static final int STATE_NEEDS_BAKE = 2;
    private static final int STATE_READY = 3;

    private static final Map<String, Entry> ENTRIES = new ConcurrentHashMap<>();
    private static final LinkedBlockingDeque<Runnable> IO_QUEUE = new LinkedBlockingDeque<>();
    private static Thread ioThread;

    private static int bakeFbo = -1;
    private static int bakeColorTex = -1;
    private static int bakeDepthRbo = -1;
    private static long lastBakeEpoch = -1L;
    private static ModelForm sharedBakeForm;

    private static class Entry
    {
        volatile int state = STATE_UNCHECKED;
        volatile Texture texture;
        volatile File diskFile;
    }

    public static boolean hasReadyThumbnail(String modelId)
    {
        if (modelId == null || modelId.isEmpty())
        {
            return false;
        }

        Entry entry = ENTRIES.get(modelId);

        return entry != null && entry.state == STATE_READY && entry.texture != null && entry.texture.isValid();
    }

    public static boolean isPlainDefaultModelForm(ModelForm form)
    {
        if (form == null)
        {
            return false;
        }

        String modelId = form.model.get();

        if (modelId == null || modelId.isEmpty())
        {
            return false;
        }

        if (form.texture.get() != null || !form.materialTextures.get().isEmpty())
        {
            return false;
        }

        if (!form.pose.get().transforms.isEmpty() || !form.poseOverlay.get().transforms.isEmpty())
        {
            return false;
        }

        if (!form.parts.getAll().isEmpty() || !form.shapeKeys.get().shapeKeys.isEmpty())
        {
            return false;
        }

        Color c = form.color.get();

        if (Math.abs(c.r - 1F) > 0.001F || Math.abs(c.g - 1F) > 0.001F || Math.abs(c.b - 1F) > 0.001F || Math.abs(c.a - 1F) > 0.001F)
        {
            return false;
        }

        return Transform.DEFAULT.equals(form.transform.get());
    }

    /**
     * Render a cached 2D thumbnail if available, or coordinate non-blocking disk lookup / 1-per-frame
     * offscreen bake. Returns {@code true} if the cell's visual content (thumbnail) was drawn, or
     * {@code false} if the caller should draw a lightweight placeholder.
     */
    public static boolean tryRender(ModelForm form, UIContext context, int x1, int y1, int x2, int y2, boolean priority, boolean activelyScrolling)
    {
        String modelId = form.model.get();

        if (modelId == null || modelId.isEmpty())
        {
            return false;
        }

        Entry entry = ENTRIES.computeIfAbsent(modelId, (k) -> new Entry());
        int state = entry.state;

        if (state == STATE_READY)
        {
            Texture tex = entry.texture;

            if (tex != null && tex.isValid())
            {
                drawCenteredSquare(tex, context, x1, y1, x2, y2);

                return true;
            }

            entry.state = STATE_UNCHECKED;
            state = STATE_UNCHECKED;
        }

        if (state == STATE_UNCHECKED)
        {
            entry.state = STATE_CHECKING_DISK;
            scheduleDiskCheck(modelId, entry, priority);

            return false;
        }

        if (state == STATE_CHECKING_DISK)
        {
            return false;
        }

        /* STATE_NEEDS_BAKE: disk had no cached PNG, so we need the parsed 3D model once */
        ModelManager models = BBSModClient.getModels();

        if (models.isPreviewReady(modelId))
        {
            long epoch = RenderFrame.getEpoch();

            if (lastBakeEpoch != epoch)
            {
                lastBakeEpoch = epoch;

                if (bakeModelThumbnail(modelId, form.uiScale.get(), entry, context))
                {
                    Texture tex = entry.texture;

                    if (tex != null && tex.isValid())
                    {
                        drawCenteredSquare(tex, context, x1, y1, x2, y2);

                        return true;
                    }
                }
            }

            FormUtilsClient.renderPreview(form, context, x1, y1, x2, y2);

            return true;
        }

        if (!models.isModelFailed(modelId) && (!activelyScrolling || priority))
        {
            models.requestPreview(modelId, priority);
        }

        return false;
    }

    private static void drawCenteredSquare(Texture tex, UIContext context, int x1, int y1, int x2, int y2)
    {
        int w = x2 - x1;
        int h = y2 - y1;

        if (w <= 2 || h <= 2)
        {
            return;
        }

        int side = Math.min(w, h);
        int dx = x1 + (w - side) / 2;
        int dy = y1 + (h - side) / 2;

        context.batcher.texturedBox(tex, Colors.WHITE, dx, dy, side, side, 0F, 0F, tex.width, tex.height, tex.width, tex.height);
    }

    private static synchronized void ensureIoThread()
    {
        if (ioThread == null || !ioThread.isAlive())
        {
            ioThread = new Thread(ModelThumbnailCache::ioLoop, "BBS thumbnail cache");
            ioThread.setDaemon(true);
            ioThread.setPriority(Thread.MIN_PRIORITY);
            ioThread.start();
        }
    }

    private static void ioLoop()
    {
        while (true)
        {
            try
            {
                Runnable task = IO_QUEUE.takeFirst();

                task.run();
            }
            catch (InterruptedException e)
            {
                return;
            }
            catch (Throwable ignored)
            {}
        }
    }

    private static void scheduleDiskCheck(String modelId, Entry entry, boolean priority)
    {
        ensureIoThread();

        Runnable job = () ->
        {
            if (ENTRIES.get(modelId) != entry)
            {
                return;
            }

            File cacheFile = resolveCacheFile(modelId);

            entry.diskFile = cacheFile;

            if (cacheFile != null && cacheFile.isFile() && cacheFile.length() > 64)
            {
                try (FileInputStream stream = new FileInputStream(cacheFile))
                {
                    Pixels pixels = Pixels.fromPNGStream(stream);

                    if (pixels != null && pixels.getBuffer() != null && pixels.width > 0 && pixels.height > 0)
                    {
                        ModelSetupQueue.add(() ->
                        {
                            if (ENTRIES.get(modelId) != entry)
                            {
                                pixels.delete();

                                return;
                            }

                            try
                            {
                                Texture tex = Texture.textureFromPixels(pixels, GL11.GL_LINEAR);

                                tex.bind();
                                tex.setWrap(GL13.GL_CLAMP_TO_EDGE);
                                tex.unbind();

                                Texture old = entry.texture;

                                entry.texture = tex;
                                entry.state = STATE_READY;

                                if (old != null && old.isValid())
                                {
                                    old.delete();
                                }
                            }
                            catch (Throwable t)
                            {
                                if (pixels.getBuffer() != null)
                                {
                                    pixels.delete();
                                }

                                entry.state = STATE_NEEDS_BAKE;
                            }
                        });

                        return;
                    }
                }
                catch (Throwable ignored)
                {}
            }

            entry.state = STATE_NEEDS_BAKE;
        };

        if (priority)
        {
            IO_QUEUE.offerFirst(job);
        }
        else
        {
            IO_QUEUE.offerLast(job);
        }
    }

    private static File resolveCacheFile(String modelId)
    {
        try
        {
            File root = new File(BBSMod.getSettingsFolder(), "thumbnails/models");

            root.mkdirs();

            long stamp = computeFolderFingerprint(modelId);
            MessageDigest sha = MessageDigest.getInstance("SHA-1");

            sha.update((CACHE_VERSION + "|" + modelId + "|" + stamp).getBytes(StandardCharsets.UTF_8));

            byte[] digest = sha.digest();
            StringBuilder hex = new StringBuilder(digest.length * 2);

            for (byte b : digest)
            {
                hex.append(String.format("%02x", b & 0xff));
            }

            return new File(root, hex + ".png");
        }
        catch (Throwable ignored)
        {
            return null;
        }
    }

    private static long computeFolderFingerprint(String modelId)
    {
        long hash = 1125899906842597L;

        try
        {
            File dir = BBSMod.getProvider().getFile(Link.assets(ModelManager.MODELS_PREFIX + modelId));

            if (dir != null && dir.exists())
            {
                File[] children = dir.listFiles();

                if (children != null)
                {
                    for (File child : children)
                    {
                        if (child.isFile())
                        {
                            hash = 31L * hash + child.getName().hashCode();
                            hash = 31L * hash + child.length();
                            hash = 31L * hash + (child.lastModified() / 1000L);
                        }
                    }
                }
            }
        }
        catch (Throwable ignored)
        {}

        return hash;
    }

    private static void ensureBakeFramebuffer()
    {
        if (bakeFbo != -1)
        {
            return;
        }

        bakeFbo = GL30.glGenFramebuffers();
        bakeColorTex = GL11.glGenTextures();
        bakeDepthRbo = GL30.glGenRenderbuffers();

        GL11.glBindTexture(GL11.GL_TEXTURE_2D, bakeColorTex);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL13.GL_CLAMP_TO_EDGE);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL13.GL_CLAMP_TO_EDGE);
        GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, THUMB_SIZE, THUMB_SIZE, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, (ByteBuffer) null);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0);

        GL30.glBindRenderbuffer(GL30.GL_RENDERBUFFER, bakeDepthRbo);
        GL30.glRenderbufferStorage(GL30.GL_RENDERBUFFER, GL30.GL_DEPTH24_STENCIL8, THUMB_SIZE, THUMB_SIZE);
        GL30.glBindRenderbuffer(GL30.GL_RENDERBUFFER, 0);

        GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, bakeFbo);
        GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, bakeColorTex, 0);
        GL30.glFramebufferRenderbuffer(GL30.GL_FRAMEBUFFER, GL30.GL_DEPTH_STENCIL_ATTACHMENT, GL30.GL_RENDERBUFFER, bakeDepthRbo);
    }

    private static boolean bakeModelThumbnail(String modelId, float uiScale, Entry entry, UIContext context)
    {
        context.batcher.flush();

        int prevDrawFbo = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
        int prevReadFbo = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
        boolean wasScissor = GL11.glIsEnabled(GL11.GL_SCISSOR_TEST);
        boolean wasDepth = GL11.glIsEnabled(GL11.GL_DEPTH_TEST);
        boolean wasCull = GL11.glIsEnabled(GL11.GL_CULL_FACE);
        int vpX;
        int vpY;
        int vpW;
        int vpH;

        try (MemoryStack mem = MemoryStack.stackPush())
        {
            IntBuffer vp = mem.mallocInt(4);

            GL11.glGetIntegerv(GL11.GL_VIEWPORT, vp);
            vpX = vp.get(0);
            vpY = vp.get(1);
            vpW = vp.get(2);
            vpH = vp.get(3);
        }

        Matrix4f savedProj = new Matrix4f(RenderSystem.getProjectionMatrix());
        MatrixStack ctxStack = context.batcher.getContext().getMatrices();
        int savedMouseX = context.mouseX;
        int savedMouseY = context.mouseY;

        ByteBuffer raw = MemoryUtil.memAlloc(THUMB_SIZE * THUMB_SIZE * 4);
        boolean captured = false;

        try
        {
            BBSRendering.renderOffscreen(() ->
            {
                ensureBakeFramebuffer();

                if (wasScissor)
                {
                    GlStateManager._disableScissorTest();
                }

                GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, bakeFbo);
                GlStateManager._viewport(0, 0, THUMB_SIZE, THUMB_SIZE);
                RenderSystem.enableDepthTest();
                RenderSystem.depthFunc(GL11.GL_LEQUAL);
                GL11.glClearColor(0F, 0F, 0F, 0F);
                GL11.glClear(GL11.GL_COLOR_BUFFER_BIT | GL11.GL_DEPTH_BUFFER_BIT);

                RenderSystem.setProjectionMatrix(new Matrix4f().ortho(0F, THUMB_SIZE, THUMB_SIZE, 0F, -1000F, 3000F), VertexSorter.BY_Z);

                mchorse.bbs_mod.ui.film.FirstPersonHudSprites.runWithIdentityModelView(() ->
                {
                    ctxStack.push();
                    ctxStack.peek().getPositionMatrix().identity();
                    ctxStack.peek().getNormalMatrix().identity();

                    context.mouseX = THUMB_SIZE / 2 + 22;
                    context.mouseY = THUMB_SIZE / 2;

                    if (sharedBakeForm == null)
                    {
                        sharedBakeForm = new ModelForm();
                    }

                    sharedBakeForm.model.set(modelId);
                    sharedBakeForm.uiScale.set(uiScale);

                    try
                    {
                        FormUtilsClient.renderPreview(sharedBakeForm, context, 0, 0, THUMB_SIZE, THUMB_SIZE);
                        context.batcher.flush();
                    }
                    finally
                    {
                        ctxStack.pop();
                    }
                });

                GL11.glPixelStorei(GL11.GL_PACK_ALIGNMENT, 1);
                raw.position(0);
                GL11.glReadPixels(0, 0, THUMB_SIZE, THUMB_SIZE, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, raw);
            });

            captured = true;
        }
        catch (Throwable ignored)
        {}
        finally
        {
            context.mouseX = savedMouseX;
            context.mouseY = savedMouseY;
            RenderSystem.setProjectionMatrix(savedProj, VertexSorter.BY_Z);
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, prevDrawFbo);
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, prevReadFbo);
            GlStateManager._viewport(vpX, vpY, vpW, vpH);

            if (wasDepth)
            {
                RenderSystem.enableDepthTest();
            }
            else
            {
                RenderSystem.disableDepthTest();
            }

            if (wasCull)
            {
                RenderSystem.enableCull();
            }
            else
            {
                RenderSystem.disableCull();
            }

            RenderSystem.depthFunc(GL11.GL_ALWAYS);
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            RenderSystem.setShaderColor(1F, 1F, 1F, 1F);

            if (wasScissor)
            {
                GlStateManager._enableScissorTest();
            }
        }

        if (!captured)
        {
            MemoryUtil.memFree(raw);

            return false;
        }

        /* Flip GL bottom-up rows into top-down RGBA Pixels for both GPU Texture and PNG file */
        ByteBuffer flippedGpu = MemoryUtil.memAlloc(THUMB_SIZE * THUMB_SIZE * 4);
        ByteBuffer flippedDisk = entry.diskFile != null ? MemoryUtil.memAlloc(THUMB_SIZE * THUMB_SIZE * 4) : null;
        int stride = THUMB_SIZE * 4;

        for (int y = 0; y < THUMB_SIZE; y++)
        {
            int srcRow = (THUMB_SIZE - 1 - y) * stride;

            for (int x = 0; x < stride; x += 4)
            {
                int r = raw.get(srcRow + x) & 0xff;
                int g = raw.get(srcRow + x + 1) & 0xff;
                int b = raw.get(srcRow + x + 2) & 0xff;
                int a = raw.get(srcRow + x + 3) & 0xff;

                /* Un-premultiply semi-transparent edge pixels blended over transparent black */
                if (a > 0 && a < 255)
                {
                    r = Math.min(255, (r * 255) / a);
                    g = Math.min(255, (g * 255) / a);
                    b = Math.min(255, (b * 255) / a);
                }

                flippedGpu.put((byte) r).put((byte) g).put((byte) b).put((byte) a);

                if (flippedDisk != null)
                {
                    flippedDisk.put((byte) r).put((byte) g).put((byte) b).put((byte) a);
                }
            }
        }

        MemoryUtil.memFree(raw);
        flippedGpu.flip();

        Pixels gpuPixels = new Pixels(flippedGpu, THUMB_SIZE, THUMB_SIZE, 4);
        Texture tex = Texture.textureFromPixels(gpuPixels, GL11.GL_LINEAR);

        tex.bind();
        tex.setWrap(GL13.GL_CLAMP_TO_EDGE);
        tex.unbind();

        Texture old = entry.texture;

        entry.texture = tex;
        entry.state = STATE_READY;

        if (old != null && old.isValid())
        {
            old.delete();
        }

        if (flippedDisk != null)
        {
            flippedDisk.flip();

            final File targetFile = entry.diskFile;
            final Pixels diskPixels = new Pixels(flippedDisk, THUMB_SIZE, THUMB_SIZE, 4);

            ensureIoThread();
            IO_QUEUE.offerLast(() ->
            {
                try
                {
                    File parent = targetFile.getParentFile();

                    if (parent != null)
                    {
                        parent.mkdirs();
                    }

                    File tmp = new File(parent, targetFile.getName() + ".tmp");

                    PNGEncoder.writeToFile(diskPixels, tmp);
                    Files.move(tmp.toPath(), targetFile.toPath(), StandardCopyOption.REPLACE_EXISTING);
                }
                catch (Throwable ignored)
                {}
                finally
                {
                    diskPixels.delete();
                }
            });
        }

        return true;
    }

    public static void invalidate(String modelId)
    {
        if (modelId == null || modelId.isEmpty())
        {
            return;
        }

        Entry removed = ENTRIES.remove(modelId);

        if (removed != null)
        {
            disposeEntry(removed, true);
        }
    }

    public static void invalidateFolder(String prefix)
    {
        if (prefix == null || prefix.isEmpty())
        {
            return;
        }

        for (String key : ENTRIES.keySet())
        {
            if (key.startsWith(prefix))
            {
                Entry removed = ENTRIES.remove(key);

                if (removed != null)
                {
                    disposeEntry(removed, false);
                }
            }
        }
    }

    public static void invalidateAll()
    {
        for (String key : ENTRIES.keySet())
        {
            Entry removed = ENTRIES.remove(key);

            if (removed != null)
            {
                disposeEntry(removed, false);
            }
        }
    }

    private static void disposeEntry(Entry entry, boolean deleteDiskFile)
    {
        Texture tex = entry.texture;

        entry.texture = null;

        if (tex != null)
        {
            ModelSetupQueue.add(() ->
            {
                if (tex.isValid())
                {
                    tex.delete();
                }
            });
        }

        if (deleteDiskFile && entry.diskFile != null)
        {
            File f = entry.diskFile;

            ensureIoThread();
            IO_QUEUE.offerLast(() ->
            {
                try
                {
                    f.delete();
                }
                catch (Throwable ignored)
                {}
            });
        }
    }
}
