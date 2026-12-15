package org.oryxel.viabedrockutility.payload.handler;

import net.easecation.bedrockmotion.pack.PackManager;
import net.easecation.bedrockmotion.pack.definitions.EntityDefinitions;
import net.easecation.bedrockmotion.mocha.MoLangEngine;
import org.junit.jupiter.api.Test;
import org.oryxel.viabedrockutility.entity.CustomEntityTicker;
import org.oryxel.viabedrockutility.payload.impl.entity.AnimatePayload;
import org.oryxel.viabedrockutility.payload.impl.entity.DirectEntityPayload;
import org.oryxel.viabedrockutility.payload.impl.entity.ModelRequestPayload;
import org.oryxel.viabedrockutility.renderer.CustomEntityRenderer;
import team.unnamed.mocha.runtime.value.MutableObjectBinding;
import team.unnamed.mocha.runtime.value.Value;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CustomEntityModelQueueTest {
    private static final UUID ID = new UUID(0, 1);
    private static final EntityDefinitions.EntityDefinition DEF = new EntityDefinitions.EntityDefinition("test:entity", null);
    private ModelRequestPayload model(UUID id, int skin) {
        return new ModelRequestPayload("test:entity", Set.of(), null, null, skin, 1F, id);
    }
    private static final class Handler extends CustomEntityPayloadHandler {
        final List<String> calls = new ArrayList<>();
        final CustomEntityTicker ticker = mock(CustomEntityTicker.class);
        Handler(PackManager packs) {
            this(packs, System::nanoTime);
        }
        Handler(PackManager packs, java.util.function.LongSupplier clock) {
            super(clock);
            this.packManager = packs;
            when(ticker.getEntityDefinition()).thenReturn(DEF);
            when(ticker.getRenderer()).thenReturn(mock(CustomEntityRenderer.class));
        }
        @Override CustomEntityTicker createTicker(PackManager manager, EntityDefinitions.EntityDefinition definition, UUID uuid) {
            calls.add("create");return ticker;
        }
        @Override void playCustomAnimation(UUID id, String animation) {calls.add(animation);}
        void pumpUntilIdle() {
            for(int i=0;i<10 && ((Number)modelRequestSnapshot().get("pendingOperations")).intValue()>0;i++) drainModelRequests();
        }
    }
    private PackManager packs() {
        PackManager packs = mock(PackManager.class, RETURNS_DEEP_STUBS);
        when(packs.getEntityDefinitions().getEntities()).thenReturn(Map.of("test:entity", DEF));
        return packs;
    }
    @Test void realHandlerDefersBuildAndCoalescesToLatestState() {
        Handler h=new Handler(packs());
        for(int i=0;i<1000;i++)h.handle(model(ID,i));
        assertTrue(h.calls.isEmpty());assertTrue(h.getCachedCustomEntities().isEmpty());
        h.pumpUntilIdle();
        assertEquals(List.of("create"),h.calls);verify(h.ticker).updateRenderQueries(null,null,999);verify(h.ticker).update();
        h.handle(model(ID,999));h.drainModelRequests();verify(h.ticker,times(1)).update();
    }
    @Test void animationsWaitForModelAndDoNotOvertakeStateChanges() {
        Handler h=new Handler(packs());h.handle(model(ID,1));h.handle(new AnimatePayload(ID,"animation.walk"));h.handle(model(ID,2));
        assertTrue(h.calls.isEmpty());h.pumpUntilIdle();
        assertEquals(List.of("create","animation.walk"),h.calls);
        var order=inOrder(h.ticker);order.verify(h.ticker).updateRenderQueries(null,null,1);order.verify(h.ticker).update();
        order.verify(h.ticker).updateRenderQueries(null,null,2);order.verify(h.ticker).update();
    }
    @Test void removeBeforeFirstFrameCancelsModelAnimationAndHurtState() {
        Handler h=new Handler(packs());h.handle(model(ID,1));h.handle(new AnimatePayload(ID,"animation.walk"));
        h.markCustomEntityHurt(ID,100);h.markCustomEntityDead(ID);
        assertTrue(h.getCustomEntityHurtTracker().isDead(ID));assertTrue(h.getCustomEntityHurtTracker().isHurt(ID,100));
        h.removeCustomEntity(ID);h.drainModelRequests();assertTrue(h.calls.isEmpty());
        assertFalse(h.getCustomEntityHurtTracker().isDead(ID));assertFalse(h.getCustomEntityHurtTracker().isHurt(ID,100));
    }
    @Test void resetAndReusedUuidOnlyApplyNewSession() {
        Handler h=new Handler(packs());h.handle(model(ID,1));h.resetConnectionState();
        h.onPackManagerChanged(packs());h.handle(model(ID,2));h.pumpUntilIdle();
        verify(h.ticker,never()).updateRenderQueries(null,null,1);verify(h.ticker).updateRenderQueries(null,null,2);
    }
    @Test void packUnavailableStillUsesBoundedQueueAndPreservesInitialAnimationOrder() {
        Handler h=new Handler(null);
        h.handle((org.oryxel.viabedrockutility.payload.BasePayload)model(ID,1));
        h.handle((org.oryxel.viabedrockutility.payload.BasePayload)new AnimatePayload(ID,"animation.walk"));
        h.handle((org.oryxel.viabedrockutility.payload.BasePayload)model(ID,2));
        h.drainModelRequests();assertTrue(h.calls.isEmpty());
        assertEquals(3,h.modelRequestSnapshot().get("pendingOperations"));
        h.onPackManagerChanged(packs());h.pumpUntilIdle();
        assertEquals(List.of("create","animation.walk"),h.calls);verify(h.ticker,times(2)).update();
    }
    @Test void oversizedIdentifierIsRejectedBeforeResourcePackQueueing() {
        Handler h=new Handler(null);
        h.handle((org.oryxel.viabedrockutility.payload.BasePayload)new ModelRequestPayload("x".repeat(1025),Set.of(),null,null,null,1F,ID));
        assertEquals(0,h.modelRequestSnapshot().get("entities"));assertEquals(1L,h.modelRequestSnapshot().get("invalidRequests"));
    }
    @Test void worldReplacementClearsPendingWorkWithoutRetiringPackManager() {
        Handler h=new Handler(packs());h.handle(model(ID,1));h.clearCustomEntityModels();
        h.handle(model(ID,2));h.pumpUntilIdle();
        verify(h.ticker,never()).updateRenderQueries(null,null,1);verify(h.ticker).updateRenderQueries(null,null,2);
    }
    @Test void resourceReloadQueuesRebuildInsteadOfRebuildingAllSynchronously() {
        Handler h=new Handler(packs());h.handle(model(ID,1));h.pumpUntilIdle();h.calls.clear();
        h.onPackManagerChanged(packs());assertTrue(h.calls.isEmpty());assertTrue(h.getCachedCustomEntities().isEmpty());
        h.pumpUntilIdle();assertEquals(List.of("create"),h.calls);verify(h.ticker,times(2)).update();
    }
    @Test void invalidDefinitionIsAttemptedOnceWithoutRepeatedBuildOrLog() {
        Handler h=new Handler(packs());var bad=new ModelRequestPayload("test:missing",Set.of(),null,null,null,1F,ID);
        for(int i=0;i<1000;i++)h.handle(bad);h.pumpUntilIdle();
        assertTrue(h.calls.isEmpty());assertEquals(1L,h.modelRequestSnapshot().get("unknownModels"));
        h.handle(bad);h.drainModelRequests();assertEquals(1L,h.modelRequestSnapshot().get("unknownModels"));
    }
    @Test void failingInitialModelIsNotPublishedAndIsNotRetriedEveryFrame() {
        Handler h=new Handler(packs());doThrow(new IllegalStateException("failure")).when(h.ticker).update();
        h.handle(model(ID,1));h.pumpUntilIdle();assertTrue(h.getCachedCustomEntities().isEmpty());
        h.handle(model(ID,1));h.drainModelRequests();verify(h.ticker,times(1)).update();
        assertEquals(1L,h.modelRequestSnapshot().get("failed"));
    }

    @Test void directMessagesWaitForTheMatchingUuidAndPreserveModelAnimationOrder() {
        Handler handler = new Handler(packs());
        handler.handleDirectEntityMessage(directModel("test:entity"), false);
        handler.handleDirectEntityMessage(new DirectEntityPayload.Properties(ID, 20, Map.of("ns:tint", 0.75F)), false);
        handler.handleDirectEntityMessage(new DirectEntityPayload.Animate(ID, 20, "animation.walk"), false);
        handler.onClientEntityAdded(new UUID(0, 2));
        handler.drainModelRequests();
        assertTrue(handler.calls.isEmpty());

        handler.onClientEntityAdded(ID);
        handler.pumpUntilIdle();
        assertEquals(List.of("create", "animation.walk"), handler.calls);
        assertSame(handler.ticker, handler.getCachedCustomEntities().get(ID));
        verify(handler.ticker).updateRenderQueries(1, 2, 3);
        verify(handler.ticker).setScale(0.5F);
    }

    @Test void pendingAnimationExpiryDoesNotRemoveModelOrProperties() throws Exception {
        var now = new java.util.concurrent.atomic.AtomicLong();
        Handler h = new Handler(packs(), now::get);
        h.handleDirectEntityMessage(directModel("test:entity"), false);
        h.handleDirectEntityMessage(new DirectEntityPayload.Properties(ID, 20, Map.of("ns:tint", .5F)), false);
        h.handleDirectEntityMessage(new DirectEntityPayload.Animate(ID,20,"late"),false);
        now.set(1_000_000_000L);
        h.handleDirectEntityMessage(new DirectEntityPayload.Animate(ID,20,"fresh"),false);
        h.onClientEntityAdded(ID);
        h.pumpUntilIdle();
        assertEquals(List.of("create", "fresh"),h.calls);
        assertEquals(.5,evaluate(h,"q.property('ns:tint')").getAsNumber());
    }

    @Test void oldestPendingClipsAreDiscardedWithoutLosingTheSpawnModel() {
        Handler h = new Handler(packs(), () -> 0L);
        h.handleDirectEntityMessage(directModel("test:entity"), false);
        for (int i = 0; i < 12; i++) h.handleDirectEntityMessage(new DirectEntityPayload.Animate(ID,20,"a"+i),false);
        h.handleDirectEntityMessage(new DirectEntityPayload.Animate(ID,20,"  "),false);
        h.onClientEntityAdded(ID);
        h.pumpUntilIdle();
        assertEquals(List.of("create","a5","a6","a7","a8","a9","a10","a11"), h.calls);
    }

    @Test void pendingClipsCannotCrossResourceReload() {
        Handler h = new Handler(packs());
        h.handleDirectEntityMessage(directModel("test:entity"),false);
        h.handleDirectEntityMessage(new DirectEntityPayload.Animate(ID,20,"old"),false);
        h.onPackManagerChanged(packs());
        h.onClientEntityAdded(ID);
        h.pumpUntilIdle();
        assertEquals(List.of("create"),h.calls);
    }

    @Test void directPendingOverflowEvictsTheEarliestInsertedUuid() {
        Handler handler = new Handler(packs());
        for (int i = 1; i <= 4096; i++) {
            handler.handleDirectEntityMessage(new DirectEntityPayload.Model(
                    new UUID(0, i), i, "test:entity", 1, 2, 3, 0.5F), false);
        }
        handler.handleDirectEntityMessage(new DirectEntityPayload.Animate(ID, 1, "animation.walk"), false);
        UUID newest = new UUID(0, 4097);
        handler.handleDirectEntityMessage(new DirectEntityPayload.Model(
                newest, 4097, "test:entity", 1, 2, 3, 0.5F), false);

        handler.onClientEntityAdded(ID);
        handler.pumpUntilIdle();
        assertTrue(handler.calls.isEmpty());

        UUID second = new UUID(0, 2);
        handler.onClientEntityAdded(second);
        handler.onClientEntityAdded(newest);
        handler.pumpUntilIdle();
        assertEquals(Set.of(second, newest), handler.getCachedCustomEntities().keySet());
    }

    @Test void directModelClearPreservesPropertiesAndCancelsQueuedModels() throws Exception {
        Handler handler = new Handler(packs());
        handler.handleDirectEntityMessage(directModel("test:entity"), true);
        handler.pumpUntilIdle();
        handler.handleDirectEntityMessage(new DirectEntityPayload.Properties(ID, 20, Map.of("ns:tint", 0.25F)), true);
        verify(handler.ticker.getRenderer()).requestAnimationRefresh();
        handler.handleDirectEntityMessage(directModel(""), true);
        assertTrue(handler.getCachedCustomEntities().isEmpty());
        assertEquals(0.25, evaluate(handler, "q.property('ns:tint')").getAsNumber());

        handler.handleDirectEntityMessage(directModel("test:entity"), true);
        handler.handleDirectEntityMessage(directModel(""), true);
        handler.pumpUntilIdle();
        assertTrue(handler.getCachedCustomEntities().isEmpty());
    }

    @Test void directPropertiesExposeTypesAndClearOnRemovalOrWorldChange() throws Exception {
        Handler handler = new Handler(packs());
        Value absent = evaluate(handler, "q.property('ns:absent')");
        assertFalse(absent.getAsBoolean());
        assertEquals(0, absent.getAsNumber());
        assertEquals("", absent.getAsString());
        assertFalse(evaluate(handler, "query.has_property('ns:absent')").getAsBoolean());
        assertTrue(evaluate(handler, "q.property('ns:absent') == 0").getAsBoolean());
        assertTrue(evaluate(handler, "q.property('ns:absent') == ''").getAsBoolean());

        handler.handleDirectEntityMessage(new DirectEntityPayload.Properties(ID, 20,
                Map.of("ns:flag", false, "ns:count", -3, "ns:tint", 0.75F, "ns:state", "ready")), true);
        handler.handleDirectEntityMessage(new DirectEntityPayload.Properties(ID, 20, Map.of("ns:count", 5)), true);
        assertTrue(evaluate(handler, "q.has_property('ns:flag')").getAsBoolean());
        assertEquals(0, evaluate(handler, "q.property('ns:flag')").getAsNumber());
        assertEquals(5, evaluate(handler, "query.property('ns:count')").getAsNumber());
        assertEquals(0.75, evaluate(handler, "q.property('ns:tint')").getAsNumber());
        assertEquals("ready", evaluate(handler, "q.property('ns:state')").getAsString());

        handler.removeCustomEntity(ID);
        assertFalse(evaluate(handler, "q.has_property('ns:flag')").getAsBoolean());
        handler.handleDirectEntityMessage(directModel("test:entity"), false);
        handler.handleDirectEntityMessage(new DirectEntityPayload.Properties(ID, 20, Map.of("ns:tint", 1.0F)), false);
        handler.clearCustomEntityModels();
        handler.onClientEntityAdded(ID);
        handler.pumpUntilIdle();
        assertTrue(handler.calls.isEmpty());
        assertFalse(evaluate(handler, "q.has_property('ns:tint')").getAsBoolean());
    }

    private static DirectEntityPayload.Model directModel(String identifier) {
        return new DirectEntityPayload.Model(ID, 20, identifier, 1, 2, 3, 0.5F);
    }

    private static Value evaluate(Handler handler, String expression) throws Exception {
        var query = new MutableObjectBinding();
        handler.bindPropertyQueries(query, () -> ID);
        var scope = MoLangEngine.newScope();
        scope.set("query", query);
        scope.set("q", query);
        return MoLangEngine.eval(scope, MoLangEngine.parse(expression));
    }
}
