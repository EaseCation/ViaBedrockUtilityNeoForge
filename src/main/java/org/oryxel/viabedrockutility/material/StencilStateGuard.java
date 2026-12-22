package org.oryxel.viabedrockutility.material;

import com.mojang.blaze3d.opengl.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import net.neoforged.neoforge.client.stencil.StencilFunction;
import net.neoforged.neoforge.client.stencil.StencilOperation;
import org.lwjgl.opengl.GL11;

/**
 * Restores OpenGL stencil, color-write, and depth-write state after any VBU stencil pass sequence
 * so subsequent entities, translucent blocks, particles, HUD, and next-frame stencil clears are
 * never polluted (in particular, {@code glClear(GL_STENCIL_BUFFER_BIT)} is masked by
 * {@code glStencilMask}, so leaving writeMask=0 would break clearing!).
 */
public final class StencilStateGuard {
    /** Canonical post-pass state restored unconditionally on exit from a stencil entity sequence. */
    public record RestoreState(
            boolean stencilTestEnabled,
            int stencilWriteMask,
            StencilFunction stencilFunc,
            int stencilRef,
            int stencilReadMask,
            StencilOperation failOp,
            StencilOperation depthFailOp,
            StencilOperation passOp,
            boolean writeColor,
            boolean writeAlpha,
            boolean writeDepth
    ) {}

    public static final RestoreState DEFAULT_STATE = new RestoreState(
            false,
            0xFF,
            StencilFunction.ALWAYS,
            0,
            0xFF,
            StencilOperation.KEEP,
            StencilOperation.KEEP,
            StencilOperation.KEEP,
            true,
            true,
            true
    );

    private StencilStateGuard() {}

    /** Restores default render state immediately when invoked on the OpenGL render thread. */
    public static void restoreDefault() {
        if (!RenderSystem.isOnRenderThread()) {
            return;
        }
        GlStateManager._disableStencilTest();
        GlStateManager._stencilMask(DEFAULT_STATE.stencilWriteMask());
        GlStateManager._stencilFunc(GL11.GL_ALWAYS, DEFAULT_STATE.stencilRef(), DEFAULT_STATE.stencilReadMask());
        GlStateManager._stencilOp(GL11.GL_KEEP, GL11.GL_KEEP, GL11.GL_KEEP);
        GlStateManager._colorMask(DEFAULT_STATE.writeColor(), DEFAULT_STATE.writeColor(),
                DEFAULT_STATE.writeColor(), DEFAULT_STATE.writeAlpha());
        GlStateManager._depthMask(DEFAULT_STATE.writeDepth());
    }
}
