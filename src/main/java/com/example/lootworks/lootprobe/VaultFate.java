package com.example.lootworks.lootprobe;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

import javax.annotation.Nullable;

import com.example.lootworks.LootWorks;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.core.UUIDUtil;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.vault.VaultBlockEntity;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.attachment.AttachmentType;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.neoforged.neoforge.registries.NeoForgeRegistries;

/**
 * 宝库改命记录：挂在试炼宝库方块实体上的数据附件，记录「玩家 → 命运种子 + 改命时的幸运值」。
 * <p>
 * 宝库不存种子，插钥匙时才用世界随机数抽奖。改命时先把种子记在这里，开奖时由 mixin 取出，
 * 用记下的幸运值按种子出货，用完就删（玩家被挤出原版 128 人名单后重开，不会再套用旧结果）。
 * 记幸运值是为了开奖不用重新搜种子，玩家中途喝幸运药水也不会让改命白费。
 *
 * @param entries 玩家 UUID → 改命结果
 */
public record VaultFate(Map<UUID, Fated> entries) {
    /**
     * @param seed 命运种子；{@link FateRecord#UNCHANGED_SEED} 表示补抽未命中，开奖时照常抽
     * @param luck 改命时玩家的幸运值，开奖时按它重建战利品参数
     */
    public record Fated(long seed, float luck) {
        static final Codec<Fated> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                Codec.LONG.fieldOf("seed").forGetter(Fated::seed),
                Codec.FLOAT.fieldOf("luck").forGetter(Fated::luck)
        ).apply(instance, Fated::new));
    }

    public static final VaultFate EMPTY = new VaultFate(Map.of());

    private static final Codec<VaultFate> CODEC = Codec.unboundedMap(UUIDUtil.STRING_CODEC, Fated.CODEC)
            .xmap(VaultFate::new, VaultFate::entries);

    private static final DeferredRegister<AttachmentType<?>> ATTACHMENTS =
            DeferredRegister.create(NeoForgeRegistries.ATTACHMENT_TYPES, LootWorks.MODID);

    /** 附件类型 lootworks:vault_fate；空记录不写进存档 */
    private static final Supplier<AttachmentType<VaultFate>> TYPE = ATTACHMENTS.register("vault_fate",
            () -> AttachmentType.builder(() -> EMPTY).serialize(CODEC, record -> !record.entries().isEmpty()).build());

    public VaultFate {
        entries = Map.copyOf(entries);
    }

    public static void register(IEventBus modEventBus) {
        ATTACHMENTS.register(modEventBus);
    }

    /**
     * 宝库改命能否使用：开奖的注入成功才行。
     * 先确保 VaultBlockEntity$Server 已加载（mixin 在加载时应用，包括延后注入），再检查注入结果。
     */
    public static boolean ready() {
        VaultBlockEntity.Server.class.getName();
        return VaultFateStatus.injected();
    }

    /** 这位玩家在这个宝库上有没有待用的改命记录 */
    public static boolean has(BlockEntity vault, UUID player) {
        return vault.getData(TYPE).entries().containsKey(player);
    }

    /** 记下改命结果 */
    static void put(BlockEntity vault, UUID player, long seed, float luck) {
        Map<UUID, Fated> updated = new HashMap<>(vault.getData(TYPE).entries());
        updated.put(player, new Fated(seed, luck));
        vault.setData(TYPE, new VaultFate(updated));
        vault.setChanged();
    }

    /** 取出并删除这位玩家的记录；没有时返回 null */
    @Nullable
    public static Fated take(BlockEntity vault, UUID player) {
        Map<UUID, Fated> updated = new HashMap<>(vault.getData(TYPE).entries());
        Fated fated = updated.remove(player);
        if (fated == null) return null;
        vault.setData(TYPE, new VaultFate(updated));
        vault.setChanged();
        return fated;
    }
}
