package net.alex.guzhenrenworld.feature;

import java.io.File;
import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.LongStream;
import net.alex.guzhenrenworld.GuWorld;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.SectionPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.saveddata.SavedData;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.level.LevelEvent;
import org.jetbrains.annotations.NotNull;

/**
 * 元泉的格子账：每个维度按 {@value #CELL_CHUNKS}×{@value #CELL_CHUNKS} 区块分格，一格至多出一处泉群（Alex 定）。
 * <ul>
 *   <li>为什么要账：落点通过率随地形差很大（普查：开阔平地 50–75%，密林近 0），只调抽签频率做不到各地形
 *       密度接近；改成每格多试（{@link SpiritSpring} 的抽签频率）、出过泉的格子不再出，通过率 3% 以上的地形约 98% 的格子出泉。</li>
 *   <li>账记「格子 → 出泉的那个区块」，随维度存档（{@value #NAME}），在维度加载事件里（服务端线程）读出并记进
 *       {@link #LOADED}；地物在生成线程里只查 {@link #isTaken}、记 {@link #take}（并发表，{@code take} 原子，同格两个区块
 *       同时找到落点时只有一个放）。</li>
 *   <li>出泉的区块自己可以再占一次：账每次自动存档都落盘，而放过地物还没成完整区块的那一圈只在卸载或正常关服时落盘；
 *       崩溃或强杀后那个区块重新生成（装饰种子不变），只认格子不认区块的话这一格就永远没泉、邻区块里还留着半个石盆。
 *       重放不保证落回原处：泉眼中心落在已存盘邻区块里的那口，旧泉水让该列判成湿地，会改放到附近。</li>
 *   <li>记账只立一个待存标记（{@link #take}），存档时先清标记再标脏（{@link #save(File, HolderLookup.Provider)}）：
 *       生成线程直接标脏会被存档线程写完后的清脏盖掉，那一格就不落盘。</li>
 *   <li>⚠ 哪个区块先生成、泉就落在哪，所以同一种子下泉位随探索顺序变；没走加载事件的维度（测试里现建的）只记在内存。</li>
 * </ul>
 */

@EventBusSubscriber(modid = GuWorld.MOD_ID)
public final class SpringCells extends SavedData {

    static final int CELL_CHUNKS = 32;
    private static final String NAME = "guworld_spring_cells";
    private static final String TAKEN = "taken";
    private static final Map<ServerLevel, SpringCells> LOADED = Collections.synchronizedMap(new WeakHashMap<>());

    private final Map<Long, Long> taken = new ConcurrentHashMap<>();
    private final AtomicBoolean unsaved = new AtomicBoolean();

    SpringCells() {}

    @SubscribeEvent
    public static void onLevelLoad(LevelEvent.Load event) {
        if (!(event.getLevel() instanceof ServerLevel level)) return;
        LOADED.put(level, level.getDataStorage().computeIfAbsent(
                new Factory<>(SpringCells::new, (tag, registries) -> load(tag)), NAME));
    }

    public static SpringCells of(ServerLevel level) {
        return LOADED.computeIfAbsent(level, key -> new SpringCells());
    }

    public static long getCell(BlockPos pos) {
        return ChunkPos.asLong(Math.floorDiv(SectionPos.blockToSectionCoord(pos.getX()), CELL_CHUNKS),
                Math.floorDiv(SectionPos.blockToSectionCoord(pos.getZ()), CELL_CHUNKS));
    }

    public static long getChunk(BlockPos pos) {
        return ChunkPos.asLong(pos);
    }

    public boolean isTaken(long cell, long chunk) {
        Long owner = taken.get(cell);
        return owner != null && owner != chunk;
    }

    public boolean take(long cell, long chunk) {
        Long owner = taken.putIfAbsent(cell, chunk);
        if (owner == null) unsaved.set(true);
        return owner == null || owner == chunk;
    }

    private static SpringCells load(CompoundTag tag) {
        SpringCells cells = new SpringCells();
        long[] pairs = tag.getLongArray(TAKEN);
        for (int i = 0; i + 1 < pairs.length; i += 2) cells.taken.put(pairs[i], pairs[i + 1]);
        return cells;
    }

    @Override
    public void save(@NotNull File file, HolderLookup.@NotNull Provider registries) {
        if (unsaved.getAndSet(false)) setDirty();
        super.save(file, registries);
    }

    @Override
    public @NotNull CompoundTag save(@NotNull CompoundTag tag, HolderLookup.@NotNull Provider registries) {
        tag.putLongArray(TAKEN, taken.entrySet().stream().sorted(Map.Entry.comparingByKey())
                .flatMapToLong(entry -> LongStream.of(entry.getKey(), entry.getValue())).toArray());
        return tag;
    }
}
