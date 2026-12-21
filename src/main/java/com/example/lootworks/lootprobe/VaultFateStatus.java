package com.example.lootworks.lootprobe;

import java.util.function.BooleanSupplier;

import javax.annotation.Nullable;

/**
 * 宝库改命的注入状态。mixin 插件在 VaultBlockEntity$Server 变换时登记检查方法，第一次查询时才执行。
 * <p>
 * 不能在变换时直接判断：MixinExtras 的 @WrapOperation 是延后注入，插件 postApply 时调用还没写进方法。
 * 这个类不能引用任何 Minecraft 类：它在宝库类正被变换时加载，引用别的游戏类可能造成循环加载。
 */
public final class VaultFateStatus {
    private VaultFateStatus() {}

    /** 插件登记的检查方法；为空表示 mixin 根本没应用到宝库类上 */
    @Nullable
    public static volatile BooleanSupplier check;
    private static volatile Boolean injected; // 检查结果缓存，null = 还没查过

    /** 宝库开奖的注入是否生效。调用前宝库类必须已经加载完（见 {@link VaultFate#ready()}） */
    static boolean injected() {
        Boolean result = injected;
        if (result == null) {
            BooleanSupplier supplier = check;
            result = supplier != null && supplier.getAsBoolean();
            injected = result;
            check = null; // 查完不再持有类节点
        }
        return result;
    }
}
