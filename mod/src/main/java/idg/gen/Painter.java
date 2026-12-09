package idg.gen;

import idg.gen.Layout.Dir;
import idg.gen.Layout.Kind;
import idg.gen.Layout.Link;
import idg.gen.Layout.Room;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/** Рисует группу комнат в список блоков и расставляет метки: двери, сундуки, мобы, ловушки. */
public final class Painter {

    public record P(int x, int y, int z) {
    }

    public static final class Marks {
        public final Room room;
        public final List<P> doorways = new ArrayList<>();
        public final List<P> mobs = new ArrayList<>();
        public final List<P> chests = new ArrayList<>();
        public final List<P> traps = new ArrayList<>();
        public final List<P> secret = new ArrayList<>();

        Marks(Room room) {
            this.room = room;
        }
    }

    public final Map<P, String> blocks = new LinkedHashMap<>();
    public final List<Marks> rooms = new ArrayList<>();
    public final List<P> gate = new ArrayList<>();

    private final Theme theme;
    private final Random rnd;

    public Painter(Layout.Group group, Theme theme, Random rnd) {
        this.theme = theme;
        this.rnd = rnd;
        for (Room r : group.rooms) {
            rooms.add(new Marks(r));
        }
        for (Marks m : rooms) {
            shell(m.room);
        }
        for (Link l : group.links) {
            corridor(l);
        }
        corridor(group.exit);
        for (Marks m : rooms) {
            for (Dir d : m.room.doors) {
                doorway(m, d);
            }
        }
        for (Link l : group.links) {
            if (l.secret) {
                secretWall(l);
            }
        }
        for (Marks m : rooms) {
            furnish(m);
        }
        gateCells(group.exit);
    }

    // ---- основа ----

    private void set(int x, int y, int z, String state) {
        blocks.put(new P(x, y, z), state);
    }

    private String get(int x, int y, int z) {
        return blocks.getOrDefault(new P(x, y, z), "air");
    }

    private boolean empty(int x, int y, int z) {
        return get(x, y, z).equals("air");
    }

    private boolean solidFloor(int x, int y, int z) {
        String s = get(x, y, z);
        return !s.equals("air") && !s.equals("water") && !s.equals("lava") && !s.startsWith("ladder");
    }

    private String any(String[] mix) {
        return mix[rnd.nextInt(mix.length)];
    }

    private void shell(Room r) {
        for (int x = r.x0; x <= r.x1; x++) {
            for (int z = r.z0; z <= r.z1; z++) {
                set(x, r.y - 1, z, any(theme.floor));
                set(x, r.y, z, any(theme.floor));
                set(x, r.y + r.h, z, any(theme.ceiling));
                boolean edgeX = x == r.x0 || x == r.x1, edgeZ = z == r.z0 || z == r.z1;
                for (int y = r.y + 1; y < r.y + r.h; y++) {
                    if (edgeX || edgeZ) {
                        boolean rib = (edgeX && edgeZ) || (edgeX && (z - r.cz()) % 4 == 0) || (edgeZ && (x - r.cx()) % 4 == 0);
                        set(x, y, z, rib ? theme.pillar : any(theme.wall));
                    } else {
                        set(x, y, z, "air");
                    }
                }
            }
        }
        // свет, чтобы было видно куда идти
        for (int x = r.x0 + 3; x <= r.x1 - 3; x += 5) {
            for (int z = r.z0 + 3; z <= r.z1 - 3; z += 5) {
                hang(x, r.y + r.h, z, 1 + (r.h > 7 ? rnd.nextInt(3) : 0));
            }
        }
    }

    private void hang(int x, int ceil, int z, int chain) {
        if (theme.light.equals("sea_lantern") || theme.light.equals("shroomlight")) {
            set(x, ceil, z, theme.light);
            return;
        }
        for (int i = 1; i < chain; i++) {
            set(x, ceil - i, z, "iron_chain");
        }
        set(x, ceil - chain, z, theme.light + "[hanging=true]");
    }

    private void corridor(Link l) {
        Dir d = l.dir;
        int sx = Math.abs(d.dz), sz = Math.abs(d.dx);
        for (int k = 1; k <= l.len; k++) {
            int floor = floorAt(l, k), before = floorAt(l, k - 1);
            int roof = Math.max(floor, before) + 5;
            for (int s = -2; s <= 2; s++) {
                int x = l.x(k) + sx * s, z = l.z(k) + sz * s;
                for (int y = floor - 1; y <= roof; y++) {
                    if (y <= floor) {
                        set(x, y, z, any(theme.floor));
                    } else if (y == roof || Math.abs(s) == 2) {
                        set(x, y, z, any(theme.wall));
                    } else {
                        set(x, y, z, "air");
                    }
                }
                if (Math.abs(s) < 2 && floor > before) {
                    set(x, floor, z, theme.stairs() + "[facing=" + facing(d) + "]");
                } else if (Math.abs(s) < 2 && floor < before) {
                    set(x, before, z, theme.stairs() + "[facing=" + facing(d.opposite()) + "]");
                }
            }
            if (k == (l.len + 1) / 2) {
                set(l.x(k) + sx * 2, floor + 3, l.z(k) + sz * 2, "shroomlight");
                set(l.x(k) - sx * 2, floor + 3, l.z(k) - sz * 2, "shroomlight");
            }
        }
    }

    /** Высота пола в клетке k коридора: ступени в середине. */
    private static int floorAt(Link l, int k) {
        int dy = l.y1 - l.y0;
        if (dy == 0) {
            return l.y0;
        }
        int step = Math.max(0, Math.min(Math.abs(dy), k - 2));
        return l.y0 + Integer.signum(dy) * step;
    }

    private static String facing(Dir d) {
        return switch (d) {
            case N -> "north";
            case S -> "south";
            case E -> "east";
            case W -> "west";
        };
    }

    private void doorway(Marks m, Dir d) {
        Room r = m.room;
        int sx = Math.abs(d.dz), sz = Math.abs(d.dx);
        for (int s = -2; s <= 2; s++) {
            int x = r.doorX(d) + sx * s, z = r.doorZ(d) + sz * s;
            for (int y = r.y + 1; y <= r.y + 4; y++) {
                if (Math.abs(s) == 2) {
                    set(x, y, z, theme.pillar);
                } else {
                    set(x, y, z, "air");
                    m.doorways.add(new P(x, y, z));
                }
            }
            set(x, r.y, z, any(theme.floor));
        }
    }

    private void secretWall(Link l) {
        Marks from = null;
        for (Marks m : rooms) {
            if (m.room == l.from) {
                from = m;
            }
        }
        Dir d = l.dir;
        int sx = Math.abs(d.dz), sz = Math.abs(d.dx);
        for (int s = -1; s <= 1; s++) {
            for (int y = l.y0 + 1; y <= l.y0 + 4; y++) {
                P p = new P(l.x(0) + sx * s, y, l.z(0) + sz * s);
                set(p.x(), p.y(), p.z(), s == 0 && y < l.y0 + 3 ? "cracked_stone_bricks" : any(theme.wall));
                from.secret.add(p);
                from.doorways.remove(p);
            }
        }
    }

    private void gateCells(Link exit) {
        int sx = Math.abs(exit.dir.dz), sz = Math.abs(exit.dir.dx);
        for (int s = -1; s <= 1; s++) {
            for (int y = exit.y0 + 1; y <= exit.y0 + 4; y++) {
                P p = new P(exit.x(Layout.GATE) + sx * s, y, exit.z(Layout.GATE) + sz * s);
                gate.add(p);
                set(p.x(), p.y(), p.z(), "iron_bars");
            }
        }
    }

    // ---- наполнение ----

    /** Свободные проходы от дверей к центру: туда ничего не ставим. */
    private static boolean lane(Room r, int x, int z) {
        if (Math.abs(x - r.cx()) <= 1 && Math.abs(z - r.cz()) <= 1) {
            return true;
        }
        for (Dir d : r.doors) {
            if (d.dx != 0 && Math.abs(z - r.cz()) <= 1 && (x - r.cx()) * d.dx >= 0) {
                return true;
            }
            if (d.dz != 0 && Math.abs(x - r.cx()) <= 1 && (z - r.cz()) * d.dz >= 0) {
                return true;
            }
        }
        return false;
    }

    private boolean free(Room r, int x, int z) {
        return x > r.x0 && x < r.x1 && z > r.z0 && z < r.z1 && !lane(r, x, z)
                && empty(x, r.y + 1, z) && empty(x, r.y + 2, z) && solidFloor(x, r.y, z);
    }

    private void furnish(Marks m) {
        Room r = m.room;
        switch (r.kind) {
            case HALL -> pillars(r);
            case ARENA -> arena(r);
            case BRIDGE -> bridge(r);
            case POOL -> pool(r);
            case GALLERY -> gallery(m);
            case TRAP -> traps(m);
            case BOSS -> boss(r);
            case START -> campfire(r);
            case BONUS, SECRET -> treasure(m);
            case REST -> {
                for (int x = r.cx() - 3; x <= r.cx() + 3; x++) {
                    for (int z = r.cz() - 1; z <= r.cz() + 1; z++) {
                        set(x, r.y + 1, z, "red_carpet");
                    }
                }
            }
        }
        if (r.kind != Kind.REST && r.kind != Kind.BOSS) {
            decorate(r, r.leaf() ? 3 : (r.x1 - r.x0 + r.z1 - r.z0) / 3);
        }
        if (r.kind == Kind.START || r.kind == Kind.REST || r.leaf()) {
            return;
        }
        spots(m);
        if (r.kind != Kind.BOSS && rnd.nextInt(100) < 55) {
            chest(m);
        }
    }

    private void pillars(Room r) {
        for (int x = r.x0 + 3; x <= r.x1 - 3; x += 4) {
            for (int z = r.z0 + 3; z <= r.z1 - 3; z += 4) {
                if (lane(r, x, z)) {
                    continue;
                }
                int top = rnd.nextInt(5) == 0 ? r.y + 1 + rnd.nextInt(3) : r.y + r.h - 1;
                for (int y = r.y + 1; y <= top; y++) {
                    set(x, y, z, y == r.y + 1 || y == r.y + r.h - 1 ? theme.accent : theme.pillar);
                }
            }
        }
    }

    private void arena(Room r) {
        int rad = Math.min(r.x1 - r.x0, r.z1 - r.z0) / 2 - 2;
        for (int x = r.x0 + 1; x < r.x1; x++) {
            for (int z = r.z0 + 1; z < r.z1; z++) {
                double d = Math.hypot(x - r.cx(), z - r.cz());
                if (Math.abs(d - rad) < 0.6 || d < 1.2) {
                    set(x, r.y, z, theme.accent);
                }
            }
        }
        for (int x : new int[] { r.x0 + 2, r.x1 - 2 }) {
            for (int z : new int[] { r.z0 + 2, r.z1 - 2 }) {
                set(x, r.y + 1, z, theme.pillar);
                set(x, r.y + 2, z, theme.post());
                set(x, r.y + 3, z, theme.light);
            }
        }
    }

    private void bridge(Room r) {
        boolean water = theme == Theme.TEMPLE;
        for (int x = r.x0 + 1; x < r.x1; x++) {
            for (int z = r.z0 + 1; z < r.z1; z++) {
                boolean pit = x >= r.x0 + 2 && x <= r.x1 - 2 && z >= r.z0 + 2 && z <= r.z1 - 2 && !lane(r, x, z);
                for (int y = r.y - 3; y <= r.y; y++) {
                    if (pit) {
                        set(x, y, z, water ? "water" : "air");
                    } else if (y < r.y) {
                        set(x, y, z, any(theme.wall));
                    }
                }
                set(x, r.y - 4, z, water ? "prismarine" : theme == Theme.FORGE || rnd.nextInt(6) == 0 ? "magma_block" : "gravel");
            }
        }
        if (water) {
            return;
        }
        for (int x : new int[] { r.x0 + 2, r.x1 - 2 }) {
            for (int z : new int[] { r.z0 + 2, r.z1 - 2 }) {
                if (!lane(r, x, z)) {
                    String face = x == r.x0 + 2 ? "east" : "west";
                    for (int y = r.y - 3; y <= r.y; y++) {
                        set(x, y, z, "ladder[facing=" + face + "]");
                    }
                }
            }
        }
    }

    private void pool(Room r) {
        String liquid = theme == Theme.FORGE ? "lava" : "water";
        int rx = (r.x1 - r.x0) / 2 - 4, rz = (r.z1 - r.z0) / 2 - 4;
        for (int x = r.cx() - rx - 1; x <= r.cx() + rx + 1; x++) {
            for (int z = r.cz() - rz - 1; z <= r.cz() + rz + 1; z++) {
                if (lane(r, x, z)) {
                    continue;
                }
                if (Math.abs(x - r.cx()) > rx || Math.abs(z - r.cz()) > rz) {
                    set(x, r.y + 1, z, theme.slab());
                } else {
                    set(x, r.y, z, liquid);
                    set(x, r.y - 1, z, theme == Theme.TEMPLE && rnd.nextInt(5) == 0 ? "sea_lantern" : any(theme.floor));
                }
            }
        }
    }

    /** Балконы у стен без дверей: оттуда стреляют. */
    private void gallery(Marks m) {
        Room r = m.room;
        int h = r.y + 3;
        for (Dir d : Dir.values()) {
            if (r.doors.contains(d)) {
                continue;
            }
            boolean alongX = d.dz != 0;
            int from = (alongX ? r.x0 : r.z0) + 1, to = (alongX ? r.x1 : r.z1) - 1;
            for (int i = from; i <= to; i++) {
                for (int deep = 1; deep <= 2; deep++) {
                    int x = alongX ? i : (d == Dir.E ? r.x1 - deep : r.x0 + deep);
                    int z = alongX ? (d == Dir.S ? r.z1 - deep : r.z0 + deep) : i;
                    if (lane(r, x, z)) {
                        continue;
                    }
                    set(x, h, z, theme.slab() + "[type=top]");
                    if (deep == 2 && (i - from) % 4 == 2) {
                        for (int y = r.y + 1; y < h; y++) {
                            set(x, y, z, theme.pillar);
                        }
                    }
                    if (deep == 1 && Math.floorMod(i, 5) == 0 && m.mobs.size() < 4) {
                        m.mobs.add(new P(x, h + 1, z));
                    }
                }
            }
        }
    }

    private void traps(Marks m) {
        Room r = m.room;
        for (int x = r.x0 + 3; x <= r.x1 - 3; x++) {
            for (int z = r.z0 + 3; z <= r.z1 - 3; z++) {
                if (Math.floorMod(x - r.x0, 3) != 2 && Math.floorMod(z - r.z0, 3) != 2
                        && Math.floorMod((x - r.x0) / 3 + (z - r.z0) / 3, 2) == 0) {
                    set(x, r.y, z, "chiseled_tuff");
                    m.traps.add(new P(x, r.y + 1, z));
                }
            }
        }
    }

    private void boss(Room r) {
        for (int x = r.x0 + 1; x < r.x1; x++) {
            for (int z = r.z0 + 1; z < r.z1; z++) {
                double d = Math.hypot(x - r.cx(), z - r.cz());
                if (Math.abs(d - 8) < 0.6 || Math.abs(d - 4) < 0.6) {
                    set(x, r.y, z, theme.accent);
                }
            }
        }
        for (int[] o : new int[][] { { 7, 7 }, { -7, 7 }, { 7, -7 }, { -7, -7 } }) {
            for (int y = r.y + 1; y < r.y + r.h; y++) {
                set(r.cx() + o[0], y, r.cz() + o[1], y == r.y + 3 ? "shroomlight" : theme.pillar);
            }
        }
    }

    private void campfire(Room r) {
        set(r.cx() - 3, r.y + 1, r.cz() - 3, "campfire");
        set(r.cx() - 2, r.y + 1, r.cz() - 3, "spruce_stairs[facing=east]");
        set(r.cx() - 3, r.y + 1, r.cz() - 2, "spruce_stairs[facing=south]");
        set(r.cx() + 3, r.y + 1, r.cz() + 3, "barrel[facing=up]");
    }

    private void treasure(Marks m) {
        Room r = m.room;
        for (int x = r.cx() - 1; x <= r.cx() + 1; x++) {
            for (int z = r.cz() - 1; z <= r.cz() + 1; z++) {
                set(x, r.y, z, "gilded_blackstone");
            }
        }
        chest(m);
        chest(m);
        if (r.kind == Kind.SECRET) {
            chest(m);
        }
    }

    private void chest(Marks m) {
        Room r = m.room;
        List<int[]> places = new ArrayList<>();
        for (int x = r.x0 + 1; x < r.x1; x++) {
            for (int z = r.z0 + 1; z < r.z1; z++) {
                boolean wall = x == r.x0 + 1 || x == r.x1 - 1 || z == r.z0 + 1 || z == r.z1 - 1;
                if (wall && free(r, x, z)) {
                    places.add(new int[] { x, z });
                }
            }
        }
        if (places.isEmpty()) {
            return;
        }
        int[] p = places.get(rnd.nextInt(places.size()));
        String face = p[0] == r.x0 + 1 ? "east" : p[0] == r.x1 - 1 ? "west" : p[1] == r.z0 + 1 ? "south" : "north";
        set(p[0], r.y + 1, p[1], "chest[facing=" + face + "]");
        m.chests.add(new P(p[0], r.y + 1, p[1]));
    }

    private void spots(Marks m) {
        Room r = m.room;
        int want = r.kind == Kind.BOSS ? 6 : 3 + (r.x1 - r.x0) / 5;
        for (int tries = 0; tries < 300 && m.mobs.size() < want; tries++) {
            int x = r.x0 + 2 + rnd.nextInt(r.x1 - r.x0 - 3), z = r.z0 + 2 + rnd.nextInt(r.z1 - r.z0 - 3);
            boolean nearDoor = false;
            for (Dir d : r.doors) {
                nearDoor |= Math.abs(x - r.doorX(d)) + Math.abs(z - r.doorZ(d)) < 5;
            }
            if (!nearDoor && empty(x, r.y + 1, z) && empty(x, r.y + 2, z) && solidFloor(x, r.y, z)) {
                m.mobs.add(new P(x, r.y + 1, z));
            }
        }
    }

    // ---- мебель по темам ----

    private void decorate(Room r, int count) {
        for (int tries = 0, placed = 0; tries < 400 && placed < count; tries++) {
            int side = rnd.nextInt(4);
            int x = side == 0 ? r.x0 + 1 : side == 1 ? r.x1 - 1 : r.x0 + 1 + rnd.nextInt(r.x1 - r.x0 - 1);
            int z = side == 2 ? r.z0 + 1 : side == 3 ? r.z1 - 1 : r.z0 + 1 + rnd.nextInt(r.z1 - r.z0 - 1);
            if (!free(r, x, z)) {
                continue;
            }
            String toRoom = side == 0 ? "east" : side == 1 ? "west" : side == 2 ? "south" : "north";
            // шаг вглубь комнаты
            int ix = side == 0 ? 1 : side == 1 ? -1 : 0, iz = side == 2 ? 1 : side == 3 ? -1 : 0;
            prop(r, x, r.y + 1, z, ix, iz, toRoom);
            placed++;
        }
    }

    private void prop(Room r, int x, int y, int z, int ix, int iz, String toRoom) {
        int pick = rnd.nextInt(6);
        switch (theme) {
            case CRYPT -> {
                if (pick < 2 && free(r, x + ix, z + iz)) { // саркофаг
                    set(x, y, z, "chiseled_stone_bricks");
                    set(x + ix, y, z + iz, "stone_brick_slab");
                    set(x, y + 1, z, "candle[candles=" + (1 + rnd.nextInt(3)) + ",lit=true]");
                } else if (pick == 2) {
                    set(x, y, z, "bone_block");
                    set(x, y + 1, z, "skeleton_skull[rotation=" + rnd.nextInt(16) + "]");
                } else if (pick == 3) {
                    set(x, r.y + r.h - 1, z, "cobweb");
                    set(x, y, z, "cobweb");
                } else if (pick == 4) {
                    set(x, y, z, "mossy_stone_brick_wall");
                    set(x, y + 1, z, "soul_lantern");
                } else {
                    set(x, y, z, "decorated_pot");
                }
            }
            case MINE -> {
                if (pick < 2) { // крепь
                    for (int h = y; h < r.y + r.h - 1; h++) {
                        set(x, h, z, "spruce_fence");
                    }
                    set(x, r.y + r.h - 1, z, "spruce_planks");
                    set(x + ix, r.y + r.h - 1, z + iz, "spruce_planks");
                } else if (pick == 2) {
                    set(x, y, z, "barrel[facing=up]");
                    set(x, y + 1, z, "lantern");
                } else if (pick == 3) {
                    set(x, y, z, "rail");
                } else if (pick == 4) {
                    set(x, y, z, rnd.nextBoolean() ? "raw_iron_block" : "raw_copper_block");
                } else {
                    set(x, y, z, "crafting_table");
                }
            }
            case TEMPLE -> {
                if (pick < 2) {
                    set(x, y, z, "prismarine_wall");
                    set(x, y + 1, z, "sea_lantern");
                } else if (pick == 2) {
                    set(x, r.y, z, "water");
                } else if (pick == 3) {
                    set(x, y, z, "dark_prismarine_stairs[facing=" + toRoom + "]");
                } else if (pick == 4) {
                    set(x, y, z, "wet_sponge");
                } else {
                    set(x, r.y, z, "moss_block");
                    set(x, y, z, "moss_carpet");
                }
            }
            case LIBRARY -> {
                if (pick < 3) { // стеллаж вдоль стены
                    int height = 2 + rnd.nextInt(3);
                    for (int i = -1; i <= 1; i++) {
                        int bx = x + (ix == 0 ? i : 0), bz = z + (iz == 0 ? i : 0);
                        if (free(r, bx, bz)) {
                            for (int h = 0; h < height; h++) {
                                set(bx, y + h, bz, "bookshelf");
                            }
                        }
                    }
                } else if (pick == 3) {
                    set(x, y, z, "lectern[facing=" + toRoom + "]");
                } else if (pick == 4 && free(r, x + ix, z + iz)) { // стол со стулом
                    set(x + ix, y, z + iz, "dark_oak_fence");
                    set(x + ix, y + 1, z + iz, "dark_oak_pressure_plate");
                    set(x, y, z, "dark_oak_stairs[facing=" + opposite(toRoom) + "]");
                } else {
                    set(x, y, z, "bookshelf");
                    set(x, y + 1, z, "candle[candles=3,lit=true]");
                }
            }
            case FORGE -> {
                if (pick == 0) {
                    set(x, y, z, "blast_furnace[facing=" + toRoom + ",lit=true]");
                    for (int h = y + 1; h < r.y + r.h; h++) {
                        set(x, h, z, "polished_blackstone_brick_wall");
                    }
                } else if (pick == 1) {
                    set(x, y, z, "anvil[facing=" + (ix == 0 ? "east" : "north") + "]");
                } else if (pick == 2) {
                    set(x, y, z, "lava_cauldron");
                } else if (pick == 3) {
                    set(x, y, z, "smithing_table");
                } else if (pick == 4) {
                    set(x, r.y, z, "magma_block");
                    set(x, r.y + r.h - 1, z, "iron_chain");
                    set(x, r.y + r.h - 2, z, "iron_chain");
                } else {
                    set(x, y, z, "raw_gold_block");
                }
            }
        }
    }

    private static String opposite(String f) {
        return switch (f) {
            case "north" -> "south";
            case "south" -> "north";
            case "east" -> "west";
            default -> "east";
        };
    }
}
