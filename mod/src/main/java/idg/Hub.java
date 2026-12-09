package idg;

import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;

import java.util.Random;

/** Хаб: площадка с костром, арка входа в подземелье и три алтаря постоянных улучшений. */
final class Hub {

    static final int Y = 100;
    private static final BlockPos HEALTH = new BlockPos(-9, Y + 1, -5);
    private static final BlockPos WEAPON = new BlockPos(-9, Y + 1, 0);
    private static final BlockPos POTIONS = new BlockPos(-9, Y + 1, 5);

    private Hub() {
    }

    static void build(ServerLevel level) {
        Random rnd = new Random(7);
        String[] floor = { "stone_bricks", "stone_bricks", "stone_bricks", "mossy_stone_bricks", "cracked_stone_bricks", "andesite" };
        String[] wall = { "stone_bricks", "mossy_stone_bricks", "cobblestone", "stone_bricks" };
        for (int x = -14; x <= 16; x++) {
            for (int z = -12; z <= 12; z++) {
                Mc.set(level, new BlockPos(x, Y - 1, z), "stone");
                Mc.set(level, new BlockPos(x, Y, z), floor[rnd.nextInt(floor.length)]);
                boolean edge = x == -14 || x == 16 || z == -12 || z == 12;
                for (int y = 1; y <= 9; y++) {
                    String b = "air";
                    if (edge) {
                        int top = (x + z) % 2 == 0 ? 5 : 4;
                        boolean rib = x % 6 == 0 && z % 6 == 0 || (Math.abs(z) == 12 && x % 6 == 0) || ((x == -14 || x == 16) && z % 6 == 0);
                        b = y <= top ? wall[rnd.nextInt(wall.length)] : "air";
                        if (rib) {
                            b = y <= 6 ? "polished_deepslate" : y == 7 ? "lantern" : "air";
                        }
                    }
                    Mc.set(level, new BlockPos(x, Y + y, z), b);
                }
            }
        }
        // дорожка к арке
        for (int x = -2; x <= 13; x++) {
            for (int z = -1; z <= 1; z++) {
                Mc.set(level, new BlockPos(x, Y, z), "polished_andesite");
            }
        }
        // арка входа
        for (int z = -3; z <= 3; z++) {
            for (int y = 1; y <= 7; y++) {
                boolean frame = Math.abs(z) >= 2 || y >= 6;
                if (frame) {
                    String b = y == 7 && Math.abs(z) == 3 ? "air" : (y + z) % 3 == 0 ? "crying_obsidian" : "deepslate_bricks";
                    Mc.set(level, new BlockPos(13, Y + y, z), b);
                    Mc.set(level, new BlockPos(14, Y + y, z), "deepslate_bricks");
                } else {
                    Mc.set(level, new BlockPos(14, Y + y, z), "black_concrete");
                }
            }
        }
        // костёр и скамьи
        Mc.set(level, new BlockPos(0, Y + 1, 6), "campfire");
        Mc.set(level, new BlockPos(-2, Y + 1, 6), "spruce_stairs[facing=west]");
        Mc.set(level, new BlockPos(2, Y + 1, 6), "spruce_stairs[facing=east]");
        Mc.set(level, new BlockPos(0, Y + 1, 8), "spruce_stairs[facing=south]");
        Mc.set(level, new BlockPos(5, Y + 1, -9), "barrel[facing=up]");
        Mc.set(level, new BlockPos(6, Y + 1, -9), "barrel[facing=up]");
        Mc.set(level, new BlockPos(5, Y + 2, -9), "lantern");
        // алтари
        for (BlockPos p : new BlockPos[] { HEALTH, WEAPON, POTIONS }) {
            for (int dz = -1; dz <= 1; dz++) {
                Mc.set(level, new BlockPos(p.getX(), Y, p.getZ() + dz), "gilded_blackstone");
            }
        }
        Mc.set(level, HEALTH, "enchanting_table");
        Mc.set(level, WEAPON, "anvil[facing=north]");
        Mc.set(level, POTIONS, "brewing_stand");
    }

    static void labels(ServerLevel level, Profile profile) {
        for (Entity e : level.getEntitiesOfClass(Entity.class, new AABB(-20, Y - 5, -20, 22, Y + 20, 20), e -> e.entityTags().contains("idg_label"))) {
            e.discard();
        }
        Mc.label(level, 12.5, Y + 4.2, 0.5, "ПОДЗЕМЕЛЬЕ\nвойди в арку");
        Mc.label(level, -2.5, Y + 3.2, 0.5, "Монеты: " + profile.coins + "\nРекорд: уровень " + profile.best);
        Mc.label(level, HEALTH.getX() + 0.5, Y + 2.8, HEALTH.getZ() + 0.5,
                "Крепкое здоровье " + profile.health + "/5\n" + price(profile.health, 5, 40));
        Mc.label(level, WEAPON.getX() + 0.5, Y + 2.8, WEAPON.getZ() + 0.5,
                "Стартовый меч " + profile.weapon + "/3\n" + price(profile.weapon, 3, 100));
        Mc.label(level, POTIONS.getX() + 0.5, Y + 2.8, POTIONS.getZ() + 0.5,
                "Зелья в дорогу " + profile.potions + "/3\n" + price(profile.potions, 3, 60));
    }

    private static String price(int have, int max, int step) {
        return have >= max ? "максимум" : (have + 1) * step + " монет (ПКМ)";
    }

    /** true, если игрок нажал на алтарь. */
    static boolean use(ServerPlayer player, BlockPos pos, Profile profile) {
        if (pos.equals(HEALTH)) {
            profile.health = buy(player, profile, profile.health, 5, 40);
        } else if (pos.equals(WEAPON)) {
            profile.weapon = buy(player, profile, profile.weapon, 3, 100);
        } else if (pos.equals(POTIONS)) {
            profile.potions = buy(player, profile, profile.potions, 3, 60);
        } else {
            return false;
        }
        profile.save();
        labels((ServerLevel) player.level(), profile);
        return true;
    }

    private static int buy(ServerPlayer player, Profile profile, int have, int max, int step) {
        int cost = (have + 1) * step;
        if (have >= max) {
            Mc.bar(player, "Уже максимум");
        } else if (profile.coins < cost) {
            Mc.bar(player, "Нужно " + cost + " монет, у тебя " + profile.coins);
        } else {
            profile.coins -= cost;
            Mc.bar(player, "Улучшено!");
            return have + 1;
        }
        return have;
    }

    static boolean inPortal(ServerPlayer p) {
        return p.getX() >= 12.9 && p.getX() < 15 && Math.abs(p.getZ() - 0.5) < 1.6 && p.getY() < Y + 6 && p.getY() >= Y;
    }

    static void particles(ServerLevel level) {
        level.sendParticles(ParticleTypes.PORTAL, 13.5, Y + 3, 0.5, 30, 0.2, 1.4, 0.8, 0.1);
    }
}
