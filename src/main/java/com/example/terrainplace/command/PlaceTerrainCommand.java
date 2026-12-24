package com.example.terrainplace.command;

import com.example.terrainplace.command.PlacementHistory;
import com.example.terrainplace.gen.TerrainOverride;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.Message;
import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.exceptions.SimpleCommandExceptionType;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;
import net.minecraft.commands.CommandBuildContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.ResourceKeyArgument;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.Position;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.PoolElementStructurePiece;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructurePiece;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.levelgen.structure.pools.StructureTemplatePool;
import net.minecraft.world.level.levelgen.structure.structures.JigsawStructure;

public final class PlaceTerrainCommand {
    private static final SimpleCommandExceptionType ERROR_FAILED = new SimpleCommandExceptionType((Message)Component.translatable((String)"commands.place.structure.failed"));
    private static final SimpleCommandExceptionType ERROR_UNLOADED = new SimpleCommandExceptionType((Message)Component.literal((String)"Cannot place a structure into unloaded chunks. Move closer to the target area and try again."));
    private static final SimpleCommandExceptionType ERROR_NOTHING_TO_UNDO = new SimpleCommandExceptionType((Message)Component.literal((String)"Nothing to undo in this dimension."));
    private static final Field MAX_DEPTH_FIELD = PlaceTerrainCommand.findMaxDepthField();
    private static final int EDIT_FLAGS = 50;
    private static final BlockState[] DIRT_MIX = PlaceTerrainCommand.weighted(Blocks.DIRT, 6, Blocks.COARSE_DIRT, 3, Blocks.COBBLESTONE, 1);
    private static final BlockState[] SAND_MIX = PlaceTerrainCommand.weighted(Blocks.SAND, 6, Blocks.SANDSTONE, 3, Blocks.SMOOTH_SANDSTONE, 1);
    private static final BlockState[] RED_SAND_MIX = PlaceTerrainCommand.weighted(Blocks.RED_SAND, 6, Blocks.RED_SANDSTONE, 3, Blocks.SMOOTH_RED_SANDSTONE, 1);
    private static final BlockState[] STONE_MIX = PlaceTerrainCommand.weighted(Blocks.COBBLESTONE, 5, Blocks.STONE, 3, Blocks.DIRT, 2);
    private static final BlockState[] GRAVEL_MIX = PlaceTerrainCommand.weighted(Blocks.GRAVEL, 5, Blocks.DIRT, 3, Blocks.COARSE_DIRT, 2);
    private static final int MAX_FOUNDATION_DEPTH = 96;

    private PlaceTerrainCommand() {
    }

    private static Field findMaxDepthField() {
        try {
            Field field = JigsawStructure.class.getDeclaredField("maxDepth");
            field.setAccessible(true);
            return field;
        }
        catch (ReflectiveOperationException | RuntimeException e) {
            return null;
        }
    }

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher, CommandBuildContext buildContext) {
        LiteralArgumentBuilder root = (LiteralArgumentBuilder)Commands.literal((String)"placeterrain").requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS));
        root.then(Commands.literal((String)"structure").then(((RequiredArgumentBuilder)Commands.argument((String)"structure", (ArgumentType)ResourceKeyArgument.key((ResourceKey)Registries.STRUCTURE)).executes(ctx -> PlaceTerrainCommand.placeStructure((CommandSourceStack)ctx.getSource(), (Holder.Reference<Structure>)ResourceKeyArgument.getStructure((CommandContext)ctx, (String)"structure"), BlockPos.containing((Position)((CommandSourceStack)ctx.getSource()).getPosition()), null))).then(((RequiredArgumentBuilder)Commands.argument((String)"pos", (ArgumentType)BlockPosArgument.blockPos()).executes(ctx -> PlaceTerrainCommand.placeStructure((CommandSourceStack)ctx.getSource(), (Holder.Reference<Structure>)ResourceKeyArgument.getStructure((CommandContext)ctx, (String)"structure"), BlockPosArgument.getLoadedBlockPos((CommandContext)ctx, (String)"pos"), null))).then(Commands.argument((String)"size", (ArgumentType)IntegerArgumentType.integer((int)1, (int)20)).executes(ctx -> PlaceTerrainCommand.placeStructure((CommandSourceStack)ctx.getSource(), (Holder.Reference<Structure>)ResourceKeyArgument.getStructure((CommandContext)ctx, (String)"structure"), BlockPosArgument.getLoadedBlockPos((CommandContext)ctx, (String)"pos"), IntegerArgumentType.getInteger((CommandContext)ctx, (String)"size")))))));
        root.then(Commands.literal((String)"undo").executes(ctx -> PlaceTerrainCommand.undo((CommandSourceStack)ctx.getSource())));
        dispatcher.register(root);
    }

    private static int undo(CommandSourceStack source) throws CommandSyntaxException {
        ServerLevel level = source.getLevel();
        PlacementHistory.Snapshot snapshot = PlacementHistory.undoLast(level);
        if (snapshot == null) {
            throw ERROR_NOTHING_TO_UNDO.create();
        }
        source.sendSuccess(() -> Component.literal((String)("Undid " + snapshot.label() + " (" + snapshot.blockCount() + " blocks restored).")), true);
        return 1;
    }

    private static int placeStructure(CommandSourceStack source, Holder.Reference<Structure> structureHolder, BlockPos pos, Integer size) throws CommandSyntaxException {
        ChunkPos maxChunk;
        StructureStart start;
        ServerLevel level = source.getLevel();
        Structure structure = (Structure)structureHolder.value();
        ChunkGenerator realGenerator = level.getChunkSource().getGenerator();
        Supplier<StructureStart> generate = () -> TerrainOverride.run(level, () -> structure.generate(structureHolder, level.dimension(), source.registryAccess(), realGenerator, realGenerator.getBiomeSource(), level.getChunkSource().randomState(), level.getStructureManager(), level.getSeed(), ChunkPos.containing(pos), 0, (LevelHeightAccessor)level, biome -> true));
        if (size != null && structure instanceof JigsawStructure) {
            JigsawStructure jigsaw = (JigsawStructure)structure;
            start = PlaceTerrainCommand.generateWithMaxDepth(jigsaw, size, generate);
        } else {
            if (size != null) {
                source.sendSuccess(() -> Component.literal((String)"Note: size only affects jigsaw structures (villages, etc.); placing at default size."), false);
            }
            start = generate.get();
        }
        if (!start.isValid()) {
            throw ERROR_FAILED.create();
        }
        BoundingBox box = start.getBoundingBox();
        ChunkPos minChunk = new ChunkPos(SectionPos.blockToSectionCoord((int)box.minX()), SectionPos.blockToSectionCoord((int)box.minZ()));
        if (ChunkPos.rangeClosed((ChunkPos)minChunk, (ChunkPos)(maxChunk = new ChunkPos(SectionPos.blockToSectionCoord((int)box.maxX()), SectionPos.blockToSectionCoord((int)box.maxZ())))).anyMatch(cp -> !level.getChunkSource().hasChunk(cp.x(), cp.z()))) {
            throw ERROR_UNLOADED.create();
        }
        BoundingBox region = PlacementHistory.affectedRegion(level, box);
        PlacementHistory.Snapshot snapshot = PlacementHistory.capture(level, region, structureHolder.key().identifier().toString());
        List<SavedBlock> liftedTrees = PlaceTerrainCommand.prepareFootprint(level, box);
        TerrainOverride.run(level, () -> {
        ChunkPos.rangeClosed(minChunk, maxChunk).forEach(cp -> start.placeInChunk((WorldGenLevel)level, level.structureManager(), realGenerator, level.getRandom(), new BoundingBox(cp.getMinBlockX(), level.getMinY(), cp.getMinBlockZ(), cp.getMaxBlockX(), level.getMaxY(), cp.getMaxBlockZ()), cp));
        return null;
        });
        PlaceTerrainCommand.addBuildingFoundations(level, start);
        PlaceTerrainCommand.restoreTrees(level, liftedTrees);
        if (snapshot != null) {
            PlacementHistory.push(level, snapshot);
        } else {
            source.sendSuccess(() -> Component.literal((String)"Note: this placement is too large to keep an undo snapshot."), false);
        }
        source.sendSuccess(() -> Component.translatable((String)"commands.place.structure.success", (Object[])new Object[]{structureHolder.key().identifier().toString(), box.minX(), box.minY(), box.minZ()}), true);
        return 1;
    }

    /*
     * WARNING - Removed try catching itself - possible behaviour change.
     */
    private static StructureStart generateWithMaxDepth(JigsawStructure jigsaw, int depth, Supplier<StructureStart> generate) {
        StructureStart structureStart;
        if (MAX_DEPTH_FIELD == null) {
            return generate.get();
        }
        int original = MAX_DEPTH_FIELD.getInt(jigsaw);
        try {
            MAX_DEPTH_FIELD.setInt(jigsaw, depth);
            structureStart = generate.get();
        }
        catch (Throwable throwable) {
            try {
                MAX_DEPTH_FIELD.setInt(jigsaw, original);
                throw throwable;
            }
            catch (IllegalAccessException e) {
                return generate.get();
            }
        }
        MAX_DEPTH_FIELD.setInt(jigsaw, original);
        return structureStart;
    }

    private static List<SavedBlock> prepareFootprint(ServerLevel level, BoundingBox box) {
        ArrayList<SavedBlock> liftedTrees = new ArrayList<SavedBlock>();
        BlockState air = Blocks.AIR.defaultBlockState();
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        int minY = level.getMinY();
        for (int x = box.minX(); x <= box.maxX(); ++x) {
            block1: for (int z = box.minZ(); z <= box.maxZ(); ++z) {
                for (int y = level.getHeight(Heightmap.Types.WORLD_SURFACE, x, z); y >= minY; --y) {
                    cursor.set(x, y, z);
                    BlockState state = level.getBlockState((BlockPos)cursor);
                    if (state.isAir()) continue;
                    if (PlaceTerrainCommand.isTreePart(state)) {
                        liftedTrees.add(new SavedBlock(cursor.immutable(), state));
                        level.setBlock((BlockPos)cursor, air, 50);
                        continue;
                    }
                    if (state.blocksMotion() || !state.getFluidState().isEmpty()) continue block1;
                    level.setBlock((BlockPos)cursor, air, 50);
                }
            }
        }
        return liftedTrees;
    }

    private static void restoreTrees(ServerLevel level, List<SavedBlock> trees) {
        for (SavedBlock tree : trees) {
            if (!level.getBlockState(tree.pos()).isAir()) continue;
            level.setBlock(tree.pos(), tree.state(), 50);
        }
    }

    private static boolean isTreePart(BlockState state) {
        return state.is(BlockTags.LOGS) || state.is(BlockTags.LEAVES);
    }

    private static BlockState[] weighted(Object ... blockThenWeight) {
        ArrayList<BlockState> out = new ArrayList<BlockState>();
        for (int i = 0; i < blockThenWeight.length; i += 2) {
            BlockState state = ((Block)blockThenWeight[i]).defaultBlockState();
            int weight = (Integer)blockThenWeight[i + 1];
            for (int w = 0; w < weight; ++w) {
                out.add(state);
            }
        }
        return out.toArray(new BlockState[0]);
    }

    private static BlockState[] foundationPalette(BlockState ground) {
        if (ground.is(BlockTags.SAND)) {
            return ground.is(Blocks.RED_SAND) ? RED_SAND_MIX : SAND_MIX;
        }
        if (ground.is(BlockTags.DIRT)) {
            return DIRT_MIX;
        }
        if (ground.is(Blocks.GRAVEL)) {
            return GRAVEL_MIX;
        }
        if (ground.is(BlockTags.BASE_STONE_OVERWORLD)) {
            return STONE_MIX;
        }
        if (ground.is(Blocks.SNOW_BLOCK) || ground.is(Blocks.POWDER_SNOW)) {
            return DIRT_MIX;
        }
        return new BlockState[]{ground, ground, ground, ground, ground, ground, ground, Blocks.DIRT.defaultBlockState(), Blocks.COARSE_DIRT.defaultBlockState()};
    }

    private static void addBuildingFoundations(ServerLevel level, StructureStart start) {
        int worldMinY = level.getMinY();
        RandomSource random = level.getRandom();
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        for (StructurePiece piece : start.getPieces()) {
            if (!PlaceTerrainCommand.isBuildingPiece(piece)) continue;
            BoundingBox pb = piece.getBoundingBox();
            int baseY = pb.minY();
            int limit = Math.max(worldMinY, baseY - 96);
            for (int x = pb.minX(); x <= pb.maxX(); ++x) {
                for (int z = pb.minZ(); z <= pb.maxZ(); ++z) {
                    BlockState base = level.getBlockState((BlockPos)cursor.set(x, baseY, z));
                    if (base.isAir() || !base.getFluidState().isEmpty()) continue;
                    BlockState ground = null;
                    int groundY = limit - 1;
                    for (int y = baseY - 1; y >= limit; --y) {
                        BlockState s = level.getBlockState((BlockPos)cursor.set(x, y, z));
                        if (!s.blocksMotion() || !s.getFluidState().isEmpty()) continue;
                        ground = s;
                        groundY = y;
                        break;
                    }
                    if (groundY >= baseY - 1) continue;
                    BlockState[] palette = ground != null ? PlaceTerrainCommand.foundationPalette(ground) : DIRT_MIX;
                    int fillBottom = ground != null ? groundY + 1 : limit;
                    for (int y = baseY - 1; y >= fillBottom; --y) {
                        BlockState fill = palette[random.nextInt(palette.length)];
                        level.setBlock((BlockPos)cursor.set(x, y, z), fill, 50);
                    }
                }
            }
        }
    }

    private static boolean isBuildingPiece(StructurePiece piece) {
        if (piece instanceof PoolElementStructurePiece) {
            PoolElementStructurePiece pool = (PoolElementStructurePiece)piece;
            return pool.getElement().getProjection() == StructureTemplatePool.Projection.RIGID;
        }
        return true;
    }

    private record SavedBlock(BlockPos pos, BlockState state) {
    }
}

