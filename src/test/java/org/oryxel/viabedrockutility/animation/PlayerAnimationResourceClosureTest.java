package org.oryxel.viabedrockutility.animation;

import com.google.gson.JsonParser;
import net.easecation.bedrockmotion.animation.Animation;
import net.easecation.bedrockmotion.animation.vanilla.AnimateBuilder;
import net.easecation.bedrockmotion.model.IBoneModel;
import net.easecation.bedrockmotion.model.IBoneTarget;
import net.easecation.bedrockmotion.pack.PackManager;
import net.easecation.bedrockmotion.pack.ServerAnimationLayer;
import net.easecation.bedrockmotion.pack.content.Content;
import net.easecation.bedrockmotion.pack.definitions.AnimationDefinitions;
import net.easecation.bedrockmotion.mocha.MoLangEvaluationContext;
import net.easecation.bedrockmotion.render.RenderControllerEvaluator;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import org.joml.Vector3f;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import team.unnamed.mocha.runtime.Scope;
import team.unnamed.mocha.runtime.value.MutableObjectBinding;
import team.unnamed.mocha.runtime.value.Value;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PlayerAnimationResourceClosureTest {
    private static final Object PLAYER_INSTANCE = new Object();
    private static final Object LEVEL_INSTANCE = new Object();

    @Test
    @Tag("workspace-resources")
    void firstPersonGripUsesBedrockDefaultUnlessServerOverridesIt() {
        Path directory = Path.of(System.getProperty("vbu.workspaceRoot"),
                "ec-deploy-assets", "resource-packs", "CodeFunCore");
        Content hub = content(directory.resolve("ec_hub.zip"));
        Content defense = content(directory.resolve("rl_defense.zip"));
        PlayerAnimationState input = state(PlayerAnimationState.View.FIRST_PERSON, 1L, "minecraft:stick",
                0.0F, 0.0F, 0.0F, 1.0F, false, false, 0.0D, HumanoidArm.RIGHT, 0.0F, 0.0F);
        TestBoneModel normal = new TestBoneModel();
        PlayerAnimationRuntime player = new PlayerAnimationRuntime(new PackManager(List.of(hub)), Map.of());
        player.sampleFirstPerson(normal, input);
        assertEquals(-7.0F, normal.offsetY("rightitem"), 1.0e-4F);
        assertEquals(-7.0F, normal.offsetY("leftitem"), 1.0e-4F);

        List<Content> packs = List.of(hub, defense);
        TestBoneModel expected = new TestBoneModel();
        TestBoneModel actual = new TestBoneModel();
        new PlayerAnimationRuntime(previousGrip(packs), Map.of()).sampleFirstPerson(expected, input);
        new PlayerAnimationRuntime(new PackManager(packs), Map.of()).sampleFirstPerson(actual, input);
        assertPoseEquals(expected, actual);
    }

    @Test
    @Tag("workspace-resources")
    void swingOnlyChangesDefaultFirstPersonItemAnchor() {
        Path directory = Path.of(System.getProperty("vbu.workspaceRoot"),
                "ec-deploy-assets", "resource-packs", "CodeFunCore");
        Content hub = content(directory.resolve("ec_hub.zip"));
        for (boolean defense : List.of(false, true)) {
            List<Content> stack = defense ? List.of(hub, content(directory.resolve("rl_defense.zip")),
                    content(directory.resolve("rl_defense_ec_entity.zip"))) : List.of(hub);
            PackManager original = previousGrip(stack);
            PackManager candidate = new PackManager(stack);
            for (String item : List.of("", "minecraft:diamond_sword", "minecraft:trident", "minecraft:bow",
                    "minecraft:filled_map", "minecraft:map", "minecraft:shield")) {
                PlayerAnimationRuntime before = new PlayerAnimationRuntime(original, Map.of());
                PlayerAnimationRuntime after = new PlayerAnimationRuntime(candidate, Map.of());
                for (int tick = 0; tick <= 10; tick++) {
                    float attack = tick == 10 ? 0.0F : tick / 10.0F;
                    for (PlayerAnimationState.View view : PlayerAnimationState.View.values()) {
                        PlayerAnimationState input = state(view, tick + 1L, item, 0.0F, 0.0F, attack);
                        TestBoneModel expected = new TestBoneModel();
                        TestBoneModel actual = new TestBoneModel();
                        if (view == PlayerAnimationState.View.FIRST_PERSON) {
                            before.sampleFirstPerson(expected, input);
                            after.sampleFirstPerson(actual, input);
                            // 默认控制器使用 map 切到地图姿势，圣符包则完整替换空手动画。
                            if (!defense && !item.equals("minecraft:map")) {
                                expected.bones.get("rightitem").getOffset().y -= 7.0F;
                                expected.bones.get("leftitem").getOffset().y -= 7.0F;
                            }
                        } else {
                            before.sampleThirdPerson(expected, input);
                            after.sampleThirdPerson(actual, input);
                        }
                        assertPoseEquals(expected, actual);
                    }
                }
            }
        }
    }

    // 只从旧基线去掉两个新增物品通道，仍让服务器资源包按正常顺序覆盖。
    private static PackManager previousGrip(List<Content> stack) {
        String path = "animations/player_firstperson.animation.json";
        var file = new PackManager(List.of()).getPacks().getFirst().getJson(path).deepCopy();
        var bones = file.getAsJsonObject("animations").getAsJsonObject("animation.player.first_person.empty_hand")
                .getAsJsonObject("bones");
        assertNotNull(bones.remove("rightitem"));
        assertNotNull(bones.remove("leftitem"));
        Content previous = new Content();
        previous.putJson(path, file);
        List<Content> layers = new ArrayList<>();
        layers.add(previous);
        layers.addAll(stack);
        return new PackManager(layers);
    }

    @Test
    void emptyPackGenerationHasNoPlayerRuntime() {
        assertFalse(PlayerAnimationRuntime.isAvailable(new PackManager(List.of())));
        assertFalse(PlayerAnimationRuntime.isAvailable(null));
    }

    @Test
    @Tag("workspace-resources")
    void downloadedZePacksAndBundledVanillaFormACompletePlayerRuntime() throws Exception {
        final Path codeFunPacks = Path.of(System.getProperty("vbu.workspaceRoot"),
                "ec-deploy-assets", "resource-packs", "CodeFunCore");
        final Path gun = codeFunPacks.resolve("ec_gun_res.zip");
        final String configuredStack = System.getProperty("vbu.playerPackStack", "");
        final List<Path> stack = configuredStack.isBlank()
                ? List.of(codeFunPacks.resolve("ec_hub.zip"),
                        codeFunPacks.resolve("ec_ze.zip"),
                        codeFunPacks.resolve("rl_defense.zip"),
                        codeFunPacks.resolve("rl_defense_ec_entity.zip"),
                        gun)
                : Arrays.stream(configuredStack.split(java.util.regex.Pattern.quote(File.pathSeparator)))
                .map(Path::of)
                .toList();
        for (Path pack : stack) {
            assertTrue(Files.isRegularFile(pack), pack.toString());
        }

        final List<Content> downloaded = stack.stream()
                .map(PlayerAnimationResourceClosureTest::content)
                .toList();
        final ServerAnimationLayer downloadedLayer = ServerAnimationLayer.foldBottomToTop(
                downloaded.stream().map(ServerAnimationLayer::fromContent).toList());
        assertTrue(downloadedLayer.animationControllers()
                .containsKey("controller.animation.player.root"));

        final PackManager packs = new PackManager(downloaded);
        assertTrue(PlayerAnimationRuntime.isAvailable(packs));
        final var player = packs.getEntityDefinitions().getEntities().get("minecraft:player");
        assertNotNull(player);
        assertEquals("controller.animation.player.root",
                player.entityData().getAnimations().get("root"));
        assertNotNull(packs.getAnimationControllerDefinitions().getControllers()
                .get("controller.animation.player.root"));
        assertNotNull(packs.getAnimationDefinitions().getAnimations()
                .get("animation.gun_player.holding"));

        // 以实际声明可选别名的圣符玩家实体为基线，移除后验证缺少别名时仍可采样。
        final Content playerHost = content(codeFunPacks.resolve("rl_defense_ec_entity.zip"));
        final var playerWithoutOptionalAlias = playerHost.getJson("entity/player.entity.json");
        assertNotNull(playerWithoutOptionalAlias.getAsJsonObject("minecraft:client_entity")
                .getAsJsonObject("description")
                .getAsJsonObject("animations")
                .remove("first_person_attack_rotation_item"));
        final Content optionalAliasOverlay = new Content();
        optionalAliasOverlay.putJson("entity/player.entity.json", playerWithoutOptionalAlias);
        final List<Content> missingOptionalAliasStack = new ArrayList<>(downloaded);
        missingOptionalAliasStack.add(optionalAliasOverlay);
        final PackManager missingOptionalAliasPacks = new PackManager(missingOptionalAliasStack);
        assertFalse(missingOptionalAliasPacks.getEntityDefinitions().getEntities()
                .get("minecraft:player").entityData().getAnimations()
                .containsKey("first_person_attack_rotation_item"));
        final PlayerAnimationRuntime missingOptionalAliasRuntime =
                new PlayerAnimationRuntime(missingOptionalAliasPacks, Map.of());
        missingOptionalAliasRuntime.sampleThirdPerson(new TestBoneModel(), state(1L, ""));

        final IllegalArgumentException missingRoot = assertThrows(IllegalArgumentException.class,
                () -> new PlayerAnimationRuntime(packs, Map.of(
                        "root", "controller.animation.player.root.missing")));
        assertTrue(missingRoot.getMessage().contains("controller.animation.player.root.missing"));

        final PlayerAnimationRuntime runtime = new PlayerAnimationRuntime(packs, Map.of(
                "holding", "animation.gun_player.holding",
                "move.arms", "animation.gun_player.move.arms",
                "attack.rotations", "animation.gun_player.attack.rotations",
                "first_person_attack_rotation", "animation.gun_player.first_person.attack_rotation",
                "first_person_attack_rotation_item", "animation.gun_player.first_person.attack_rotation_item"));
        final TestBoneModel model = new TestBoneModel();
        runtime.sampleThirdPerson(model, state(1L, "easecation:gun_rifle_dynamic_default"));
        assertEquals(-80.0F, model.rotationX("rightarm"), 1.0e-3F);
        assertEquals(-77.5F, model.rotationX("leftarm"), 1.0e-3F);

        runtime.sampleThirdPerson(model, state(2L, ""));
        assertEquals(0.0F, model.rotationX("rightarm"), 1.0e-3F);
        assertEquals(0.0F, model.rotationX("leftarm"), 1.0e-3F);

        runtime.sampleThirdPerson(model,
                state(PlayerAnimationState.View.THIRD_PERSON, 3L, "", 0.0F, 1.0F, 0.0F));
        assertEquals(-57.3F, model.rotationX("rightarm"), 1.0e-3F);
        assertEquals(57.3F, model.rotationX("leftarm"), 1.0e-3F);

        final PlayerAnimationRuntime zombie = new PlayerAnimationRuntime(packs, Map.of(
                "riding.arms", "animation.player.riding.arms.zombie",
                "move.arms", "animation.player.move.arms.zombie",
                "holding", "animation.player.holding.zombie"));
        zombie.sampleThirdPerson(model,
                state(PlayerAnimationState.View.THIRD_PERSON, 4L, "", 0.0F, 1.0F, 0.0F));
        assertEquals(-90.0F, model.rotationX("rightarm"), 1.0e-3F);
        assertEquals(-90.0F, model.rotationX("leftarm"), 1.0e-3F);
        assertTrue(Math.abs(model.rotationZ("rightarm")) <= 5.73F + 1.0e-3F);
        assertEquals(-model.rotationZ("rightarm"), model.rotationZ("leftarm"), 1.0e-3F);
        zombie.sampleThirdPerson(model,
                state(PlayerAnimationState.View.THIRD_PERSON, 24L, "", 1.0F, 1.0F, 0.0F));
        assertEquals(-90.0F, model.rotationX("rightarm"), 1.0e-3F);
        assertEquals(-90.0F, model.rotationX("leftarm"), 1.0e-3F);
        assertTrue(Math.abs(model.rotationZ("rightarm")) <= 5.73F + 1.0e-3F);
        assertEquals(-model.rotationZ("rightarm"), model.rotationZ("leftarm"), 1.0e-3F);
        zombie.sampleThirdPerson(model,
                state(PlayerAnimationState.View.THIRD_PERSON, 25L, "", 1.0F, 1.0F, 0.5F));
        assertTrue(model.rotationX("rightarm") < -100.0F,
                () -> "zombie attack rightarm=" + model.rotation("rightarm"));
        assertTrue(model.rotationX("leftarm") < -90.0F,
                () -> "zombie attack leftarm=" + model.rotation("leftarm"));
        zombie.sampleThirdPerson(model,
                state(PlayerAnimationState.View.THIRD_PERSON, 26L, "", 1.0F, 1.0F, 0.0F));
        assertEquals(-90.0F, model.rotationX("rightarm"), 1.0e-3F);
        assertEquals(-90.0F, model.rotationX("leftarm"), 1.0e-3F);

        runtime.sampleFirstPerson(model,
                state(PlayerAnimationState.View.FIRST_PERSON, 5L, "", 0.0F, 0.0F, 0.0F));
        final float restingFirstPersonArm = model.rotationX("rightarm");
        runtime.sampleFirstPerson(model,
                state(PlayerAnimationState.View.FIRST_PERSON, 6L, "", 0.0F, 0.0F, 0.5F));
        assertTrue(Math.abs(model.rotationX("rightarm") - restingFirstPersonArm) > 1.0F);

        runtime.sampleFirstPerson(model,
                state(PlayerAnimationState.View.FIRST_PERSON, 7L, "", 0.0F, 0.0F, 0.0F,
                        1.0F, false, false, 0.0D));
        final float equippedArmY = model.offsetY("rightarm");
        runtime.sampleFirstPerson(model,
                state(PlayerAnimationState.View.FIRST_PERSON, 8L, "", 0.0F, 0.0F, 0.0F,
                        0.0F, false, false, 0.0D));
        assertEquals(10.0F, Math.abs(model.offsetY("rightarm") - equippedArmY), 1.0e-3F);

        runtime.sampleFirstPerson(model,
                state(PlayerAnimationState.View.FIRST_PERSON, 9L, "", 0.0F, 0.0F, 0.0F,
                        1.0F, false, true, 0.0D));
        final float wideArmY = model.offsetY("rightarm");
        runtime.sampleFirstPerson(model,
                state(PlayerAnimationState.View.FIRST_PERSON, 10L, "", 0.0F, 0.0F, 0.0F,
                        1.0F, true, true, 0.0D));
        assertEquals(0.5F, Math.abs(model.offsetY("rightarm") - wideArmY), 1.0e-3F);

        final PlayerAnimationRuntime walkingRuntime = new PlayerAnimationRuntime(packs, Map.of());
        final TestBoneModel walkingModel = new TestBoneModel();
        walkingRuntime.sampleFirstPerson(walkingModel,
                state(PlayerAnimationState.View.FIRST_PERSON, 1L, "", 0.0F, 0.0F, 0.0F,
                        1.0F, false, true, 0.1D));
        final float zeroPhaseArmX = walkingModel.offsetX("rightarm");
        walkingRuntime.sampleFirstPerson(walkingModel,
                stateAtPartial(PlayerAnimationState.View.FIRST_PERSON, 1L, "",
                        0.25F, 0.0F, 0.0F, 0.5F));
        assertTrue(Math.abs(walkingModel.offsetX("rightarm") - zeroPhaseArmX) > 1.0e-3F);

        final PlayerAnimationRuntime leftHandedRuntime = new PlayerAnimationRuntime(packs, Map.of());
        final TestBoneModel leftHandedModel = new TestBoneModel();
        leftHandedRuntime.sampleThirdPerson(leftHandedModel,
                state(PlayerAnimationState.View.THIRD_PERSON, 1L, "minecraft:stone",
                        0.0F, 0.0F, 0.0F, 1.0F, false, false, 0.0D,
                        HumanoidArm.LEFT));
        assertEquals(0.0F, leftHandedModel.rotationX("rightarm"), 1.0e-3F);
        assertEquals(-18.0F, leftHandedModel.rotationX("leftarm"), 1.0e-3F);

        final PlayerAnimationRuntime canonicalFirstPerson = new PlayerAnimationRuntime(packs, Map.of());
        final TestBoneModel canonicalFirstPersonModel = new TestBoneModel();
        canonicalFirstPerson.sampleFirstPerson(canonicalFirstPersonModel,
                state(PlayerAnimationState.View.FIRST_PERSON, 1L, "",
                        0.0F, 0.0F, 0.0F, 1.0F, false, false, 0.0D,
                        HumanoidArm.RIGHT));
        final float canonicalRestingArm = canonicalFirstPersonModel.rotationX("rightarm");
        canonicalFirstPerson.sampleFirstPerson(canonicalFirstPersonModel,
                state(PlayerAnimationState.View.FIRST_PERSON, 2L, "",
                        0.0F, 0.0F, 0.5F, 1.0F, false, false, 0.0D,
                        HumanoidArm.RIGHT));
        assertTrue(Math.abs(canonicalFirstPersonModel.rotationX("rightarm")
                - canonicalRestingArm) > 1.0F);
        assertEquals(0.0F, canonicalFirstPersonModel.rotationX("leftarm"), 1.0e-3F);

        final PlayerAnimationRuntime yawA = new PlayerAnimationRuntime(packs, Map.of());
        final PlayerAnimationRuntime yawB = new PlayerAnimationRuntime(packs, Map.of());
        final TestBoneModel yawModelA = new TestBoneModel();
        final TestBoneModel yawModelB = new TestBoneModel();
        yawA.sampleThirdPerson(yawModelA,
                state(PlayerAnimationState.View.THIRD_PERSON, 1L, "",
                        0.0F, 0.0F, 0.0F, 1.0F, false, false, 0.0D,
                        HumanoidArm.RIGHT, 35.0F, 15.0F));
        yawB.sampleThirdPerson(yawModelB,
                state(PlayerAnimationState.View.THIRD_PERSON, 1L, "",
                        0.0F, 0.0F, 0.0F, 1.0F, false, false, 0.0D,
                        HumanoidArm.RIGHT, 35.0F, 165.0F));
        assertPoseEquals(yawModelA, yawModelB);

        final PlayerAnimationRuntime firstPersonYawA = new PlayerAnimationRuntime(packs, Map.of());
        final PlayerAnimationRuntime firstPersonYawB = new PlayerAnimationRuntime(packs, Map.of());
        final TestBoneModel firstPersonYawModelA = new TestBoneModel();
        final TestBoneModel firstPersonYawModelB = new TestBoneModel();
        firstPersonYawA.sampleFirstPerson(firstPersonYawModelA,
                state(PlayerAnimationState.View.FIRST_PERSON, 1L, "",
                        0.0F, 0.0F, 0.0F, 1.0F, false, false, 0.0D,
                        HumanoidArm.RIGHT, -70.0F, 15.0F));
        firstPersonYawB.sampleFirstPerson(firstPersonYawModelB,
                state(PlayerAnimationState.View.FIRST_PERSON, 1L, "",
                        0.0F, 0.0F, 0.0F, 1.0F, false, false, 0.0D,
                        HumanoidArm.RIGHT, 70.0F, 15.0F));
        assertPoseEquals(firstPersonYawModelA, firstPersonYawModelB);

        final PlayerAnimationRuntime pitchFlat = new PlayerAnimationRuntime(packs, Map.of());
        final PlayerAnimationRuntime pitchDown = new PlayerAnimationRuntime(packs, Map.of());
        final TestBoneModel pitchFlatModel = new TestBoneModel();
        final TestBoneModel pitchDownModel = new TestBoneModel();
        pitchFlat.sampleFirstPerson(pitchFlatModel,
                stateWithPitch(PlayerAnimationState.View.FIRST_PERSON, 1L, 0.0F));
        pitchDown.sampleFirstPerson(pitchDownModel,
                stateWithPitch(PlayerAnimationState.View.FIRST_PERSON, 1L, 60.0F));
        assertPoseEquals(pitchFlatModel, pitchDownModel);
        assertEquals("0.0", pitchDown.debugSnapshot().firstPerson()
                .queries().get("body_x_rotation"));
        assertEquals("0.0", pitchDown.debugSnapshot().firstPerson()
                .queries().get("target_x_rotation"));
        assertEquals("60.0", pitchDown.debugSnapshot().firstPerson()
                .variables().get("player_x_rotation"));

        final PlayerAnimationRuntime thirdPersonPitchDown = new PlayerAnimationRuntime(packs, Map.of());
        final TestBoneModel thirdPersonPitchDownModel = new TestBoneModel();
        thirdPersonPitchDown.sampleThirdPerson(thirdPersonPitchDownModel,
                stateWithPitch(PlayerAnimationState.View.THIRD_PERSON, 1L, 60.0F));
        assertEquals("60.0", thirdPersonPitchDown.debugSnapshot().thirdPerson()
                .queries().get("body_x_rotation"));
        assertEquals("60.0", thirdPersonPitchDown.debugSnapshot().thirdPerson()
                .queries().get("target_x_rotation"));
        assertEquals("60.0", thirdPersonPitchDown.debugSnapshot().thirdPerson()
                .queries().get("head_x_rotation"));

        final PlayerAnimationRuntime standingRuntime = new PlayerAnimationRuntime(packs, Map.of());
        final PlayerAnimationRuntime swimmingRuntime = new PlayerAnimationRuntime(packs, Map.of());
        final TestBoneModel standingModel = new TestBoneModel();
        final TestBoneModel swimmingModel = new TestBoneModel();
        standingRuntime.sampleThirdPerson(standingModel,
                stateSwimming(PlayerAnimationState.View.THIRD_PERSON, 1L, 0.0F));
        swimmingRuntime.sampleThirdPerson(swimmingModel,
                stateSwimming(PlayerAnimationState.View.THIRD_PERSON, 1L, 1.0F));
        assertTrue(Math.abs(swimmingModel.rotationX("root")
                - standingModel.rotationX("root")) > 80.0F);

        final PlayerAnimationRuntime oneShotRuntime = new PlayerAnimationRuntime(packs, Map.of());
        final PlayerAnimationRuntime baselineRuntime = new PlayerAnimationRuntime(packs, Map.of());
        final TestBoneModel baseline = new TestBoneModel();
        final Animation oneShot = Animation.parse(JsonParser.parseString("""
                {"animations":{"animation.test.once":{"loop":false,"animation_length":0.1,
                  "bones":{"rightarm":{"rotation":[20,0,0]}}}}}
                """).getAsJsonObject()).getFirst();
        packs.getAnimationDefinitions().getAnimations().put("animation.test.once",
                new AnimationDefinitions.AnimationData(oneShot, AnimateBuilder.build(oneShot)));
        oneShotRuntime.playAnimation("animation.test.once", "default",
                "query.any_animation_finished", "__runtime_controller", 0.0F);
        oneShotRuntime.sampleThirdPerson(model,
                state(PlayerAnimationState.View.THIRD_PERSON, 7L, "", 0.0F, 0.0F, 0.0F));
        baselineRuntime.sampleThirdPerson(baseline,
                state(PlayerAnimationState.View.THIRD_PERSON, 7L, "", 0.0F, 0.0F, 0.0F));
        assertEquals(20.0F, model.rotationX("rightarm"), 1.0e-3F);
        oneShotRuntime.sampleThirdPerson(model,
                state(PlayerAnimationState.View.THIRD_PERSON, 9L, "", 0.0F, 0.0F, 0.0F));
        oneShotRuntime.sampleThirdPerson(model,
                state(PlayerAnimationState.View.THIRD_PERSON, 10L, "", 0.0F, 0.0F, 0.0F));
        baselineRuntime.sampleThirdPerson(baseline,
                state(PlayerAnimationState.View.THIRD_PERSON, 10L, "", 0.0F, 0.0F, 0.0F));
        assertEquals(baseline.rotationX("rightarm"), model.rotationX("rightarm"), 1.0e-3F);
    }

    @Test
    @Tag("workspace-resources")
    void runeLegendOpeningResetRestoresBothViewsBeforeTheCutsceneEnds() {
        final Path codeFunPacks = Path.of(System.getProperty("vbu.workspaceRoot"),
                "ec-deploy-assets", "resource-packs", "CodeFunCore");
        final PackManager packs = new PackManager(List.of(
                content(codeFunPacks.resolve("ec_hub.zip")),
                content(codeFunPacks.resolve("ec_rl.zip"))));
        final var reset = packs.getAnimationDefinitions().getAnimations()
                .get("animation.humanoid.base_pose");
        assertNotNull(reset);

        for (int actor = 1; actor <= 4; actor++) {
            final String openingName = "animation.rl_s3_scene1.player" + actor;
            final String followingName = "animation.rl_s3_scene2.player" + actor;
            final var opening = packs.getAnimationDefinitions().getAnimations().get(openingName);
            final var following = packs.getAnimationDefinitions().getAnimations().get(followingName);
            assertNotNull(opening);
            assertNotNull(following);
            assertEquals("hold_on_last_frame", opening.animation().getLoop().getValue());
            assertEquals(36.0F, opening.compiled().lengthInSeconds());

            final PlayerAnimationRuntime runtime = new PlayerAnimationRuntime(packs, Map.of());
            final PlayerAnimationRuntime baseline = new PlayerAnimationRuntime(packs, Map.of());
            final TestBoneModel actual = new TestBoneModel();
            final TestBoneModel expected = new TestBoneModel();
            runtime.playAnimation(openingName, "default", "",
                    "__runtime_controller", 0.0F);
            for (PlayerAnimationState.View view : PlayerAnimationState.View.values()) {
                final var state = state(view, 0L, "", 0.0F, 0.0F, 0.0F);
                sampleView(runtime, actual, state);
                sampleView(baseline, expected, state);
            }
            for (PlayerAnimationState.View view : PlayerAnimationState.View.values()) {
                final var state = state(view, 20L, "", 0.0F, 0.0F, 0.0F);
                sampleView(runtime, actual, state);
                sampleView(baseline, expected, state);
                assertFalse(expected.rotation("rightarm").equals(actual.rotation("rightarm")),
                        openingName + " must affect " + view + " before reset");
            }

            // 跳过时原剧情还有 35 秒，复位必须立即恢复两种视角，不能等待原动画自然结束。
            runtime.playAnimation("animation.humanoid.base_pose", "default",
                    "", "__runtime_controller", 0.0F);
            for (long tick : new long[]{21L, 40L}) {
                for (PlayerAnimationState.View view : PlayerAnimationState.View.values()) {
                    final var state = state(view, tick, "", 0.0F, 0.0F, 0.0F);
                    sampleView(runtime, actual, state);
                    sampleView(baseline, expected, state);
                    assertCompletePoseEquals(expected, actual);
                }
            }

            // 同一控制器的新动画替换旧动画；重复发包也必须恢复两种视角。
            runtime.playAnimation(openingName, "default", "",
                    "__runtime_controller", 0.0F);
            runtime.playAnimation(followingName, "default", "",
                    "__runtime_controller", 0.0F);
            final var nextState = state(PlayerAnimationState.View.THIRD_PERSON,
                    41L, "", 0.0F, 0.0F, 0.0F);
            sampleView(runtime, actual, nextState);
            sampleView(baseline, expected, nextState);
            assertFalse(expected.rotation("rightarm").equals(actual.rotation("rightarm")));
            runtime.playAnimation("animation.humanoid.base_pose", "default",
                    "", "__runtime_controller", 0.0F);
            runtime.playAnimation("animation.humanoid.base_pose", "default",
                    "", "__runtime_controller", 0.0F);
            for (PlayerAnimationState.View view : PlayerAnimationState.View.values()) {
                final var state = state(view, 42L, "", 0.0F, 0.0F, 0.0F);
                sampleView(runtime, actual, state);
                sampleView(baseline, expected, state);
                assertCompletePoseEquals(expected, actual);
            }
        }
    }

    private static void sampleView(PlayerAnimationRuntime runtime, TestBoneModel model,
                                   PlayerAnimationState state) {
        if (state.view() == PlayerAnimationState.View.FIRST_PERSON) {
            runtime.sampleFirstPerson(model, state);
        } else {
            runtime.sampleThirdPerson(model, state);
        }
    }

    @Test
    @Tag("workspace-resources")
    void skippedRuneLegendAnimationDoesNotRemainWhenTheOtherViewFirstRenders() {
        final Path codeFunPacks = Path.of(System.getProperty("vbu.workspaceRoot"),
                "ec-deploy-assets", "resource-packs", "CodeFunCore");
        final PackManager packs = new PackManager(List.of(
                content(codeFunPacks.resolve("ec_hub.zip")),
                content(codeFunPacks.resolve("ec_rl.zip"))));
        for (PlayerAnimationState.View initialView : PlayerAnimationState.View.values()) {
            final PlayerAnimationRuntime runtime = new PlayerAnimationRuntime(packs, Map.of());
            final PlayerAnimationRuntime baseline = new PlayerAnimationRuntime(packs, Map.of());
            final TestBoneModel actual = new TestBoneModel();
            final TestBoneModel expected = new TestBoneModel();
            runtime.playAnimation("animation.rl_s3_scene1.player1", "default", "",
                    "__runtime_controller", 0.0F);
            sampleView(runtime, actual, state(initialView, 500L, "", 0.0F, 0.0F, 0.0F));
            // 普通物品待机动画也有播放时钟，基线必须拥有相同的首次显示时刻。
            sampleView(baseline, expected, state(initialView, 500L, "", 0.0F, 0.0F, 0.0F));
            runtime.playAnimation("animation.humanoid.base_pose", "default", "",
                    "__runtime_controller", 0.0F);
            final PlayerAnimationState.View lateView = initialView == PlayerAnimationState.View.FIRST_PERSON
                    ? PlayerAnimationState.View.THIRD_PERSON : PlayerAnimationState.View.FIRST_PERSON;
            // 未显示的视角会同时消费剧情与复位，最终只能保留同控制器的最后状态。
            for (PlayerAnimationState.View view : List.of(lateView, initialView)) {
                final var state = state(view, 520L, "", 0.0F, 0.0F, 0.0F);
                sampleView(runtime, actual, state);
                sampleView(baseline, expected, state);
                assertCompletePoseEquals(expected, actual);
            }
        }
    }

    private static void assertCompletePoseEquals(TestBoneModel expected, TestBoneModel actual) {
        assertPoseEquals(expected, actual);
        for (String name : expected.bones.keySet()) {
            final IBoneTarget expectedBone = expected.bones.get(name);
            final IBoneTarget actualBone = actual.bones.get(name);
            assertEquals(expectedBone.getScaleX(), actualBone.getScaleX(), name + " scale X");
            assertEquals(expectedBone.getScaleY(), actualBone.getScaleY(), name + " scale Y");
            assertEquals(expectedBone.getScaleZ(), actualBone.getScaleZ(), name + " scale Z");
        }
    }

    @Test
    @Tag("workspace-resources")
    void bedrockMovementQueriesKeepWalkPhaseSeparateFromGroundDistance() throws Exception {
        final Path workspace = Path.of(System.getProperty("vbu.workspaceRoot"));
        final Path codeFunPacks = workspace.resolve("ec-deploy-assets/resource-packs/CodeFunCore");
        final PackManager packs = new PackManager(List.of(
                content(codeFunPacks.resolve("ec_hub.zip")),
                content(codeFunPacks.resolve("ec_ze.zip")),
                content(codeFunPacks.resolve("ec_gun_res.zip"))));

        final TestBoneModel phaseZeroModel = new TestBoneModel();
        final TestBoneModel phaseOneModel = new TestBoneModel();
        new PlayerAnimationRuntime(packs, Map.of()).sampleThirdPerson(phaseZeroModel,
                movementState(PlayerAnimationState.View.THIRD_PERSON,
                        1L, 0.0D, 0.0F, 1.0F, true, false));
        new PlayerAnimationRuntime(packs, Map.of()).sampleThirdPerson(phaseOneModel,
                movementState(PlayerAnimationState.View.THIRD_PERSON,
                        1L, 0.0D, 1.0F, 1.0F, true, false));
        assertTrue(Math.abs(phaseZeroModel.rotationX("rightarm")
                - phaseOneModel.rotationX("rightarm")) > 5.0F);

        final PlayerAnimationRuntime firstA = new PlayerAnimationRuntime(packs, Map.of());
        final PlayerAnimationRuntime firstB = new PlayerAnimationRuntime(packs, Map.of());
        final TestBoneModel firstModelA = new TestBoneModel();
        final TestBoneModel firstModelB = new TestBoneModel();
        firstA.sampleFirstPerson(firstModelA, movementState(PlayerAnimationState.View.FIRST_PERSON,
                1L, 0.0D, 0.0F, 0.4F, true, false));
        firstB.sampleFirstPerson(firstModelB, movementState(PlayerAnimationState.View.FIRST_PERSON,
                1L, 0.0D, 0.0F, 0.4F, true, false));
        firstA.sampleFirstPerson(firstModelA, movementState(PlayerAnimationState.View.FIRST_PERSON,
                2L, 0.25D, 0.0F, 0.4F, true, false));
        firstB.sampleFirstPerson(firstModelB, movementState(PlayerAnimationState.View.FIRST_PERSON,
                2L, 0.25D, 12.0F, 0.4F, true, false));
        assertPoseEquals(firstModelA, firstModelB);

        final PlayerAnimationRuntime.MovementDistance distance =
                new PlayerAnimationRuntime.MovementDistance();
        assertEquals(0.0D, distance.update(movementState(PlayerAnimationState.View.FIRST_PERSON,
                0L, 0.0D, 0.0F, 0.0F, true, false)), 1.0e-6D);
        assertEquals(0.0D, distance.update(movementState(PlayerAnimationState.View.FIRST_PERSON,
                1L, 1.0D, 0.0F, 0.0F, false, false)), 1.0e-6D);
        assertEquals(0.0D, distance.update(movementState(PlayerAnimationState.View.FIRST_PERSON,
                2L, 2.0D, 0.0F, 0.0F, false, false)), 1.0e-6D);
        assertEquals(0.0D, distance.update(movementState(PlayerAnimationState.View.FIRST_PERSON,
                3L, 3.0D, 0.0F, 0.0F, true, true)), 1.0e-6D);
        assertEquals(0.0D, distance.update(movementState(PlayerAnimationState.View.FIRST_PERSON,
                4L, 4.0D, 0.0F, 0.0F, true, true)), 1.0e-6D);
        assertEquals(1.0D, distance.update(movementState(PlayerAnimationState.View.FIRST_PERSON,
                5L, 5.0D, 0.0F, 0.0F, true, false)), 1.0e-6D);
    }

    @Test
    @Tag("workspace-resources")
    void thirdPersonBowUseAppliesBedrockBowPose() throws Exception {
        final Path packsRoot = Path.of(System.getProperty("vbu.workspaceRoot"),
                "ec-deploy-assets", "bedrock-loader-packs");
        final Path codeFunPacks = Path.of(System.getProperty("vbu.workspaceRoot"),
                "ec-deploy-assets", "resource-packs", "CodeFunCore");
        final PackManager packs = new PackManager(List.of(
                content(packsRoot.resolve("vanilla.zip")),
                content(codeFunPacks.resolve("ec_hub.zip")),
                content(codeFunPacks.resolve("ec_ze.zip")),
                content(codeFunPacks.resolve("rl_defense.zip")),
                content(codeFunPacks.resolve("rl_defense_ec_entity.zip"))));
        final PlayerAnimationRuntime runtime = new PlayerAnimationRuntime(packs, Map.of());
        final TestBoneModel model = new TestBoneModel();
        runtime.sampleThirdPerson(model, stateUsingBow(1L));

        assertEquals("0.0", runtime.debugSnapshot().thirdPerson().queries().get("has_target"));
        assertEquals(0.95D, Double.parseDouble(runtime.debugSnapshot().thirdPerson()
                .variables().get("item_use_normalized")), 1.0e-6D);
        assertEquals(-90.0F, model.rotationX("rightarm"), 1.0e-3F);
        assertEquals(-90.0F, model.rotationX("leftarm"), 1.0e-3F);
        assertEquals(35.0F, model.rotationY("rightitem"), 1.0e-3F);

        final PackManager vanillaOnly = new PackManager(List.of(content(packsRoot.resolve("vanilla.zip"))));
        final PlayerAnimationRuntime vanillaRuntime = new PlayerAnimationRuntime(vanillaOnly, Map.of());
        final TestBoneModel vanillaModel = new TestBoneModel();
        vanillaRuntime.sampleThirdPerson(vanillaModel, stateUsingBow(11L));
        assertEquals(-90.0F, vanillaModel.rotationX("rightarm"), 1.0e-3F);
        assertEquals(-5.0F, vanillaModel.rotationY("rightarm"), 1.0e-3F);
        assertEquals(-90.0F, vanillaModel.rotationX("leftarm"), 1.0e-3F);
        assertEquals(27.5F, vanillaModel.rotationY("leftarm"), 1.0e-3F);

        runtime.sampleThirdPerson(model, state(2L, "minecraft:stick"));
        assertEquals("0.0", runtime.debugSnapshot().thirdPerson().queries().get("has_target"));
    }

    @Test
    @Tag("workspace-resources")
    void thirdPersonBowKeepsBothArmsAlignedWhenCameraTurns() throws Exception {
        final Path workspace = Path.of(System.getProperty("vbu.workspaceRoot"));
        final Path packsRoot = workspace.resolve("ec-deploy-assets/bedrock-loader-packs");
        final Path codeFunPacks = workspace.resolve("ec-deploy-assets/resource-packs/CodeFunCore");
        final PackManager packs = new PackManager(List.of(
                content(packsRoot.resolve("vanilla.zip")),
                content(codeFunPacks.resolve("ec_hub.zip")),
                content(codeFunPacks.resolve("ec_ze.zip")),
                content(codeFunPacks.resolve("rl_defense.zip")),
                content(codeFunPacks.resolve("rl_defense_ec_entity.zip"))));

        final PlayerAnimationRuntime runtime = new PlayerAnimationRuntime(packs, Map.of());
        final TestBoneModel model = new TestBoneModel();
        runtime.sampleThirdPerson(model, stateUsingBow(2L, 31.0F, -17.0F));

        assertEquals(-107.0F, model.rotationX("rightarm"), 1.0e-3F);
        assertEquals(-107.0F, model.rotationX("leftarm"), 1.0e-3F);
        assertEquals(32.5F, model.rotationY("leftarm") - model.rotationY("rightarm"), 1.0e-3F);
        assertEquals(35.0F, model.rotationY("rightitem"), 1.0e-3F);
    }

    @Test
    @Tag("workspace-resources")
    void woodenSwordAttachableResolvesToNonEmptyTextureMeshGeometry() throws Exception {
        final Path packPath = Path.of(System.getProperty("vbu.workspaceRoot"),
                "ec-deploy-assets", "resource-packs", "CodeFunCore", "rl_defense.zip");
        final PackManager packs = new PackManager(List.of(content(packPath)));

        final var candidates = packs.getAttachableDefinitions()
                .candidatesFor("minecraft:wooden_sword");
        assertTrue(candidates.stream().anyMatch(candidate ->
                candidate.identifier().equals("minecraft:wooden_sword.player")));

        final var geometry = packs.getModelDefinitions().getEntityModels().get("geometry.sword");
        assertNotNull(geometry);
        final var itemBone = geometry.getParents().stream()
                .filter(parent -> parent.getName().equals("rightitem"))
                .findFirst()
                .orElseThrow();
        assertTrue(itemBone.getTextureMeshes().size() > 0);
        assertEquals("default", itemBone.getTextureMeshes().getFirst().getTexture());
    }

    @Test
    @Tag("workspace-resources")
    void woodenSwordAttachableEvaluatesBedrockAlphaTestAsDoubleSided() throws Exception {
        final Path packPath = Path.of(System.getProperty("vbu.workspaceRoot"),
                "ec-deploy-assets", "resource-packs", "CodeFunCore", "rl_defense.zip");
        final PackManager packs = new PackManager(List.of(content(packPath)));
        final var candidate = packs.getAttachableDefinitions().candidatesFor("minecraft:wooden_sword")
                .stream()
                .filter(entry -> entry.identifier().equals("minecraft:wooden_sword.player"))
                .findFirst()
                .orElseThrow();
        final MutableObjectBinding variables = new MutableObjectBinding();
        variables.set("is_enchanted", Value.of(false));
        final Scope scope = Scope.create();
        scope.set("variable", variables);

        final List<RenderControllerEvaluator.EvaluatedRenderPass> passes =
                RenderControllerEvaluator.evaluatePasses(candidate.data(), scope,
                        MoLangEvaluationContext.EMPTY, packs.getRenderControllerDefinitions(),
                        Map.of("geometry.sword", "default"),
                        Map.of("textures/items/wood_sword", "default",
                                "textures/misc/enchanted_item_glint", "enchanted"));

        assertEquals(1, passes.size());
        assertEquals("geometry.sword", passes.getFirst().geometryValue());
        assertEquals("textures/items/wood_sword", passes.getFirst().textureValue());
        assertEquals(RenderControllerEvaluator.BlendMode.ALPHA_TEST,
                passes.getFirst().blendMode());
        assertFalse(passes.getFirst().cull());
    }

    private static PlayerAnimationState state(long tick, String mainHandIdentifier) {
        return state(PlayerAnimationState.View.THIRD_PERSON, tick,
                mainHandIdentifier, 0.0F, 0.0F, 0.0F);
    }

    private static PlayerAnimationState stateUsingBow(long tick) {
        return stateUsingBow(tick, 0.0F, 0.0F);
    }

    private static PlayerAnimationState stateUsingBow(long tick, float relativeHeadYaw, float pitch) {
        return new PlayerAnimationState(
                UUID.fromString("00000000-0000-0000-0000-000000000001"),
                new PlayerAnimationOwner(PLAYER_INSTANCE, LEVEL_INSTANCE),
                PlayerAnimationState.View.THIRD_PERSON, tick, 0.0F, HumanoidArm.RIGHT,
                InteractionHand.MAIN_HAND, "minecraft:bow", "", Set.of(),
                tick, 0.0F, 0.0F, 0.0F, pitch, relativeHeadYaw, 0.0F, 0.0F,
                1.0F, 1.0F, false, true, true, false, false, false, false,
                false, false, false, true, false, false, true, false, false, false,
                1, 19, 20, 0.0F, 0.0F, 0.0D, 0.0D, 0.0D, 0.0D, 0.0D, 0.0F, 0.0F);
    }

    private static PlayerAnimationState state(PlayerAnimationState.View view, long tick,
                                              String mainHandIdentifier, float positionX,
                                              float walkSpeed, float attackTime) {
        return state(view, tick, mainHandIdentifier, positionX, walkSpeed, attackTime,
                1.0F, false, false, 0.0D);
    }

    private static PlayerAnimationState state(PlayerAnimationState.View view, long tick,
                                              String mainHandIdentifier, float positionX,
                                              float walkSpeed, float attackTime, float armHeight,
                                              boolean slim, boolean bobAnimation, double deltaX) {
        return state(view, tick, mainHandIdentifier, positionX, walkSpeed, attackTime,
                armHeight, slim, bobAnimation, deltaX, HumanoidArm.RIGHT);
    }

    private static PlayerAnimationState state(PlayerAnimationState.View view, long tick,
                                              String mainHandIdentifier, float positionX,
                                              float walkSpeed, float attackTime, float armHeight,
                                              boolean slim, boolean bobAnimation, double deltaX,
                                              HumanoidArm mainArm) {
        return state(view, tick, mainHandIdentifier, positionX, walkSpeed, attackTime,
                armHeight, slim, bobAnimation, deltaX, mainArm, 0.0F, 0.0F);
    }

    private static PlayerAnimationState state(PlayerAnimationState.View view, long tick,
                                              String mainHandIdentifier, float positionX,
                                              float walkSpeed, float attackTime, float armHeight,
                                              boolean slim, boolean bobAnimation, double deltaX,
                                              HumanoidArm mainArm, float relativeHeadYaw,
                                              float bodyYaw) {
        return state(view, tick, mainHandIdentifier, positionX, walkSpeed, attackTime,
                armHeight, slim, bobAnimation, deltaX, mainArm, relativeHeadYaw, bodyYaw,
                0.0F, 0.0F);
    }

    private static PlayerAnimationState stateAtPartial(PlayerAnimationState.View view, long tick,
                                                       String mainHandIdentifier, float positionX,
                                                       float walkSpeed, float attackTime,
                                                       float partialTick) {
        return state(view, tick, mainHandIdentifier, positionX, walkSpeed, attackTime,
                1.0F, false, true, 0.1D, HumanoidArm.RIGHT, 0.0F, 0.0F,
                partialTick, 0.0F);
    }

    private static PlayerAnimationState stateWithPitch(PlayerAnimationState.View view, long tick,
                                                       float pitch) {
        return state(view, tick, "", 0.0F, 0.0F, 0.0F,
                1.0F, false, false, 0.0D, HumanoidArm.RIGHT, 0.0F, 0.0F,
                0.0F, pitch);
    }

    private static PlayerAnimationState stateSwimming(PlayerAnimationState.View view, long tick,
                                                       float swimAmount) {
        return state(view, tick, "", 0.0F, 0.0F, 0.0F,
                1.0F, false, false, 0.0D, HumanoidArm.RIGHT, 0.0F, 0.0F,
                0.0F, 0.0F, swimAmount, swimAmount > 0.0F);
    }

    private static PlayerAnimationState state(PlayerAnimationState.View view, long tick,
                                              String mainHandIdentifier, float positionX,
                                              float walkSpeed, float attackTime, float armHeight,
                                              boolean slim, boolean bobAnimation, double deltaX,
                                              HumanoidArm mainArm, float relativeHeadYaw,
                                              float bodyYaw, float partialTick, float pitch) {
        return state(view, tick, mainHandIdentifier, positionX, walkSpeed, attackTime,
                armHeight, slim, bobAnimation, deltaX, mainArm, relativeHeadYaw, bodyYaw,
                partialTick, pitch, 0.0F, false);
    }

    private static PlayerAnimationState state(PlayerAnimationState.View view, long tick,
                                              String mainHandIdentifier, float positionX,
                                              float walkSpeed, float attackTime, float armHeight,
                                              boolean slim, boolean bobAnimation, double deltaX,
                                              HumanoidArm mainArm, float relativeHeadYaw,
                                              float bodyYaw, float partialTick, float pitch,
                                              float swimAmount, boolean swimming) {
        return new PlayerAnimationState(
                UUID.fromString("00000000-0000-0000-0000-000000000001"),
                new PlayerAnimationOwner(PLAYER_INSTANCE, LEVEL_INSTANCE),
                view, tick, partialTick,
                mainArm, InteractionHand.MAIN_HAND,
                mainHandIdentifier, "", Set.of(),
                tick, positionX, walkSpeed, attackTime,
                pitch, relativeHeadYaw, bodyYaw, swimAmount, 1.0F, armHeight, slim,
                true, true, false, false, false, swimming, false,
                false, false, false, false, false, false, false, false, bobAnimation,
                0, 0, 0, 0.0F, 0.0F,
                positionX, 0.0D, deltaX, 0.0D, 0.0D, 0.0F, 0.0F);
    }

    private static PlayerAnimationState movementState(PlayerAnimationState.View view, long tick,
                                                      double positionX, float walkPosition,
                                                      float walkSpeed, boolean onGround,
                                                      boolean crouching) {
        return new PlayerAnimationState(
                UUID.fromString("00000000-0000-0000-0000-000000000001"),
                new PlayerAnimationOwner(PLAYER_INSTANCE, LEVEL_INSTANCE),
                view, tick, 0.0F, HumanoidArm.RIGHT, InteractionHand.MAIN_HAND,
                "", "", Set.of(), tick, walkPosition, walkSpeed, 0.0F,
                0.0F, 0.0F, 0.0F, 0.0F, 1.0F, 1.0F, false,
                true, onGround, false, crouching, false, false, false,
                false, false, false, false, false, false, false, false, true,
                0, 0, 0, 0.0F, 0.0F,
                positionX, 0.0D, 0.1D, 0.0D, 0.0D, 0.0F, 0.0F);
    }

    private static void assertPoseEquals(TestBoneModel expected, TestBoneModel actual) {
        for (String name : expected.bones.keySet()) {
            assertEquals(expected.bones.get(name).getRotation(),
                    actual.bones.get(name).getRotation(), name + " rotation");
            assertEquals(expected.bones.get(name).getOffset(),
                    actual.bones.get(name).getOffset(), name + " offset");
        }
    }

    private static Content content(Path path) {
        try {
            return new Content(Files.readAllBytes(path));
        } catch (java.io.IOException exception) {
            throw new java.io.UncheckedIOException(exception);
        }
    }

    private static final class TestBoneModel implements IBoneModel {
        private final Map<String, IBoneTarget> bones = new LinkedHashMap<>();

        private TestBoneModel() {
            for (String name : List.of("root", "body", "head", "rightarm", "leftarm",
                    "rightleg", "leftleg", "rightitem", "leftitem")) {
                bones.put(name, new TestBone(name));
            }
        }

        private float rotationX(String name) {
            return bones.get(name).getRotation().x;
        }

        private float rotationY(String name) {
            return bones.get(name).getRotation().y;
        }

        private float rotationZ(String name) {
            return bones.get(name).getRotation().z;
        }

        private Vector3f rotation(String name) {
            return new Vector3f(bones.get(name).getRotation());
        }

        private float offsetX(String name) {
            return bones.get(name).getOffset().x;
        }

        private float offsetY(String name) {
            return bones.get(name).getOffset().y;
        }

        @Override
        public Map<String, IBoneTarget> getBoneIndex() {
            return bones;
        }

        @Override
        public Iterable<IBoneTarget> getAllBones() {
            return bones.values();
        }

        @Override
        public void resetAllBones() {
            bones.values().forEach(IBoneTarget::resetToDefaultPose);
        }
    }

    private static final class TestBone implements IBoneTarget {
        private final String name;
        private final Vector3f rotation = new Vector3f();
        private final Vector3f offset = new Vector3f();
        private float scaleX = 1.0F;
        private float scaleY = 1.0F;
        private float scaleZ = 1.0F;
        private boolean entityRelativeRotation;

        private TestBone(String name) {
            this.name = name;
        }

        @Override
        public String getName() {
            return name;
        }

        @Override
        public Vector3f getRotation() {
            return rotation;
        }

        @Override
        public Vector3f getOffset() {
            return offset;
        }

        @Override
        public boolean isEntityRelativeRotation() {
            return entityRelativeRotation;
        }

        @Override
        public void setEntityRelativeRotation(boolean relative) {
            entityRelativeRotation = relative;
        }

        @Override
        public float getScaleX() {
            return scaleX;
        }

        @Override
        public float getScaleY() {
            return scaleY;
        }

        @Override
        public float getScaleZ() {
            return scaleZ;
        }

        @Override
        public void setScale(float x, float y, float z) {
            scaleX = x;
            scaleY = y;
            scaleZ = z;
        }

        @Override
        public void addOffset(Vector3f value) {
            offset.add(value);
        }

        @Override
        public void addRotation(Vector3f value) {
            rotation.add(value);
        }

        @Override
        public void addScale(float x, float y, float z) {
            scaleX += x;
            scaleY += y;
            scaleZ += z;
        }

        @Override
        public void resetToDefaultPose() {
            rotation.zero();
            offset.zero();
            scaleX = 1.0F;
            scaleY = 1.0F;
            scaleZ = 1.0F;
            entityRelativeRotation = false;
        }

        @Override
        public Map<String, IBoneTarget> getChildren() {
            return Map.of();
        }
    }
}
