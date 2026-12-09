package idg;

import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/** То, что остаётся между забегами: монеты, улучшения, рекорд. Лежит в папке мира. */
final class Profile {

    int coins, health, weapon, potions, best, runs;

    private final Path file;

    Profile(MinecraftServer server) {
        file = server.getWorldPath(LevelResource.ROOT).resolve("infdungeon.properties");
        Properties p = new Properties();
        if (Files.exists(file)) {
            try (Reader r = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                p.load(r);
            } catch (IOException e) {
                InfDungeon.LOG.error("Не читается {}", file, e);
            }
        }
        coins = read(p, "coins");
        health = read(p, "health");
        weapon = read(p, "weapon");
        potions = read(p, "potions");
        best = read(p, "best");
        runs = read(p, "runs");
    }

    private static int read(Properties p, String key) {
        try {
            return Integer.parseInt(p.getProperty(key, "0"));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    void save() {
        Properties p = new Properties();
        p.setProperty("coins", "" + coins);
        p.setProperty("health", "" + health);
        p.setProperty("weapon", "" + weapon);
        p.setProperty("potions", "" + potions);
        p.setProperty("best", "" + best);
        p.setProperty("runs", "" + runs);
        try (Writer w = Files.newBufferedWriter(file, StandardCharsets.UTF_8)) {
            p.store(w, "Infinity Dungeon");
        } catch (IOException e) {
            InfDungeon.LOG.error("Не сохраняется {}", file, e);
        }
    }
}
