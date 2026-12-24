package com.example.terrainplace.mixin;

import com.example.terrainplace.gen.TerrainOverride;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.NoiseColumn;
import net.minecraft.world.level.levelgen.FlatLevelSource;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin({NoiseBasedChunkGenerator.class, FlatLevelSource.class})
public abstract class GeneratorHeightMixin {
    @Inject(method = "getBaseHeight", at = @At("HEAD"), cancellable = true)
    private void terrainplace$height(CallbackInfoReturnable<Integer> cir,
            @Local(argsOnly = true, ordinal = 0) int x, @Local(argsOnly = true, ordinal = 1) int z) {
        ServerLevel level = TerrainOverride.level();
        if (level != null) cir.setReturnValue(TerrainOverride.baseHeight(level, x, z));
    }

    @Inject(method = "getBaseColumn", at = @At("HEAD"), cancellable = true)
    private void terrainplace$column(CallbackInfoReturnable<NoiseColumn> cir,
            @Local(argsOnly = true, ordinal = 0) int x, @Local(argsOnly = true, ordinal = 1) int z) {
        ServerLevel level = TerrainOverride.level();
        if (level != null) cir.setReturnValue(TerrainOverride.baseColumn(level, x, z));
    }
}
