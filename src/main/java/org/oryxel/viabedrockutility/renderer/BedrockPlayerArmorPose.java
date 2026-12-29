package org.oryxel.viabedrockutility.renderer;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelPart;
import org.joml.Matrix4f;
import org.oryxel.viabedrockutility.attachable.AttachableHostContext;

import java.lang.ref.WeakReference;
import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.Supplier;

/** Carries Bedrock parent-bone deformation from the custom player mesh to flat vanilla armor. */
public final class BedrockPlayerArmorPose {
    private static final Map<ModelPart, Supplier<Matrix4f>> SOURCE_DEFORMATIONS =
            Collections.synchronizedMap(new WeakHashMap<>());
    private static final Map<ModelPart, Matrix4f> ARMOR_PREFIXES =
            Collections.synchronizedMap(new WeakHashMap<>());

    private BedrockPlayerArmorPose() {
    }

    public static void update(PlayerModel model) {
        final BedrockPlayerModelMetadata metadata = BedrockPlayerModelMetadata.get(model);
        if (metadata == null) {
            return;
        }
        // 只在建立骨架时登记。弱引用不能通过元数据反向持有 WeakHashMap 的部件键。
        WeakReference<BedrockPlayerModelMetadata> source = new WeakReference<>(metadata);
        update(model.head, source, metadata.firstBone("head"));
        update(model.body, source, metadata.firstBone("body"));
        update(model.rightArm, source, metadata.firstBone("rightarm", "right_arm"));
        update(model.leftArm, source, metadata.firstBone("leftarm", "left_arm"));
        update(model.rightLeg, source, metadata.firstBone("rightleg", "right_leg"));
        update(model.leftLeg, source, metadata.firstBone("leftleg", "left_leg"));
    }

    public static void copy(ModelPart source, ModelPart target) {
        Supplier<Matrix4f> pose = SOURCE_DEFORMATIONS.get(source);
        Matrix4f deformation = pose == null ? null : pose.get();
        if (deformation == null) {
            ARMOR_PREFIXES.remove(target);
        } else {
            ARMOR_PREFIXES.put(target, new Matrix4f(deformation));
            // The prefix is the source player's complete current presentation deformation.
            // Retaining fields copied by HumanoidModel.copyPropertiesTo would apply crouch,
            // swing, rotation, or scale a second time after that prefix.
            target.loadPose(target.getInitialPose());
        }
    }

    public static void apply(ModelPart part, PoseStack poses) {
        final Matrix4f prefix = ARMOR_PREFIXES.get(part);
        if (prefix != null) {
            poses.mulPose(prefix);
        }
    }

    private static void update(ModelPart part, WeakReference<BedrockPlayerModelMetadata> source,
                               BedrockPlayerModelMetadata.Bone bone) {
        if (bone == null) {
            SOURCE_DEFORMATIONS.remove(part);
            return;
        }
        String key = bone.key();
        SOURCE_DEFORMATIONS.put(part, () -> {
            // 原版盔甲真正复制部件时才需要姿态。此处可见当前的附加层和全身动作。
            BedrockPlayerModelMetadata metadata = source.get();
            if (metadata == null) return null;
            return new AttachableHostContext(metadata).deformationMatrix(metadata.bone(key));
        });
    }

    static void set(ModelPart part, Matrix4f deformation) {
        if (deformation == null) {
            SOURCE_DEFORMATIONS.remove(part);
        } else {
            Matrix4f captured = new Matrix4f(deformation);
            SOURCE_DEFORMATIONS.put(part, () -> captured);
        }
    }
}
