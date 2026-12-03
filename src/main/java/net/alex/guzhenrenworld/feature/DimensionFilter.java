package net.alex.guzhenrenworld.feature;

import com.mojang.serialization.MapCodec;
import java.util.List;
import net.alex.guzhenrenworld.GuWorld;
import net.alex.guzhenrenworld.terrain.Region;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.levelgen.placement.PlacementContext;
import net.minecraft.world.level.levelgen.placement.PlacementFilter;
import net.minecraft.world.level.levelgen.placement.PlacementModifierType;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;
import org.jetbrains.annotations.NotNull;

/**
 * 按维度放行的放置修饰器（{@code guworld:in_dimension}）：自然生成物只在名单内的维度里放。
 * <ul>
 *   <li>群系修改器按群系不按维度生效，而狐仙福地的群系与中州共用（平原、森林等原版群系），只靠群系标签分不开两个维度；
 *       元泉（五域有、福地无）与野生蓝度草（中州与福地有、四域无）靠它分。</li>
 *   <li>只管自然生成：名单外的维度（含别的模组维度）不放；{@code /place feature} 放的是配置地物，不经放置修饰器，
 *       哪个维度都能放。</li>
 * </ul>
 */

@EventBusSubscriber(modid = GuWorld.MOD_ID)
public final class DimensionFilter extends PlacementFilter {

    private static final MapCodec<DimensionFilter> CODEC = ResourceKey.codec(Registries.DIMENSION).listOf()
            .fieldOf("dimensions").xmap(DimensionFilter::new, filter -> filter.dimensions);
    private static final PlacementModifierType<DimensionFilter> TYPE = () -> CODEC;

    private final List<ResourceKey<Level>> dimensions;

    private DimensionFilter(List<ResourceKey<Level>> dimensions) {
        this.dimensions = List.copyOf(dimensions);
    }

    public static DimensionFilter of(List<Region> regions) {
        return new DimensionFilter(regions.stream().map(Region::level).toList());
    }

    @SubscribeEvent
    public static void onRegister(RegisterEvent event) {
        event.register(Registries.PLACEMENT_MODIFIER_TYPE, GuWorld.id("in_dimension"), () -> TYPE);
    }

    public boolean allows(ResourceKey<Level> dimension) {
        return dimensions.contains(dimension);
    }

    @Override
    protected boolean shouldPlace(@NotNull PlacementContext context, @NotNull RandomSource random,
            @NotNull BlockPos pos) {
        return allows(context.getLevel().getLevel().dimension());
    }

    @Override
    public @NotNull PlacementModifierType<?> type() {
        return TYPE;
    }
}
