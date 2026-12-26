package org.oryxel.viabedrockutility.attachable;

import net.minecraft.world.entity.HumanoidArm;
import org.joml.Matrix4f;
import net.easecation.bedrockmotion.model.EntityRotationTransform;
import org.oryxel.viabedrockutility.mixin.interfaces.IModelPart;
import org.joml.Vector3f;
import org.oryxel.viabedrockutility.renderer.BedrockModelPartTransform;
import org.oryxel.viabedrockutility.renderer.BedrockPlayerModelMetadata;

import java.util.List;
import java.util.function.Function;

/** Resolves Bedrock player binding bones and their bind/current deformation matrices. */
public final class AttachableHostContext {
    public static final String FIRST_PERSON_PROFILE = "bedrock_player_runtime";
    private static final Matrix4f FIRST_PERSON_CAMERA = cameraAtHeight(27.41F);
    // 网易客户端第一人称以肩部为高度基准；更换骨架时，X、Z 仍沿用模型坐标。
    private static final float EYE_ABOVE_SHOULDER = 6.0F;
    private final BedrockPlayerModelMetadata metadata;
    private final FirstPersonHostMeshPolicy firstPersonHostMeshPolicy;

    public AttachableHostContext(BedrockPlayerModelMetadata metadata) {
        this(metadata, FirstPersonHostMeshPolicy.HIDDEN);
    }

    AttachableHostContext(BedrockPlayerModelMetadata metadata, FirstPersonHostMeshPolicy firstPersonHostMeshPolicy) {
        if (metadata == null) {
            throw new IllegalArgumentException("Attachable host requires VBU BedrockPlayerModelMetadata");
        }
        this.metadata = metadata;
        this.firstPersonHostMeshPolicy = firstPersonHostMeshPolicy;
    }

    BedrockPlayerModelMetadata metadata() { return metadata; }

    public BedrockPlayerModelMetadata.Bone itemBone(AttachableQueryContext.LogicalHand hand,
                                                    HumanoidArm physicalArm) {
        return metadata.firstBone(physicalArm == HumanoidArm.RIGHT ? "rightitem" : "leftitem");
    }

    public BedrockPlayerModelMetadata.Bone armBone(HumanoidArm physicalArm) {
        return physicalArm == HumanoidArm.RIGHT
                ? metadata.firstBone("rightarm", "right_arm")
                : metadata.firstBone("leftarm", "left_arm");
    }

    public BedrockPlayerModelMetadata.Bone bindingBone(String binding,
                                                       AttachableQueryContext.LogicalHand hand,
                                                       HumanoidArm physicalArm) {
        final String normalized = BedrockPlayerModelMetadata.normalize(binding);
        if (normalized.isBlank()) {
            return itemBone(hand, physicalArm);
        }
        return metadata.firstBone(normalized);
    }

    public Matrix4f bindWorldMatrix(BedrockPlayerModelMetadata.Bone bone) {
        return worldMatrix(metadata.chainTo(bone), false);
    }

    public Matrix4f currentWorldMatrix(BedrockPlayerModelMetadata.Bone bone) {
        return worldMatrix(metadata.chainTo(bone), true);
    }

    public Matrix4f deformationMatrix(BedrockPlayerModelMetadata.Bone bone) {
        return BedrockTransformConvention.hostDeformation(currentWorldMatrix(bone), bindWorldMatrix(bone));
    }

    /** Full semantic pose is necessary when flattening crosses an entity-relative ancestor.
     * A prefix cannot undo an animated zero-scale presentation parent.
     */
    public Matrix4f absoluteParentPoseForRelativeChain(BedrockPlayerModelMetadata.Bone bone) {
        final var chain = metadata.chainTo(bone);
        for (BedrockPlayerModelMetadata.Bone ancestor : chain) {
            if (((IModelPart)(Object)ancestor.part()).viaBedrockUtility$isEntityRelativeRotation()) {
                if (chain.size() == 1) return new Matrix4f();
                final var parent = chain.get(chain.size() - 2);
                return worldMatrix(chain.subList(0, chain.size() - 1), true)
                        .mul(localMatrix(parent, false).invert());
            }
        }
        return null;
    }

    /** 补回被玩家渲染树扁平化移除的祖先，不对动画矩阵求逆，兼容零缩放隐藏。 */
    public Matrix4f flattenedParentPose(BedrockPlayerModelMetadata.Bone bone) {
        if (bone.parentKey().equals(bone.presentationParentKey())) {
            return null;
        }
        final List<BedrockPlayerModelMetadata.Bone> chain = metadata.chainTo(bone);
        final Matrix4f result = new Matrix4f();
        Matrix4f bindParent = null;
        for (int index = 0; index < chain.size() - 1; index++) {
            final BedrockPlayerModelMetadata.Bone parent = chain.get(index);
            if (parent.key().equals(bone.presentationParentKey())) {
                // 这个祖先已由真实 ModelPart 树渲染，只保留其绑定空间。
                result.identity();
                bindParent = localMatrix(parent, false);
                continue;
            }
            if (bindParent != null) {
                result.mul(new Matrix4f(bindParent).invert());
            }
            result.mul(localMatrix(parent, true));
            bindParent = localMatrix(parent, false);
        }
        if (bindParent != null) {
            result.mul(new Matrix4f(bindParent).invert());
        }
        return result;
    }

    /** Complete deformation of the flattened third-person presentation chain for armor layers. */
    public Matrix4f presentationDeformationMatrix(BedrockPlayerModelMetadata.Bone bone) {
        return BedrockTransformConvention.hostDeformation(
                worldMatrix(metadata.presentationChainTo(bone), true),
                worldMatrix(metadata.presentationChainTo(bone), false));
    }

    public Matrix4f attachmentMatrix(BedrockPlayerModelMetadata.Bone bone) {
        return BedrockTransformConvention.hostAttachment(
                currentWorldMatrix(bone), bindWorldMatrix(bone), bone.pivot());
    }

    public Matrix4f firstPersonAttachmentMatrix(BedrockPlayerModelMetadata.Bone bone) {
        return firstPersonAttachmentMatrix(bone, bone.pivot());
    }

    public Matrix4f firstPersonAttachmentMatrix(BedrockPlayerModelMetadata.Bone bone,
                                                Vector3f anchorPixels) {
        List<BedrockPlayerModelMetadata.Bone> chain = metadata.chainTo(bone);
        for (BedrockPlayerModelMetadata.Bone ancestor : chain) {
            if (ancestor.key().equals("right_arm") || ancestor.key().equals("left_arm")) {
                // 绑定点使用当前骨骼坐标系，去掉绑定姿态会同时抹掉物品骨骼的初始旋转。
                Matrix4f world = cameraForArm(ancestor).mul(worldMatrix(chain, true));
                return placeAtAnchor(world, anchorPixels);
            }
        }
        return BedrockTransformConvention.hostAttachment(
                firstPersonWorldMatrix(bone), bindWorldMatrix(bone), anchorPixels);
    }

    static Matrix4f placeAtAnchor(Matrix4f world, Vector3f anchorPixels) {
        float unit = 1.0F / BedrockTransformConvention.PIXELS_PER_BLOCK;
        return world.translate(anchorPixels.x * unit, anchorPixels.y * unit, anchorPixels.z * unit);
    }

    private static Matrix4f cameraAtHeight(float eyeY) {
        return BedrockTransformConvention.blockbenchSceneToRenderSpace(new Matrix4f().lookAt(
                0.0F, eyeY, 0.0F, 0.0F, eyeY, 10.0F, 0.0F, 1.0F, 0.0F));
    }

    static Matrix4f cameraForArm(BedrockPlayerModelMetadata.Bone arm) {
        float shoulderY = BedrockTransformConvention.PLAYER_PRESENTATION_ORIGIN_Y - arm.pivot().y;
        return cameraAtHeight(shoulderY + EYE_ABOVE_SHOULDER);
    }

    public FirstPersonHostMeshPolicy firstPersonHostMeshPolicy() {
        return firstPersonHostMeshPolicy;
    }

    static Matrix4f firstPersonCameraMatrix() {
        return new Matrix4f(FIRST_PERSON_CAMERA);
    }

    /** Prefixes a direct ModelPart render without mutating the host model's current pose. */
    public Matrix4f firstPersonArmRenderPrefix(BedrockPlayerModelMetadata.Bone armBone) {
        final String parentKey = armBone.parentKey();
        if (parentKey == null || parentKey.isBlank()) {
            return cameraForArm(armBone);
        }
        // PlayerModel's arm is flattened beneath root. ModelPart.render applies the arm's
        // complete current absolute transform itself, so the prefix contains only the semantic
        // Bedrock parent chain, exactly like the 26.1 PlayerBoneModel path.
        final BedrockPlayerModelMetadata.Bone parent = metadata.bone(parentKey);
        if (parent == null) {
            throw new IllegalStateException("Player arm semantic parent is missing: " + parentKey);
        }
        // The flattened ModelPart.render() consumes the arm's current absolute transform. Convert
        // that absolute transform into the arm's semantic local space against the body's bind pose
        // before applying the current semantic parent chain. This matters for player geometries with
        // a non-identity body bind rotation/scale; omitting it silently skews or pins the arm.
        return cameraForArm(armBone).mul(currentWorldMatrix(parent))
                .mul(new Matrix4f(bindWorldMatrix(parent)).invert());
    }

    public List<String> semanticChain(BedrockPlayerModelMetadata.Bone bone) {
        return metadata.chainTo(bone).stream().map(BedrockPlayerModelMetadata.Bone::key).toList();
    }

    public List<String> presentationChain(BedrockPlayerModelMetadata.Bone bone) {
        return metadata.presentationChainTo(bone).stream().map(BedrockPlayerModelMetadata.Bone::key).toList();
    }

    private Matrix4f firstPersonWorldMatrix(BedrockPlayerModelMetadata.Bone bone) {
        return firstPersonWorldMatrix(metadata.chainTo(bone),
                entry -> localMatrix(entry, true),
                entry -> localMatrix(entry, false));
    }

    static Matrix4f firstPersonWorldMatrix(
            List<BedrockPlayerModelMetadata.Bone> chain,
            Function<BedrockPlayerModelMetadata.Bone, Matrix4f> currentAbsoluteMatrix,
            Function<BedrockPlayerModelMetadata.Bone, Matrix4f> bindAbsoluteMatrix) {
        final Matrix4f matrix = firstPersonCameraMatrix();
        matrix.mul(worldMatrix(chain, currentAbsoluteMatrix, bindAbsoluteMatrix, true));
        return matrix;
    }

    private static Matrix4f worldMatrix(List<BedrockPlayerModelMetadata.Bone> chain, boolean current) {
        return worldMatrix(chain,
                bone -> localMatrix(bone, current),
                bone -> localMatrix(bone, false), current);
    }

    /**
     * Rebuilds a semantic Bedrock chain from flattened ModelPart transforms. Each player ModelPart stores
     * an absolute bind pivot, so a child local transform is derived against its bind parent. Using the
     * current parent here would cancel parent animation instead of inheriting it.
     */
    private static Matrix4f worldMatrix(
            List<BedrockPlayerModelMetadata.Bone> chain,
            Function<BedrockPlayerModelMetadata.Bone, Matrix4f> currentAbsoluteMatrix,
            Function<BedrockPlayerModelMetadata.Bone, Matrix4f> bindAbsoluteMatrix, boolean current) {
        final Matrix4f matrix = new Matrix4f();
        Matrix4f bindParent = null;
        for (BedrockPlayerModelMetadata.Bone bone : chain) {
            final Matrix4f currentAbsolute = currentAbsoluteMatrix.apply(bone);
            final Matrix4f local = bindParent == null
                    ? currentAbsolute
                    : new Matrix4f(bindParent).invert().mul(currentAbsolute);
            matrix.mul(local);
            if (current && ((IModelPart)(Object)bone.part()).viaBedrockUtility$isEntityRelativeRotation()) {
                Vector3f pivot = ((IModelPart)(Object)bone.part()).viaBedrockUtility$getPivot();
                EntityRotationTransform.apply(matrix, new Matrix4f(), currentAbsolute,
                        pivot.x / 16, pivot.y / 16, pivot.z / 16, new Matrix4f());
            }
            bindParent = bindAbsoluteMatrix.apply(bone);
        }
        return matrix;
    }

    private static Matrix4f localMatrix(BedrockPlayerModelMetadata.Bone bone, boolean current) {
        if (current) {
            return BedrockModelPartTransform.current(bone.part());
        }
        return BedrockTransformConvention.deformation(
                bone.pivot(), new Vector3f(), new Vector3f(bone.rotation()), new Vector3f(1.0F));
    }
}
