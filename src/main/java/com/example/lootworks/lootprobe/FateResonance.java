package com.example.lootworks.lootprobe;

import java.util.function.Consumer;

import com.example.lootworks.LootWorks;

import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.EffectRenderingInventoryScreen;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.Container;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectCategory;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.client.extensions.common.IClientMobEffectExtensions;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;

/** 携带晶胚时推进命运共鸣，成功三次后在原格子充成命定水晶。 */
public final class FateResonance {
    private static final int INVENTORY_CHECK_TICKS = 20; // 每秒同步背包与状态图标
    private static final int ROLL_INTERVAL_TICKS = 5 * INVENTORY_CHECK_TICKS; // 每五秒掷一次骰子
    private static final int OPENING_BOOST_TICKS = 10 * 60 * INVENTORY_CHECK_TICKS; // 开箱加成持续十分钟
    private static final int NORMAL_ROLL_SIDES = 120; // 携带时平均十分钟推进一阶
    private static final int BOOSTED_ROLL_SIDES = 80; // 开箱窗口内平均六分四十秒推进一阶
    private static final int REQUIRED_SUCCESSES = 3; // 充满需要的成功次数
    private static final int RING_PARTICLES = 24; // 推进时粒子圈的粒子数
    private static final double RING_RADIUS = 0.6; // 粒子圈起始半径（格）
    private static final double RING_SPEED = 0.12; // 粒子向外扩散的速度
    private static final String PROGRESS_KEY = "lootworks:fate_resonance_progress"; // 存在晶胚上的成功次数
    private static final String BOOST_UNTIL_KEY = "lootworks:fate_resonance_boost_until"; // 玩家加成结束的游戏时间

    private static final DeferredRegister<MobEffect> EFFECTS = DeferredRegister.create(ForgeRegistries.MOB_EFFECTS, LootWorks.MOD_ID);
    public static final RegistryObject<MobEffect> EFFECT = EFFECTS.register("fate_resonance",
            () -> new MobEffect(MobEffectCategory.NEUTRAL, 0x852E16) {
                @Override
                public void initializeClient(Consumer<IClientMobEffectExtensions> consumer) {
                    consumer.accept(new IClientMobEffectExtensions() {
                        @Override
                        public boolean renderInventoryIcon(MobEffectInstance instance, EffectRenderingInventoryScreen<?> screen,
                                                           GuiGraphics graphics, int x, int y, int blitOffset) {
                            graphics.renderFakeItem(LootProbeItems.UNCHARGED_DESTINED_CRYSTAL.get().getDefaultInstance(), x, y + 7);
                            return true;
                        }

                        @Override
                        public boolean renderGuiIcon(MobEffectInstance instance, Gui gui, GuiGraphics graphics,
                                                     int x, int y, float z, float alpha) {
                            graphics.renderFakeItem(LootProbeItems.UNCHARGED_DESTINED_CRYSTAL.get().getDefaultInstance(), x + 4, y + 4);
                            return true;
                        }
                    });
                }
            }); // 只展示共鸣等级

    private FateResonance() {}

    public static void register(IEventBus modEventBus) {
        EFFECTS.register(modEventBus);
    }

    public static void onPlayerTick(TickEvent.PlayerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || !(event.player instanceof ServerPlayer player)
                || player.tickCount % INVENTORY_CHECK_TICKS != 0) return;
        MobEffect effect = EFFECT.get();
        if (player.isSpectator() || !player.isAlive()) {
            player.removeEffect(effect);
            return;
        }

        int activeSlot = activeSlot(player.getInventory());
        if (activeSlot < 0) {
            player.removeEffect(effect);
            return;
        }
        int progress = stage(player.getInventory().getItem(activeSlot)); // 当前晶胚已经掷中的次数

        if (player.tickCount % ROLL_INTERVAL_TICKS == 0 && rollSucceeds(player)) {
            progress = advance(player, activeSlot);
            if (progress < 0) return; // 已充满，状态已移除
        }
        updateEffect(player, progress);
    }

    /** 一次只推进一个晶胚，优先继续充进度最高的那个；背包与副手都算，没有返回 -1 */
    private static int activeSlot(Inventory inventory) {
        int activeSlot = -1;
        int progress = -1;
        for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
            ItemStack stack = inventory.getItem(slot);
            if (!stack.is(LootProbeItems.UNCHARGED_DESTINED_CRYSTAL.get())) continue;
            int charge = stage(stack);
            if (charge > progress) {
                activeSlot = slot;
                progress = charge;
            }
        }
        return activeSlot;
    }

    /** 推进一阶并播放反馈；返回新的阶数，充满变成命定水晶时返回 -1 */
    private static int advance(ServerPlayer player, int activeSlot) {
        Inventory inventory = player.getInventory();
        int progress = stage(inventory.getItem(activeSlot)) + 1;
        if (progress == REQUIRED_SUCCESSES) {
            inventory.setItem(activeSlot, withState(inventory.getItem(activeSlot), LootProbeItems.DESTINED_CRYSTAL.get()));
            player.removeEffect(EFFECT.get());
            player.playNotifySound(SoundEvents.AMETHYST_BLOCK_RESONATE, SoundSource.PLAYERS, 1.0F, 1.2F);
            return -1;
        }
        inventory.getItem(activeSlot).getOrCreateTag().putInt(PROGRESS_KEY, progress); // 将新阶段和晶胚一起保存在存档中
        inventory.setChanged();
        // 单独的 CHIME 太轻、容易混进环境声，叠一层 RESONATE 作主音，音调随阶数升高
        player.playNotifySound(SoundEvents.AMETHYST_BLOCK_RESONATE, SoundSource.PLAYERS, 1.0F, 0.8F + progress * 0.1F);
        player.playNotifySound(SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.PLAYERS, 0.8F, 1.0F + progress * 0.15F);
        playRing(player);
        return progress;
    }

    /** 状态图标等级与晶胚阶数不一致时刷新 */
    private static void updateEffect(ServerPlayer player, int progress) {
        MobEffect effect = EFFECT.get();
        MobEffectInstance currentEffect = player.getEffect(effect); // 已同步的状态等级
        if (currentEffect == null || currentEffect.getAmplifier() != progress) {
            player.removeEffect(effect);
            player.addEffect(new MobEffectInstance(effect, MobEffectInstance.INFINITE_DURATION, progress, true, false, true));
        }
    }

    /** 调试命令 /lootworks resonance：立刻让身上的晶胚推进一阶（仅开发环境注册，测试声音和粒子用） */
    public static void registerCommand(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal(LootWorks.MOD_ID)
                .requires(source -> source.hasPermission(2))
                .then(Commands.literal("resonance").executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    int slot = activeSlot(player.getInventory());
                    if (slot < 0) {
                        ctx.getSource().sendFailure(Component.literal("身上没有未充能的命定水晶"));
                        return 0;
                    }
                    int progress = advance(player, slot);
                    if (progress >= 0) updateEffect(player, progress);
                    ctx.getSource().sendSuccess(() -> Component.literal(progress < 0
                            ? "[resonance] 已充满，变成命定水晶" : "[resonance] 推进到 " + progress + " 阶"), false);
                    return 1;
                })));
    }

    /** 共鸣推进时在玩家腰间向外扩散一圈粒子；走 sendParticles 广播，附近的玩家也能看到 */
    private static void playRing(ServerPlayer player) {
        ServerLevel level = player.serverLevel();
        double y = player.getY() + player.getBbHeight() * 0.5; // 腰部高度
        for (int i = 0; i < RING_PARTICLES; i++) {
            double angle = Math.PI * 2 * i / RING_PARTICLES;
            double dx = Math.cos(angle); // 向外扩散的方向
            double dz = Math.sin(angle);
            // count = 0 时 dx/dz 作为速度方向，speed 为速度倍率
            level.sendParticles(ParticleTypes.END_ROD, player.getX() + dx * RING_RADIUS, y, player.getZ() + dz * RING_RADIUS,
                    0, dx, 0.0, dz, RING_SPEED);
        }
    }

    /** 晶胚成功推进的次数，供共鸣状态和悬停提示共用。 */
    public static int stage(ItemStack stack) {
        int progress = stack.hasTag() ? stack.getTag().getInt(PROGRESS_KEY) : 0;
        return Mth.clamp(progress, 0, REQUIRED_SUCCESSES - 1);
    }

    static ItemStack discharge(ItemStack stack) {
        return withState(stack, LootProbeItems.UNCHARGED_DESTINED_CRYSTAL.get());
    }

    private static ItemStack withState(ItemStack original, Item item) {
        // 切换充能态时以新物品的默认属性为准，仅保留玩家取的名字。
        ItemStack result = item.getDefaultInstance();
        if (original.hasCustomHoverName()) result.setHoverName(original.getHoverName());
        return result;
    }

    private static boolean rollSucceeds(ServerPlayer player) {
        long now = player.serverLevel().getServer().overworld().getGameTime(); // 统一时间基准，跨维度也能正常过期
        boolean boosted = now < player.getPersistentData().getLong(BOOST_UNTIL_KEY);
        return player.getRandom().nextInt(boosted ? BOOSTED_ROLL_SIDES : NORMAL_ROLL_SIDES) == 0;
    }

    /** 原版直接往方块容器填箱，Lootr 则把每位玩家的战利品填进独立容器。 */
    public static void onLootGenerated(Container container, LootParams params) {
        if (LootSimulator.isSimulating()
                || !(params.getOptionalParameter(LootContextParams.THIS_ENTITY) instanceof ServerPlayer player)) return;

        Vec3 origin = params.getOptionalParameter(LootContextParams.ORIGIN); // 奖励箱的世界坐标
        BlockEntity chest = origin == null ? null : player.serverLevel().getBlockEntity(BlockPos.containing(origin));
        if (chest == null || !LootContainers.isSupported(chest)
                || (chest != container && LootrCompat.inspect(chest, player) == null)) return;

        long now = player.serverLevel().getServer().overworld().getGameTime();
        player.getPersistentData().putLong(BOOST_UNTIL_KEY, now + OPENING_BOOST_TICKS);
        FateHighlights.reveal(chest, container, player);
    }
}
