package org.oryxel.viabedrockutility.neoforge;

import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.event.AddClientReloadListenersEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import org.oryxel.viabedrockutility.ViaBedrockUtility;
import org.oryxel.viabedrockutility.config.LodConfig;
import org.oryxel.viabedrockutility.renderer.AnimationBudget;
import org.oryxel.viabedrockutility.renderer.DeferredNameTag;
import org.oryxel.viabedrockutility.renderer.FrozenEntityMeshCache;
import org.oryxel.viabedrockutility.renderer.FrozenMeshDrawQueue;
import org.oryxel.viabedrockutility.renderer.PoseMeshRebuildBudget;
import org.oryxel.viabedrockutility.renderer.VbuRenderMetrics;
import org.oryxel.viabedrockutility.attachable.FirstPersonAttachableRenderer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@Mod(value = ViaBedrockUtilityNeoForge.MOD_ID, dist = Dist.CLIENT)
public class ViaBedrockUtilityNeoForge {
	public static final String MOD_ID = "viabedrockutility";
	public static final Logger LOGGER = net.easecation.logging.AsyncLogger.wrap(LoggerFactory.getLogger(MOD_ID));

	public ViaBedrockUtilityNeoForge(IEventBus modEventBus) {
        net.easecation.bedrockmotion.render.RenderControllerEvaluator.setDiagnosticLogger(
                net.easecation.logging.AsyncLogger.wrap(LoggerFactory.getLogger(
                        net.easecation.bedrockmotion.render.RenderControllerEvaluator.class)));
        net.easecation.bedrockmotion.controller.AnimationControllerInstance.setDiagnosticLogger(
                net.easecation.logging.AsyncLogger.wrap(LoggerFactory.getLogger(
                        net.easecation.bedrockmotion.controller.AnimationControllerInstance.class)));
		LOGGER.debug("ViaBedrockUtility initialized");
		LodConfig.load();
		ViaBedrockUtility.getInstance().init();
		modEventBus.addListener(ViaBedrockUtility.getInstance()::registerPayloads);
        modEventBus.addListener(org.oryxel.viabedrockutility.attachable.AttachableMaterials::registerPipelines);
        modEventBus.addListener(org.oryxel.viabedrockutility.material.NoDepthEntityMaterials::registerPipelines);
        modEventBus.addListener((net.neoforged.neoforge.client.event.ConfigureMainRenderTargetEvent event) -> event.enableStencil());
		// Retire client objects that retain resources or mutable animation state across reload generations.
		modEventBus.addListener((AddClientReloadListenersEvent event) -> event.addListener(
				ResourceLocation.fromNamespaceAndPath(MOD_ID, "runtime_caches"),
				(ResourceManagerReloadListener) resourceManager -> {
					DeferredNameTag.clearCache();
					FrozenMeshDrawQueue.clear();
					FrozenEntityMeshCache.global().invalidateAll("resource_reload");
                    org.oryxel.viabedrockutility.renderer.RigidMeshRenderer.clear("resource_reload");
					final var payloadHandler = ViaBedrockUtility.getInstance().getPayloadHandler();
					if (payloadHandler != null) {
						payloadHandler.resetPlayerAnimationRuntimes();
					}
				}));
		NeoForge.EVENT_BUS.addListener(ViaBedrockUtility.getInstance()::onClientTick);
        NeoForge.EVENT_BUS.addListener(org.oryxel.viabedrockutility.pack.processor.TexturePreparation::beforeFrame);
        NeoForge.EVENT_BUS.addListener(ViaBedrockUtility.getInstance().getPayloadHandler()::beforeSkinFrame);
        NeoForge.EVENT_BUS.addListener(ViaBedrockUtility.getInstance().getPayloadHandler()::beforeModelFrame);
		NeoForge.EVENT_BUS.addListener(net.neoforged.bus.api.EventPriority.LOWEST,
				ViaBedrockUtility.getInstance().getPayloadHandler()::onMovementInputUpdate);
		NeoForge.EVENT_BUS.addListener(ViaBedrockUtility.getInstance()::registerClientCommands);
        NeoForge.EVENT_BUS.addListener(org.oryxel.viabedrockutility.pack.processor.TexturePreparationDebug::register);
        NeoForge.EVENT_BUS.addListener(org.oryxel.viabedrockutility.pack.processor.TexturePreparationDebug::render);
        NeoForge.EVENT_BUS.addListener((net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent.LoggingOut event)->org.oryxel.viabedrockutility.pack.processor.TexturePreparationDebug.clear());
		NeoForge.EVENT_BUS.addListener(FirstPersonAttachableRenderer::onRenderHand);
		// Reset the per-frame animation budget before entities render (AfterOpaqueBlocks fires before
		// the entity pass). Caps full-rate MoLang animation count in dense scenes. See AnimationBudget.
		NeoForge.EVENT_BUS.addListener((RenderLevelStageEvent.AfterOpaqueBlocks event) -> {
			AnimationBudget.reset();
			PoseMeshRebuildBudget.reset();
			FrozenMeshDrawQueue.clear();
			// Only name tags submitted after the main opaque pass belong to the main camera. Iris has
			// already rendered shadow-map entities with a different projection and no AfterEntities event.
			DeferredNameTag.beginMainEntityPass();
            org.oryxel.viabedrockutility.renderer.RigidMeshRenderer.prepareFrame();
		});
		// Replay VBU name tags after all entity geometry is drawn so they show through entities
		// (faint) instead of being painted over. See DeferredNameTag for the rationale.
		NeoForge.EVENT_BUS.addListener((RenderLevelStageEvent.AfterEntities event) -> {
			try {
				FrozenMeshDrawQueue.flush();
				DeferredNameTag.flush();
			} finally {
				// Prevent an exception in either deferred renderer from leaving the next auxiliary pass armed.
				DeferredNameTag.endMainEntityPass();
				VbuRenderMetrics.endFrame();
				PoseMeshRebuildBudget.endFrame();
			}
		});
		// Keep cached player Bedrock skins/models across ordinary RemoveEntity/AddPlayer cycles. Nukkit
		// Human NPCs may only send PlayerList skin data once, so final cleanup belongs to disconnect.
	}
}
