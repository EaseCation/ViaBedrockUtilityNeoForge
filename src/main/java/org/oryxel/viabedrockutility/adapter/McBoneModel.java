package org.oryxel.viabedrockutility.adapter;

import net.easecation.bedrockmotion.model.IBoneModel;
import net.easecation.bedrockmotion.model.IBoneTarget;
import net.minecraft.client.model.Model;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelPart;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.oryxel.viabedrockutility.mixin.interfaces.IModelPart;

import java.util.*;

/**
 * Adapter: wraps any MC Model as IBoneModel.
 * Lazily builds a flat bone index from Model.getParts() traversal.
 */
public class McBoneModel implements IBoneModel {
    private final Model model;
    private final ModelPart[] modelParts;
    private Map<String, IBoneTarget> boneIndex;
    private List<IBoneTarget> allBones;
    private boolean nativeJoints;

    public McBoneModel(Model model) {
        this.model = model;
        // Model.allParts() is stable after model construction. Snapshot it once so every animation reset
        // uses a plain indexed loop without allocating an Iterator.
        this.modelParts = model.allParts().toArray(ModelPart[]::new);
    }

    /** The wrapped model. Used as a cache key when reusing a McBoneModel across frames. */
    public Model getModel() {
        return model;
    }

    @Override
    public Map<String, IBoneTarget> getBoneIndex() {
        if (boneIndex == null) {
            buildIndex();
        }
        return boneIndex;
    }

    @Override
    public Iterable<IBoneTarget> getAllBones() {
        if (allBones == null) {
            buildIndex();
        }
        return allBones;
    }

    public void nativeJoints(boolean enabled) {
        nativeJoints = enabled;
    }

    @Override
    public void resetAllBones() {
        for (int i = 0; i < this.modelParts.length; i++) {
            ((IModelPart) (Object) this.modelParts[i]).viaBedrockUtility$resetToDefaultPose();
        }
        // 只有挥手攻击等原版姿势会把躯干转角同时写进手臂。保留肩膀的位移，
        // 头和手臂不再额外继承一遍躯干旋转。后续覆盖动画仍能逐骨骼清除此标记。
        if (nativeJoints && model instanceof PlayerModel player && player.body.yRot != 0.0F) {
            ((IModelPart) (Object) player.head).viaBedrockUtility$setEntityRelativeRotation(true);
            ((IModelPart) (Object) player.leftArm).viaBedrockUtility$setEntityRelativeRotation(true);
            ((IModelPart) (Object) player.rightArm).viaBedrockUtility$setEntityRelativeRotation(true);
        }
    }

    /** Includes vanilla channels and inherited-frame metadata, not only Bedrock animation TRS. */
    @Override
    public Runnable capturePose() {
        PoseBuffer snapshot = new PoseBuffer(true);
        snapshot.capture();
        return snapshot;
    }

    public PoseBuffer newPoseBuffer() {
        return new PoseBuffer(false);
    }

    /**
     * 缓冲只归属单一模型。普通快照保存显隐，姿态降频仅复用变换，
     * 让旁观者、皮肤第二层和各个渲染通道的当帧显隐独立生效。
     */
    public final class PoseBuffer implements Runnable {
        private final float[] values = new float[modelParts.length * 18];
        private final boolean[] flags = new boolean[modelParts.length * 4];
        private final Matrix4f[] parents = new Matrix4f[modelParts.length * 2];
        private final boolean visibility;

        private PoseBuffer(boolean visibility) {
            this.visibility = visibility;
        }

        public void capture() {
            for (int i = 0; i < modelParts.length; i++) {
                ModelPart part = modelParts[i];
                IModelPart extra = (IModelPart) (Object) part;
                int n = i * 18;
                int f = i * 4;
                values[n] = part.x;
                values[n + 1] = part.y;
                values[n + 2] = part.z;
                values[n + 3] = part.xRot;
                values[n + 4] = part.yRot;
                values[n + 5] = part.zRot;
                values[n + 6] = part.xScale;
                values[n + 7] = part.yScale;
                values[n + 8] = part.zScale;
                store(n + 9, extra.viaBedrockUtility$getRotation());
                store(n + 12, extra.viaBedrockUtility$getOffset());
                store(n + 15, extra.viaBedrockUtility$getPivot());
                flags[f] = extra.viaBedrockUtility$isEntityRelativeRotation();
                flags[f + 1] = extra.viaBedrockUtility$isNeededOffset();
                if (visibility) {
                    flags[f + 2] = part.visible;
                    flags[f + 3] = part.skipDraw;
                }
                matrix(i * 2, extra.viaBedrockUtility$getParentPose());
                matrix(i * 2 + 1, extra.viaBedrockUtility$getAbsoluteParentPose());
            }
        }

        private void store(int offset, Vector3f value) {
            values[offset] = value.x;
            values[offset + 1] = value.y;
            values[offset + 2] = value.z;
        }

        private void matrix(int index, Matrix4f value) {
            if (value == null) {
                parents[index] = null;
            } else if (parents[index] == null) {
                parents[index] = new Matrix4f(value);
            } else {
                parents[index].set(value);
            }
        }

        @Override
        public void run() {
            for (int i = 0; i < modelParts.length; i++) {
                ModelPart part = modelParts[i];
                IModelPart extra = (IModelPart) (Object) part;
                int n = i * 18;
                int f = i * 4;
                part.x = values[n];
                part.y = values[n + 1];
                part.z = values[n + 2];
                part.xRot = values[n + 3];
                part.yRot = values[n + 4];
                part.zRot = values[n + 5];
                part.xScale = values[n + 6];
                part.yScale = values[n + 7];
                part.zScale = values[n + 8];
                extra.viaBedrockUtility$getRotation().set(values[n + 9], values[n + 10], values[n + 11]);
                extra.viaBedrockUtility$getOffset().set(values[n + 12], values[n + 13], values[n + 14]);
                extra.viaBedrockUtility$getPivot().set(values[n + 15], values[n + 16], values[n + 17]);
                extra.viaBedrockUtility$setEntityRelativeRotation(flags[f]);
                extra.viaBedrockUtility$setNeededOffset(flags[f + 1]);
                if (visibility) {
                    part.visible = flags[f + 2];
                    part.skipDraw = flags[f + 3];
                }
                extra.viaBedrockUtility$setParentPose(parents[i * 2]);
                extra.viaBedrockUtility$setAbsoluteParentPose(parents[i * 2 + 1]);
            }
        }
    }

    private void buildIndex() {
        boneIndex = new HashMap<>();
        allBones = new ArrayList<>(this.modelParts.length);
        for (int i = 0; i < this.modelParts.length; i++) {
            ModelPart part = this.modelParts[i];
            ModelPartBoneTarget bone = new ModelPartBoneTarget(part);
            allBones.add(bone);
            String name = bone.getName();
            if (name != null && !name.isEmpty()) {
                boneIndex.putIfAbsent(name.toLowerCase(Locale.ROOT), bone);
            }
        }
    }
}
