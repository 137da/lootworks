package com.example.lootworks.lootprobe;


import com.example.lootworks.Config;
import com.example.lootworks.LootWorks;

import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.RandomizableContainer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.vault.VaultBlockEntity;
import net.minecraft.world.level.block.entity.vault.VaultConfig;
import net.minecraft.world.level.storage.loot.BuiltInLootTables;
import net.minecraft.world.phys.Vec3;

/**
 * 万能钥匙？：名为钥匙，实则拆箱。对「未开过」的奖励箱使用 → 箱子碎掉、钥匙断掉、宝藏核心停顿一拍后弹出。
 * <p>
 * 用 onItemUseFirst 实现：它在方块自身的右键逻辑（开箱）之前执行，返回非 PASS 即可阻止开箱，
 * 因此不会触发战利品生成。
 * 原版与 Lootr 奖励容器都拆除方块，Lootr 仍检查使用者是否开过及服务器是否允许拆除。
 * 试炼宝库同样拆除方块：使用者没领过才能拆，配置 skeletonKeyBreaksVaults 可以关掉。
 */
public class SkeletonKeyItem extends Item {
    private static final float BREAK_SOUND_VOLUME = 0.6F; // 撞门声原版很响，压低一些
    private static final int POOF_COUNT = 8;              // 烟雾粒子数量

    public SkeletonKeyItem(Properties properties) {
        super(properties);
    }

    @Override
    public InteractionResult onItemUseFirst(ItemStack stack, UseOnContext context) {
        Level level = context.getLevel();
        BlockPos pos = context.getClickedPos();
        Player player = context.getPlayer();
        BlockEntity blockEntity = level.getBlockEntity(pos);
        if (player != null && blockEntity instanceof VaultBlockEntity vault) {
            // 宝库：客户端同样只负责不插钥匙，判断交给服务端
            if (!(level instanceof ServerLevel serverLevel) || !(player instanceof ServerPlayer serverPlayer)) {
                return InteractionResult.SUCCESS;
            }
            try {
                return unlockVault(stack, serverLevel, serverPlayer, vault, pos);
            } catch (RuntimeException error) {
                LootProbeErrors.report(player, "万能钥匙拆宝库", "玩家 " + player.getScoreboardName() + "，坐标 "
                        + pos.toShortString() + "，战利品表 " + vault.getConfig().lootTable(), error);
                return InteractionResult.FAIL;
            }
        }
        if (player == null || blockEntity == null || !LootContainers.isSupported(blockEntity)
                || !(blockEntity instanceof RandomizableContainer container)) {
            return InteractionResult.PASS; // 不在支持范围（箱子、陷阱箱、木桶、潜影盒）内，按原版处理
        }
        // 客户端不知道箱子有没有战利品表（不同步），统一交给服务端判断；这里只负责不在本地开箱
        if (!(level instanceof ServerLevel serverLevel) || !(player instanceof ServerPlayer serverPlayer)) {
            return InteractionResult.SUCCESS;
        }
        try {
            return unlock(stack, serverLevel, serverPlayer, blockEntity, container, pos);
        } catch (RuntimeException error) {
            LootProbeErrors.report(player, "万能钥匙拆箱", "玩家 " + player.getScoreboardName() + "，坐标 "
                    + pos.toShortString() + "，战利品表 " + container.getLootTable(), error);
            return InteractionResult.FAIL;
        }
    }

    /** 服务端：检查能否拆箱，拆掉后扣钥匙并安排核心出场 */
    private static InteractionResult unlock(ItemStack stack, ServerLevel serverLevel, ServerPlayer serverPlayer,
                                            BlockEntity blockEntity, RandomizableContainer container, BlockPos pos) {
        Player player = serverPlayer;
        var table = container.getLootTable(); // 拆之前记下，写日志用
        if (table == null) {
            return showEmpty(player);
        }

        boolean lootr = LootrCompat.lootTable(blockEntity) != null; // 拆之前判断，写日志用
        LootrCompat.BreakCheck check = LootrCompat.checkBreak(blockEntity, serverPlayer);
        if (check == LootrCompat.BreakCheck.ALREADY_OPENED) {
            return showEmpty(player);
        }
        if (check == LootrCompat.BreakCheck.DENIED || !breakChest(serverLevel, pos, container, player)) {
            return InteractionResult.FAIL;
        }
        LootWorks.LOGGER.info("万能钥匙拆箱：玩家 {} 坐标 {} 表 {}（{}）", player.getScoreboardName(),
                pos.toShortString(), table.location(), lootr ? "Lootr" : "原版");

        stack.consume(1, player); // 一次性：用完就断（创造模式不消耗）
        CoreReveal.schedule(serverLevel, pos, player);
        return InteractionResult.SUCCESS;
    }

    /** 服务端：检查能否拆宝库，拆掉后扣钥匙并安排核心出场。宝库没有存战利品，拆失败也不用还原什么 */
    private static InteractionResult unlockVault(ItemStack stack, ServerLevel serverLevel, ServerPlayer serverPlayer,
                                                 VaultBlockEntity vault, BlockPos pos) {
        Player player = serverPlayer;
        VaultConfig config = vault.getConfig();
        if (config.lootTable() == BuiltInLootTables.EMPTY || config.keyItem().isEmpty()) {
            return tell(player, "message.lootworks.chest_detector.no_loot"); // 原版也开不了的宝库
        }
        if (vault.getServerData().hasRewardedPlayer(serverPlayer)) {
            return tell(player, "message.lootworks.chest_detector.vault_rewarded");
        }
        if (!Config.skeletonKeyBreaksVaults()) {
            return tell(player, "message.lootworks.skeleton_key.vault_denied"); // 钥匙不消耗
        }
        var table = config.lootTable(); // 拆之前记下，写日志用
        if (!serverLevel.destroyBlock(pos, false, player)) return InteractionResult.FAIL;
        playBreakEffects(serverLevel, pos, player);
        LootWorks.LOGGER.info("万能钥匙拆宝库：玩家 {} 坐标 {} 表 {}", player.getScoreboardName(),
                pos.toShortString(), table.location());

        stack.consume(1, player);
        CoreReveal.schedule(serverLevel, pos, player);
        return InteractionResult.SUCCESS;
    }

    private static InteractionResult tell(Player player, String key) {
        player.displayClientMessage(Component.translatable(key), true);
        return InteractionResult.FAIL;
    }

    private static InteractionResult showEmpty(Player player) {
        player.displayClientMessage(Component.translatable("message.lootworks.skeleton_key.empty"), true);
        return InteractionResult.FAIL;
    }

    /** 作废战利品并拆掉方块，成功后播放音效与粒子。 */
    private static boolean breakChest(ServerLevel level, BlockPos pos, RandomizableContainer container, Player player) {
        // 先清掉战利品表，防止原版容器被移除时读取内容并展开战利品。
        var table = container.getLootTable();
        container.setLootTable(null);
        boolean destroyed; // 方块是否已被拆掉
        try {
            destroyed = level.destroyBlock(pos, false, player);
        } catch (RuntimeException error) {
            container.setLootTable(table); // 拆的过程中出错（其他模组的破坏事件等）：先还原战利品表，别让箱子白白变空
            throw error;
        }
        if (!destroyed) {
            container.setLootTable(table);
            return false;
        }
        playBreakEffects(level, pos, player);
        return true;
    }

    /** 拆除成功的音效与粒子：插钥匙、砸烂、钥匙断掉 */
    private static void playBreakEffects(ServerLevel level, BlockPos pos, Player player) {
        Vec3 center = Vec3.atCenterOf(pos);
        level.playSound(null, pos, SoundEvents.CHEST_LOCKED, SoundSource.BLOCKS, 1.0F, 1.0F);                       // 插钥匙的咔哒声
        level.playSound(null, pos, SoundEvents.ZOMBIE_BREAK_WOODEN_DOOR, SoundSource.BLOCKS, BREAK_SOUND_VOLUME, 1.0F); // 箱子被砸烂
        level.playSound(null, player.blockPosition(), SoundEvents.ITEM_BREAK, SoundSource.PLAYERS, 1.0F, 1.0F);      // 钥匙断了
        level.sendParticles(ParticleTypes.POOF, center.x, center.y, center.z, POOF_COUNT, 0.3, 0.3, 0.3, 0.02);
    }
}
