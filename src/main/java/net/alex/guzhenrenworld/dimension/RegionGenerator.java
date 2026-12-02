package net.alex.guzhenrenworld.dimension;

import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.CompletableFuture;
import net.alex.guzhenrenworld.GuWorld;
import net.alex.guzhenrenworld.dimension.blissfulland.BlissfulLandSite;
import net.minecraft.Util;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.NoiseColumn;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.chunk.ChunkGeneratorStructureState;
import net.minecraft.world.level.levelgen.GenerationStep;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.blending.Blender;
import net.minecraft.world.level.levelgen.structure.StructureSet;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * 四域与福地共用的区块生成器（{@code guworld:region}）：原版噪声生成，外加可选疆域与结构集白名单，取值由
 * {@code terrain.Regions} 经数据生成写进各维度 JSON。
 * <ul>
 *   <li>结构集白名单（{@link #structureSets}）：只有名单里的结构集参与放置，四域为空（不出原版与别的模组结构，所以四域群系
 *       进 {@code #minecraft:is_overworld} 等标签也无妨），福地只有荡魂山。</li>
 *   <li>疆域（{@link #halfSizeChunks} 大于 0）：以原点为中心、边长 2 × {@link #halfSizeChunks} 个区块的正方形内照常生成，
 *       界外区块跳过噪声填充、表层、雕刻、装饰和初始生物，高度查询直接答虚空（{@link #getBaseHeight}），不花生成时间，
 *       也不会有含水层在虚空里按海平面灌水。疆域边线落在区块边界上，按区块判定就精确到格。</li>
 *   <li>装饰阶段能写相邻区块：紧挨界外的界内区块经 {@link BoundedLevel} 装饰，界外读作默认方块、写入丢弃；断面封成断崖
 *       （Alex 定，{@link #sealEdges}）：噪声填充后与每步雕刻后（雕刻器会把边列写成水或深处岩浆）各封一次，朝界外那一排
 *       边缘列里的流体换成默认方块，没有流体挨着虚空。</li>
 *   <li>荡魂山落位（{@link #getSite}）：每个 {@link RandomState}（一个维度一份）记一次 {@link BlissfulLandSite#pick} 的
 *       结果，多线程首次同时取时只算一次、其余等它；有疆域的维度在 {@link #createState} 里先把该 {@link RandomState}
 *       登记给本生成器（{@link #of}，结构放置器 {@code guworld:gentle_site} 只拿得到结构状态，经它找回生成器），再在原版
 *       共用后台线程池开算。两张表都按 {@link RandomState} 弱引用，换存档后随维度回收。</li>
 *   <li>⚠ 生成器类型 ID 写进维度 JSON 与存档的维度设置；改名后旧档读不回来（不兼容旧档，Alex 定）。</li>
 * </ul>
 */

@EventBusSubscriber(modid = GuWorld.MOD_ID)
public final class RegionGenerator extends NoiseBasedChunkGenerator {

    public static final ResourceLocation ID = GuWorld.id("region");
    private static final int CHUNK_LIMIT = 1_875_000;
    public static final MapCodec<RegionGenerator> CODEC = RecordCodecBuilder.mapCodec(instance -> instance.group(
            BiomeSource.CODEC.fieldOf("biome_source").forGetter(ChunkGenerator::getBiomeSource),
            NoiseGeneratorSettings.CODEC.fieldOf("settings").forGetter(NoiseBasedChunkGenerator::generatorSettings),
            Codec.intRange(0, CHUNK_LIMIT).optionalFieldOf("half_size_chunks", 0)
                    .forGetter(RegionGenerator::getHalfSize),
            ResourceLocation.CODEC.listOf().optionalFieldOf("structure_sets", List.of())
                    .forGetter(generator -> generator.structureSets)
    ).apply(instance, RegionGenerator::new));

    private static final Map<RandomState, RegionGenerator> GENERATORS =
            Collections.synchronizedMap(new WeakHashMap<>());
    private final int halfSizeChunks;
    private final List<ResourceLocation> structureSets;
    private final Map<RandomState, SiteSlot> sites = Collections.synchronizedMap(new WeakHashMap<>());

    public RegionGenerator(BiomeSource biomeSource, Holder<NoiseGeneratorSettings> settings, int halfSizeChunks,
            List<ResourceLocation> structureSets) {
        super(biomeSource, settings);
        this.halfSizeChunks = halfSizeChunks;
        this.structureSets = List.copyOf(structureSets);
    }

    @SubscribeEvent
    public static void onRegister(RegisterEvent event) {
        event.register(Registries.CHUNK_GENERATOR, ID, () -> CODEC);
    }

    public int getHalfSize() { return halfSizeChunks; }

    public boolean isOutside(ChunkPos chunk) { return isOutside(chunk.x, chunk.z); }

    public boolean isOutside(int chunkX, int chunkZ) {
        return halfSizeChunks > 0 && (chunkX < -halfSizeChunks || chunkX >= halfSizeChunks
                || chunkZ < -halfSizeChunks || chunkZ >= halfSizeChunks);
    }

    public boolean touchesOutside(ChunkPos chunk) {
        return isOutside(chunk.x - 1, chunk.z - 1) || isOutside(chunk.x + 1, chunk.z + 1);
    }

    public boolean isInside(BlockPos pos) {
        return !isOutside(SectionPos.blockToSectionCoord(pos.getX()), SectionPos.blockToSectionCoord(pos.getZ()));
    }

    public boolean facesOutside(BlockPos pos) {
        return isInside(pos) && !(isInside(pos.east()) && isInside(pos.west()) && isInside(pos.north())
                && isInside(pos.south()));
    }

    @Override
    protected @NotNull MapCodec<? extends ChunkGenerator> codec() { return CODEC; }

    public static @Nullable RegionGenerator of(RandomState random) { return GENERATORS.get(random); }

    @Override
    @SuppressWarnings("resource")
    public @NotNull ChunkGeneratorStructureState createState(@NotNull HolderLookup<StructureSet> lookup,
            @NotNull RandomState random, long seed) {
        if (halfSizeChunks > 0) {
            GENERATORS.put(random, this);
            Util.backgroundExecutor().execute(() -> getSite(random));
        }
        return ChunkGeneratorStructureState.createForFlat(random, seed, getBiomeSource(), lookup.listElements()
                .filter(set -> structureSets.contains(set.key().location())).map(set -> (Holder<StructureSet>) set));
    }

    public BlissfulLandSite getSite(RandomState random) {
        return sites.computeIfAbsent(random, key -> new SiteSlot()).get(generatorSettings().value(), random,
                getBiomeSource());
    }

    @Override
    public @NotNull CompletableFuture<ChunkAccess> fillFromNoise(@NotNull Blender blender,
            @NotNull RandomState randomState, @NotNull StructureManager structureManager, @NotNull ChunkAccess chunk) {
        if (isOutside(chunk.getPos())) return CompletableFuture.completedFuture(chunk);

        CompletableFuture<ChunkAccess> filled = super.fillFromNoise(blender, randomState, structureManager, chunk);
        return touchesOutside(chunk.getPos()) ? filled.thenApply(this::sealEdges) : filled;
    }

    @Override
    public int getBaseHeight(int x, int z, Heightmap.@NotNull Types type, @NotNull LevelHeightAccessor level,
            @NotNull RandomState random) {
        if (isOutside(SectionPos.blockToSectionCoord(x), SectionPos.blockToSectionCoord(z))) {
            return level.getMinBuildHeight();
        }
        return super.getBaseHeight(x, z, type, level, random);
    }

    @Override
    public @NotNull NoiseColumn getBaseColumn(int x, int z, @NotNull LevelHeightAccessor level,
            @NotNull RandomState random) {
        if (!isOutside(SectionPos.blockToSectionCoord(x), SectionPos.blockToSectionCoord(z))) {
            return super.getBaseColumn(x, z, level, random);
        }
        BlockState[] air = new BlockState[level.getHeight()];
        Arrays.fill(air, Blocks.AIR.defaultBlockState());
        return new NoiseColumn(level.getMinBuildHeight(), air);
    }

    public ChunkAccess sealEdges(ChunkAccess chunk) {
        ChunkPos position = chunk.getPos();
        BlockState solid = generatorSettings().value().defaultBlock();
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        for (int z = position.getMinBlockZ(); z <= position.getMaxBlockZ(); z++) {
            for (int x = position.getMinBlockX(); x <= position.getMaxBlockX(); x++) {
                if (!facesOutside(cursor.set(x, 0, z))) continue;

                for (int y = chunk.getMinBuildHeight(); y < chunk.getMaxBuildHeight(); y++) {
                    if (!chunk.getBlockState(cursor.setY(y)).getFluidState().isEmpty()) {
                        chunk.setBlockState(cursor, solid, false);
                    }
                }
            }
        }
        return chunk;
    }

    @Override
    public void buildSurface(@NotNull WorldGenRegion level, @NotNull StructureManager structureManager,
            @NotNull RandomState random, @NotNull ChunkAccess chunk) {
        if (!isOutside(chunk.getPos())) super.buildSurface(level, structureManager, random, chunk);
    }

    @Override
    public void applyCarvers(@NotNull WorldGenRegion level, long seed, @NotNull RandomState random,
            @NotNull BiomeManager biomeManager, @NotNull StructureManager structureManager,
            @NotNull ChunkAccess chunk, GenerationStep.@NotNull Carving step) {
        if (isOutside(chunk.getPos())) return;

        super.applyCarvers(level, seed, random, biomeManager, structureManager, chunk, step);
        if (touchesOutside(chunk.getPos())) sealEdges(chunk);
    }

    @Override
    public void applyBiomeDecoration(@NotNull WorldGenLevel level, @NotNull ChunkAccess chunk,
            @NotNull StructureManager structureManager) {
        ChunkPos position = chunk.getPos();
        if (isOutside(position)) return;

        super.applyBiomeDecoration(touchesOutside(position) ? BoundedLevel.wrap(level, this::isInside,
                this::facesOutside, generatorSettings().value().defaultBlock()) : level, chunk, structureManager);
    }

    @Override
    public void spawnOriginalMobs(@NotNull WorldGenRegion level) {
        if (!isOutside(level.getCenter())) super.spawnOriginalMobs(level);
    }

    private static final class SiteSlot {

        private volatile BlissfulLandSite site;

        private BlissfulLandSite get(NoiseGeneratorSettings settings, RandomState random, BiomeSource biomes) {
            BlissfulLandSite known = site;
            if (known != null) return known;
            synchronized (this) {
                if (site == null) site = BlissfulLandSite.pick(settings, random, biomes);
                return site;
            }
        }
    }
}
