package com.example.lootworks.mixin;

import java.util.List;
import java.util.Set;

import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

import com.example.lootworks.lootprobe.VaultFateStatus;

import net.neoforged.fml.loading.LoadingModList;

/**
 * 按可选模组是否存在决定是否应用 mixin：{@code mixin.lootr} 包下的只在装了 Lootr 时应用，
 * 否则目标类不存在会让游戏启动失败。这里不能引用任何 Lootr 的类。
 */
public final class LootWorksMixinPlugin implements IMixinConfigPlugin {
    private static final Logger LOGGER = LoggerFactory.getLogger("lootworks");
    private static final String LOOTR_PACKAGE = "com.example.lootworks.mixin.lootr."; // Lootr 专用 mixin 所在包

    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        if (mixinClassName.startsWith(LOOTR_PACKAGE)) {
            return LoadingModList.get().getModFileById("lootr") != null;
        }
        return true;
    }

    @Override
    public void onLoad(String mixinPackage) {}

    @Override
    public String getRefMapperConfig() {
        return null;
    }

    @Override
    public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {}

    @Override
    public List<String> getMixins() {
        return null;
    }

    @Override
    public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {}

    @Override
    public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
        if (mixinClassName.endsWith(".VaultServerMixin")) {
            // @WrapOperation 是延后注入，这时还没写进方法；先记下类节点，等类加载完（注入全部完成）再查
            VaultFateStatus.check = () -> {
                boolean injected = callsVaultFateHandler(targetClass);
                if (!injected) {
                    LOGGER.warn("[LootWorks] 宝库开奖注入未生效（可能被其他模组占用），宝库改命已停用；检测与撬锁不受影响");
                }
                return injected;
            };
        }
    }

    /** require = 0 时注入失败不会报错，这里直接查开奖方法里有没有调到我们的处理方法 */
    private static boolean callsVaultFateHandler(ClassNode targetClass) {
        for (MethodNode method : targetClass.methods) {
            if (!method.name.equals("resolveItemsToEject")) continue;
            for (AbstractInsnNode insn : method.instructions) {
                if (insn instanceof MethodInsnNode call && call.name.contains("lootworks$vaultFate")) return true;
            }
        }
        return false;
    }
}
