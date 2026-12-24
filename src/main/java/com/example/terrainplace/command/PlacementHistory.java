package com.example.terrainplace.command;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.structure.BoundingBox;

public final class PlacementHistory {
    private static final int MAX_HISTORY = 8;
    private static final long MAX_SNAPSHOT_BLOCKS = 6000000L;
    private static final int EDIT_FLAGS = 18;
    private static final Map<ResourceKey<Level>, Deque<Snapshot>> HISTORY = new HashMap<ResourceKey<Level>, Deque<Snapshot>>();

    private PlacementHistory() {
    }

    public static BoundingBox affectedRegion(ServerLevel level, BoundingBox box) {
        int top = box.maxY();
        int bottom = box.minY();
        for (int x = box.minX(); x <= box.maxX(); ++x) {
            for (int z = box.minZ(); z <= box.maxZ(); ++z) {
                top = Math.max(top, level.getHeight(Heightmap.Types.WORLD_SURFACE, x, z));
                bottom = Math.min(bottom, level.getHeight(Heightmap.Types.OCEAN_FLOOR, x, z));
            }
        }
        int minY = Math.max(level.getMinY(), bottom - 1);
        int maxY = Math.min(top, level.getMaxY());
        return new BoundingBox(box.minX(), minY, box.minZ(), box.maxX(), maxY, box.maxZ());
    }

    public static Snapshot capture(ServerLevel level, BoundingBox region, String label) {
        long volume = (long)region.getXSpan() * (long)region.getYSpan() * (long)region.getZSpan();
        if (volume <= 0L || volume > 6000000L) {
            return null;
        }
        BlockState[] states = new BlockState[(int)volume];
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        int i = 0;
        for (int y = region.minY(); y <= region.maxY(); ++y) {
            for (int z = region.minZ(); z <= region.maxZ(); ++z) {
                for (int x = region.minX(); x <= region.maxX(); ++x) {
                    states[i++] = level.getBlockState((BlockPos)cursor.set(x, y, z));
                }
            }
        }
        return new Snapshot(region, states, label);
    }

    public static void push(ServerLevel level, Snapshot snapshot) {
        Deque stack = HISTORY.computeIfAbsent((ResourceKey<Level>)level.dimension(), k -> new ArrayDeque());
        stack.addLast(snapshot);
        while (stack.size() > 8) {
            stack.removeFirst();
        }
    }

    public static Snapshot undoLast(ServerLevel level) {
        Deque<Snapshot> stack = HISTORY.get(level.dimension());
        if (stack == null || stack.isEmpty()) {
            return null;
        }
        Snapshot snapshot = stack.removeLast();
        BoundingBox region = snapshot.region();
        BlockState[] states = snapshot.states();
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        int i = 0;
        for (int y = region.minY(); y <= region.maxY(); ++y) {
            for (int z = region.minZ(); z <= region.maxZ(); ++z) {
                for (int x = region.minX(); x <= region.maxX(); ++x) {
                    level.setBlock((BlockPos)cursor.set(x, y, z), states[i++], 18);
                }
            }
        }
        return snapshot;
    }

    public record Snapshot(BoundingBox region, BlockState[] states, String label) {
        public int blockCount() {
            return this.states.length;
        }
    }
}

