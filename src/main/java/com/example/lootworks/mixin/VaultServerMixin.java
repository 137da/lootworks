package com.example.lootworks.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.example.lootworks.lootprobe.FateRecord;
import com.example.lootworks.lootprobe.LootSimulator;
import com.example.lootworks.lootprobe.VaultFate;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.vault.VaultBlockEntity;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.LootTable;

/**
 * 宝库改命：插钥匙开奖时，玩家有改命记录就按记下的种子和幸运值出货，用完删除记录。
 * <p>
 * require = 0：被其他模组 @Overwrite / @Redirect 等占掉时不崩游戏；
 * 插件的 postApply 检查注入是否真的生效，失败时宝库改命按钮变灰（见 {@link VaultFate#ready()}）。
 * 方法名 lootworks$vaultFate 被插件用来识别注入，改名时两边一起改。
 */
@Mixin(VaultBlockEntity.Server.class)
public abstract class VaultServerMixin {
    @WrapOperation(method = "resolveItemsToEject",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/storage/loot/LootTable;getRandomItems(Lnet/minecraft/world/level/storage/loot/LootParams;)Lit/unimi/dsi/fastutil/objects/ObjectArrayList;"),
            require = 0)
    private static ObjectArrayList<ItemStack> lootworks$vaultFate(LootTable table, LootParams params,
                                                                 Operation<ObjectArrayList<ItemStack>> original,
                                                                 @Local(argsOnly = true) ServerLevel level,
                                                                 @Local(argsOnly = true) BlockPos pos,
                                                                 @Local(argsOnly = true) Player player) {
        VaultFate.Fated fated = level.getBlockEntity(pos) instanceof VaultBlockEntity vault
                ? VaultFate.take(vault, player.getUUID()) : null;
        if (fated == null || fated.seed() == FateRecord.UNCHANGED_SEED) {
            return original.call(table, params); // 没改过命，或补抽未命中：照常用世界随机数抽
        }
        return table.getRandomItems(LootSimulator.buildVaultParams(level, pos, player, fated.luck()), fated.seed());
    }
}
