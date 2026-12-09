package idg.client;

import idg.InfDungeon;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.levelgen.FlatLevelSource;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.flat.FlatLevelGeneratorPresets;
import net.minecraft.world.level.levelgen.presets.WorldPresets;

/** Соло без сервера: кнопка в главном меню открывает свой пустой мир; из лаунчера вход происходит сам. */
public final class InfDungeonClient implements ClientModInitializer {

    private static final String ID = "infinity_dungeon";
    private boolean entered;

    @Override
    public void onInitializeClient() {
        boolean auto = Boolean.getBoolean("idg.autoplay") || System.getProperty("idg.shots") != null;
        ScreenEvents.AFTER_INIT.register((client, screen, width, height) -> {
            if (!(screen instanceof TitleScreen)) {
                return;
            }
            Screens.getWidgets(screen).add(Button.builder(Component.literal("§6Играть: Infinity Dungeon"), b -> play(client, screen))
                    .bounds(width / 2 - 100, height / 4 + 24, 200, 20).build());
            if (auto && !entered) {
                entered = true;
                client.execute(() -> play(client, screen));
            }
        });
        if (System.getProperty("idg.shots") != null) {
            SelfTest.register(System.getProperty("idg.shots"));
        }
    }

    private static void play(Minecraft mc, Screen parent) {
        if (mc.getLevelSource().levelExists(ID)) {
            mc.createWorldOpenFlows().openWorld(ID, () -> mc.setScreenAndShow(parent));
            return;
        }
        LevelSettings settings = new LevelSettings(InfDungeon.WORLD_NAME, GameType.ADVENTURE,
                new LevelSettings.DifficultySettings(Difficulty.NORMAL, false, false), true, WorldDataConfiguration.DEFAULT);
        mc.createWorldOpenFlows().createFreshLevel(ID, settings, new WorldOptions(0L, false, false), registries -> {
            var empty = registries.lookupOrThrow(Registries.FLAT_LEVEL_GENERATOR_PRESET).getOrThrow(FlatLevelGeneratorPresets.THE_VOID);
            return registries.lookupOrThrow(Registries.WORLD_PRESET).getOrThrow(WorldPresets.FLAT).value().createWorldDimensions()
                    .replaceOverworldGenerator(registries, new FlatLevelSource(empty.value().settings()));
        }, parent);
    }
}
