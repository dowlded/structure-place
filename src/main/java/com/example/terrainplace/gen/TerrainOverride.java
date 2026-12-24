package com.example.terrainplace.gen;

import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.NoiseColumn;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;

/** While run() is active on this thread, height queries read the real world. */
public final class TerrainOverride {
    private static final ThreadLocal<ServerLevel> LEVEL = new ThreadLocal<>();

    public static <T> T run(ServerLevel level, Supplier<T> action) {
        LEVEL.set(level);
        try {
            return action.get();
        } finally {
            LEVEL.remove();
        }
    }

    public static ServerLevel level() {
        return LEVEL.get();
    }

    public static int baseHeight(ServerLevel level, int x, int z) {
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        for (int y = level.getHeight(Heightmap.Types.WORLD_SURFACE, x, z); y >= level.getMinY(); --y) {
            BlockState state = level.getBlockState(cursor.set(x, y, z));
            if (!state.isAir() && state.blocksMotion()
                    && !state.is(BlockTags.LEAVES) && !state.is(BlockTags.LOGS)) {
                return y + 1;
            }
        }
        return level.getMinY() + 1;
    }

    public static NoiseColumn baseColumn(ServerLevel level, int x, int z) {
        BlockState[] column = new BlockState[level.getHeight()];
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        for (int i = 0; i < column.length; ++i) {
            column[i] = level.getBlockState(cursor.set(x, level.getMinY() + i, z));
        }
        return new NoiseColumn(level.getMinY(), column);
    }
}
