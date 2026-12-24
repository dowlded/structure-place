package com.example.terrainplace;

import com.example.terrainplace.command.PlaceTerrainCommand;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;

public final class TerrainPlaceMod implements ModInitializer {
    @Override
    public void onInitialize() {
        CommandRegistrationCallback.EVENT.register((dispatcher, buildContext, environment) ->
                PlaceTerrainCommand.register(dispatcher, buildContext));
    }
}
