import java.util.*;

/** Эскизы комнат в стиле Diablo 1. Блоки заданы теми же строками, что и в игре, чтобы потом перенести в мод. */
final class Rooms {

    static final String WALL = "stone_bricks", FLOOR = "cobblestone", TRIM = "chiseled_stone_bricks";

    record Pos(int x, int y, int z) {
    }

    static final class Room {
        final String file, title;
        final int h;
        final Map<Pos, String> blocks = new HashMap<>();
        private final Set<Long> inside = new HashSet<>();

        Room(String file, String title, int h) {
            this.file = file;
            this.title = title;
            this.h = h;
        }

        private static long key(int x, int z) {
            return ((long) x << 32) ^ (z & 0xffffffffL);
        }

        boolean in(int x, int z) {
            return inside.contains(key(x, z));
        }

        /** Прямоугольник пола; несколько прямоугольников складываются в неровный план. */
        Room area(int x0, int z0, int x1, int z1) {
            for (int x = x0; x <= x1; x++) {
                for (int z = z0; z <= z1; z++) {
                    inside.add(key(x, z));
                }
            }
            return this;
        }

        void set(int x, int y, int z, String s) {
            blocks.put(new Pos(x, y, z), s);
        }

        /** Пол и стены по контуру плана. Ближние к зрителю стены срезаны, чтобы было видно внутрь. */
        void shell() {
            List<int[]> cells = new ArrayList<>();
            for (long k : inside) {
                cells.add(new int[] { (int) (k >> 32), (int) k });
            }
            for (int[] c : cells) {
                set(c[0], 0, c[1], FLOOR);
            }
            for (int[] c : cells) {
                for (int dx = -1; dx <= 1; dx++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        int x = c[0] + dx, z = c[1] + dz;
                        if (in(x, z)) {
                            continue;
                        }
                        boolean front = !in(x + 1, z) && !in(x, z + 1) && !in(x + 1, z + 1);
                        int top = front ? 1 : h;
                        set(x, 0, z, WALL);
                        for (int y = 1; y <= top; y++) {
                            set(x, y, z, WALL);
                        }
                    }
                }
            }
        }

        /** Пилястры: выступы стены с шагом, плюс факел на каждом втором. */
        void pilasters(int step) {
            int n = 0;
            List<Pos> floor = blocks.keySet().stream().filter(p -> p.y() == 0 && in(p.x(), p.z()))
                    .sorted(Comparator.comparingInt((Pos p) -> p.z()).thenComparingInt(p -> p.x())).toList();
            for (Pos p : floor) {
                int x = p.x(), z = p.z();
                boolean north = !in(x, z - 1) && Math.floorMod(x, step) == 2 && in(x - 1, z) && in(x + 1, z);
                boolean west = !in(x - 1, z) && Math.floorMod(z, step) == 2 && in(x, z - 1) && in(x, z + 1);
                if (!north && !west) {
                    continue;
                }
                for (int y = 1; y <= h; y++) {
                    set(x, y, z, y == 1 || y == h ? TRIM : WALL);
                }
                if (n++ % 2 == 0) {
                    if (north) {
                        set(x, 3, z + 1, "wall_torch[facing=south]");
                    } else {
                        set(x + 1, 3, z, "wall_torch[facing=east]");
                    }
                }
            }
        }

        /** Колонна: цоколь, ствол, капитель. */
        void column(int x, int z) {
            for (int y = 1; y <= h; y++) {
                set(x, y, z, y == 1 || y == h - 1 ? TRIM : WALL);
            }
            set(x + 1, h - 1, z, "stone_brick_stairs[facing=west,half=top]");
            set(x - 1, h - 1, z, "stone_brick_stairs[facing=east,half=top]");
            set(x, h - 1, z + 1, "stone_brick_stairs[facing=north,half=top]");
            set(x, h - 1, z - 1, "stone_brick_stairs[facing=south,half=top]");
        }

        /** Арки между колоннами вдоль оси x. */
        void arcade(int z, int... xs) {
            for (int i = 0; i < xs.length; i++) {
                column(xs[i], z);
                if (i > 0) {
                    for (int x = xs[i - 1] + 1; x < xs[i]; x++) {
                        set(x, h, z, WALL);
                    }
                }
            }
        }

        /** Проём с аркой в дальней стене (вдоль x). */
        void doorNorth(int x, int z) {
            for (int s = -1; s <= 1; s++) {
                for (int y = 1; y <= 4; y++) {
                    blocks.remove(new Pos(x + s, y, z));
                }
                set(x + s, 0, z, FLOOR);
            }
            set(x - 1, 4, z, "stone_brick_stairs[facing=west,half=top]");
            set(x + 1, 4, z, "stone_brick_stairs[facing=east,half=top]");
            for (int s : new int[] { -2, 2 }) {
                for (int y = 1; y <= 5; y++) {
                    set(x + s, y, z, TRIM);
                }
            }
        }

        void doorWest(int x, int z) {
            for (int s = -1; s <= 1; s++) {
                for (int y = 1; y <= 4; y++) {
                    blocks.remove(new Pos(x, y, z + s));
                }
                set(x, 0, z + s, FLOOR);
            }
            set(x, 4, z - 1, "stone_brick_stairs[facing=north,half=top]");
            set(x, 4, z + 1, "stone_brick_stairs[facing=south,half=top]");
            for (int s : new int[] { -2, 2 }) {
                for (int y = 1; y <= 5; y++) {
                    set(x, y, z + s, TRIM);
                }
            }
        }

        /** Саркофаг 2x3 вдоль z: цоколь, крышка из плит. */
        void sarcophagus(int x, int z) {
            for (int dx = 0; dx < 2; dx++) {
                for (int dz = 0; dz < 3; dz++) {
                    set(x + dx, 1, z + dz, dz == 0 ? TRIM : "smooth_stone_slab");
                }
            }
        }

        void banner(int x, int z, String facing) {
            set(x, 4, z, "red_wall_banner[facing=" + facing + "]");
        }

        void brazier(int x, int z) {
            set(x, 1, z, "stone_brick_wall");
            set(x, 2, z, "campfire");
        }
    }

    static List<Room> all() {
        return List.of(crypt(), library(), tomb(), cathedral(), catacombs(), storeroom());
    }

    /** 1. Склеп: два ряда колонн, саркофаги в боковых нишах. */
    static Room crypt() {
        Room r = new Room("1_crypt", "Склеп", 6);
        r.area(0, 0, 26, 18);
        for (int x : new int[] { 3, 11, 19 }) {
            r.area(x, -4, x + 4, -1);
        }
        r.shell();
        r.pilasters(6);
        r.arcade(5, 4, 9, 14, 19, 23);
        // ближний ряд без перемычек, как и ближние стены: иначе не видно середину
        for (int x : new int[] { 4, 9, 14, 19, 23 }) {
            r.column(x, 13);
        }
        r.brazier(13, 9);
        for (int x : new int[] { 4, 12, 20 }) {
            r.sarcophagus(x + 1, -3);
            r.set(x, 1, -4, "candle");
            r.set(x + 3, 1, -4, "candle");
        }
        for (int x : new int[] { 6, 16 }) {
            r.sarcophagus(x, 8);
            r.sarcophagus(x + 4, 8);
        }
        r.doorWest(-1, 9);
        r.brazier(24, 2);
        r.brazier(2, 16);
        return r;
    }

    /** 2. Библиотека: ряды стеллажей с проходами, дорожка по центру, читальный стол. */
    static Room library() {
        Room r = new Room("2_library", "Библиотека", 6);
        r.area(0, 0, 28, 20).area(10, -4, 18, -1);
        r.shell();
        r.pilasters(5);
        // дорожка
        for (int z = -3; z <= 20; z++) {
            for (int x = 13; x <= 15; x++) {
                r.set(x, 1, z, "red_carpet");
            }
        }
        for (int z : new int[] { 4, 9, 14 }) {
            for (int x0 : new int[] { 3, 18 }) {
                for (int x = x0; x <= x0 + 7; x++) {
                    boolean end = x == x0 || x == x0 + 7;
                    for (int y = 1; y <= (end ? 4 : 3); y++) {
                        r.set(x, y, z, end ? WALL : "bookshelf");
                    }
                    if (end) {
                        r.set(x, 5, z, "lantern");
                    }
                }
            }
        }
        // шкафы вдоль дальней стены
        for (int x = 1; x <= 8; x++) {
            for (int y = 1; y <= 4; y++) {
                r.set(x, y, 0, "bookshelf");
                r.set(28 - x, y, 0, "bookshelf");
            }
        }
        r.set(14, 1, -3, "lectern");
        r.set(12, 1, -3, "candle");
        r.set(16, 1, -3, "candle");
        r.banner(11, -4, "south");
        r.banner(17, -4, "south");
        r.set(5, 1, 18, "oak_slab[type=top]");
        r.set(6, 1, 18, "oak_slab[type=top]");
        r.set(7, 1, 18, "oak_slab[type=top]");
        r.set(6, 2, 18, "candle");
        r.set(22, 1, 18, "barrel");
        r.set(23, 1, 18, "barrel");
        r.set(23, 2, 18, "barrel");
        r.doorWest(-1, 11);
        return r;
    }

    /** 3. Королевская гробница: возвышение со ступенями и большой саркофаг. */
    static Room tomb() {
        Room r = new Room("3_tomb", "Королевская гробница", 7);
        r.area(0, 0, 22, 22).area(-3, 7, -1, 15).area(7, -3, 15, -1);
        r.shell();
        r.pilasters(5);
        for (int x = 6; x <= 16; x++) {
            for (int z = 4; z <= 14; z++) {
                int d = Math.min(Math.min(x - 6, 16 - x), Math.min(z - 4, 14 - z));
                if (d == 0) {
                    String face = z == 4 ? "south" : z == 14 ? "north" : x == 6 ? "east" : "west";
                    r.set(x, 1, z, "stone_brick_stairs[facing=" + face + "]");
                } else {
                    r.set(x, 1, z, WALL);
                    if (d >= 2) {
                        r.set(x, 2, z, d == 2 ? "stone_brick_slab" : WALL);
                    }
                }
            }
        }
        for (int dx = 0; dx < 3; dx++) {
            for (int dz = 0; dz < 4; dz++) {
                r.set(10 + dx, 3, 7 + dz, dz == 0 ? TRIM : "smooth_stone_slab");
            }
        }
        for (int x : new int[] { 4, 18 }) {
            r.column(x, 3);
            r.column(x, 10);
            r.column(x, 17);
        }
        r.brazier(7, 17);
        r.brazier(15, 17);
        r.banner(9, -3, "south");
        r.banner(13, -3, "south");
        r.banner(-3, 9, "east");
        r.banner(-3, 13, "east");
        r.set(11, 1, -2, "chest");
        r.doorWest(-1, 20);
        return r;
    }

    /** 4. Собор: длинный неф с колоннадой, дорожка к алтарю. */
    static Room cathedral() {
        Room r = new Room("4_cathedral", "Зал собора", 8);
        r.area(0, 0, 34, 18).area(35, 4, 38, 14);
        r.shell();
        r.pilasters(6);
        r.arcade(4, 6, 12, 18, 24, 30);
        for (int x : new int[] { 6, 12, 18, 24, 30 }) {
            r.column(x, 14);
        }
        for (int x = 0; x <= 31; x++) {
            for (int z = 8; z <= 10; z++) {
                r.set(x, 1, z, "red_carpet");
            }
        }
        for (int z = 4; z <= 14; z++) {
            r.set(32, 1, z, "stone_brick_stairs[facing=east]");
            for (int x = 33; x <= 38; x++) {
                r.set(x, 1, z, WALL);
            }
        }
        for (int z = 8; z <= 10; z++) {
            r.set(36, 2, z, TRIM);
        }
        r.set(36, 3, 9, "candle");
        r.brazier(35, 5);
        r.brazier(35, 13);
        // скамьи
        for (int x = 8; x <= 28; x += 3) {
            for (int z : new int[] { 6, 7, 11, 12 }) {
                r.set(x, 1, z, "spruce_stairs[facing=west]");
            }
        }
        r.banner(15, 0, "south");
        r.banner(27, 0, "south");
        r.doorWest(-1, 9);
        return r;
    }

    /** 5. Катакомбы: неровный план, ниши с костями, перегородки с арками. */
    static Room catacombs() {
        Room r = new Room("5_catacombs", "Катакомбы", 5);
        r.area(0, 0, 12, 9).area(9, 7, 22, 20).area(0, 13, 8, 20).area(15, 0, 24, 6).area(13, 3, 14, 5).area(6, 10, 8, 12)
                .area(18, 7, 20, 7);
        for (int x : new int[] { 1, 5, 9 }) {
            r.area(x, -2, x + 1, -1);
        }
        for (int x : new int[] { 16, 20 }) {
            r.area(x, -2, x + 1, -1);
        }
        for (int z : new int[] { 14, 18 }) {
            r.area(-2, z, -1, z + 1);
        }
        r.shell();
        r.pilasters(4);
        for (int[] n : new int[][] { { 1, -2 }, { 5, -2 }, { 9, -2 }, { 16, -2 }, { 20, -2 } }) {
            r.set(n[0], 1, n[1], "bone_block");
            r.set(n[0] + 1, 1, n[1], "bone_block");
            r.set(n[0], 2, n[1], "skeleton_skull");
        }
        for (int z : new int[] { 14, 18 }) {
            r.set(-2, 1, z, "bone_block");
            r.set(-2, 2, z, "skeleton_skull");
            r.set(-2, 1, z + 1, "bone_block");
        }
        r.column(12, 11);
        r.column(18, 11);
        r.column(12, 16);
        r.column(18, 16);
        r.sarcophagus(14, 12);
        r.sarcophagus(3, 3);
        r.sarcophagus(7, 3);
        for (int z = 15; z <= 20; z++) {
            r.set(4, 1, z, z == 17 || z == 18 ? "air" : "iron_bars");
            r.set(4, 2, z, z == 17 || z == 18 ? "air" : "iron_bars");
            r.set(4, 3, z, "iron_bars");
        }
        r.set(1, 1, 20, "chest");
        r.brazier(22, 2);
        r.set(21, 1, 19, "barrel");
        return r;
    }

    /** 6. Караульня: небольшая передышка между большими залами. */
    static Room storeroom() {
        Room r = new Room("6_guardroom", "Караульня", 5);
        r.area(0, 0, 14, 9).area(4, 10, 11, 13).area(15, 3, 18, 8);
        r.shell();
        r.pilasters(5);
        for (int[] b : new int[][] { { 1, 1, 1 }, { 2, 1, 1 }, { 1, 2, 1 }, { 1, 1, 2 }, { 12, 1, 1 }, { 13, 1, 1 }, { 13, 2, 1 } }) {
            r.set(b[0], b[1], b[2], "barrel");
        }
        for (int x = 6; x <= 9; x++) {
            r.set(x, 1, 5, "oak_slab[type=top]");
            r.set(x, 1, 4, "spruce_stairs[facing=north]");
            r.set(x, 1, 6, "spruce_stairs[facing=south]");
        }
        r.set(7, 2, 5, "candle");
        r.set(17, 1, 4, "chest");
        r.banner(8, 0, "south");
        r.doorNorth(4, -1);
        r.brazier(10, 12);
        return r;
    }
}
