package idg.gen;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * План подземелья без привязки к Minecraft. Данж растёт на восток группами комнат: все комнаты группы лежат не западнее
 * её первой комнаты, а коридор выхода тянется восточнее самой дальней, поэтому следующая группа не наезжает на предыдущие.
 */
public final class Layout {

    public enum Kind { START, HALL, ARENA, BRIDGE, POOL, GALLERY, TRAP, BONUS, SECRET, BOSS, REST }

    public enum Type { NORMAL, BOSS, REST }

    public enum Dir {
        N(0, -1), S(0, 1), E(1, 0), W(-1, 0);

        public final int dx, dz;

        Dir(int dx, int dz) {
            this.dx = dx;
            this.dz = dz;
        }

        public Dir opposite() {
            return switch (this) {
                case N -> S;
                case S -> N;
                case E -> W;
                case W -> E;
            };
        }
    }

    public static final class Room {
        public final Kind kind;
        public final int x0, z0, x1, z1, y, h;
        public final List<Dir> doors = new ArrayList<>();

        Room(Kind kind, int x0, int z0, int w, int d, int y, int h) {
            this.kind = kind;
            this.x0 = x0;
            this.z0 = z0;
            this.x1 = x0 + w - 1;
            this.z1 = z0 + d - 1;
            this.y = y;
            this.h = h;
        }

        public int cx() {
            return (x0 + x1) / 2;
        }

        public int cz() {
            return (z0 + z1) / 2;
        }

        public int doorX(Dir d) {
            return d == Dir.E ? x1 : d == Dir.W ? x0 : cx();
        }

        public int doorZ(Dir d) {
            return d == Dir.S ? z1 : d == Dir.N ? z0 : cz();
        }

        public boolean leaf() {
            return kind == Kind.BONUS || kind == Kind.SECRET;
        }
    }

    /** Коридор: клетки 1..len от двери комнаты from в сторону dir; пол меняется с y0 на y1. */
    public static final class Link {
        public final Room from;
        public final Dir dir;
        public final int len, y0, y1;
        public boolean secret;

        Link(Room from, Dir dir, int len, int y0, int y1) {
            this.from = from;
            this.dir = dir;
            this.len = len;
            this.y0 = y0;
            this.y1 = y1;
        }

        public int x(int k) {
            return from.doorX(dir) + dir.dx * k;
        }

        public int z(int k) {
            return from.doorZ(dir) + dir.dz * k;
        }
    }

    public static final class Group {
        public final int index;
        public final Type type;
        public final List<Room> rooms = new ArrayList<>();
        public final List<Link> links = new ArrayList<>();
        /** Коридор к следующей группе; запертые ворота стоят на клетке GATE. */
        public Link exit;

        Group(int index, Type type) {
            this.index = index;
            this.type = type;
        }
    }

    public static final int EXIT_LEN = 5;
    public static final int GATE = 3;

    private Layout() {
    }

    public static Type typeOf(int index) {
        return switch (index % 4) {
            case 2 -> Type.BOSS;
            case 3 -> Type.REST;
            default -> Type.NORMAL;
        };
    }

    /** Следующая группа. previous == null для самой первой, тогда она начинается в точке (x, y, z). */
    public static Group next(Group previous, int x, int y, int z, Random rnd) {
        int index = previous == null ? 0 : previous.index + 1;
        Group g = new Group(index, typeOf(index));
        int west = x, midZ = z, floor = y;
        if (previous != null) {
            west = previous.exit.x(previous.exit.len + 1);
            midZ = previous.exit.z(previous.exit.len + 1);
            floor = previous.exit.y1;
        }
        switch (g.type) {
            case NORMAL -> normal(g, previous == null, west, floor, midZ, rnd);
            case BOSS -> {
                Room hall = new Room(Kind.HALL, west, midZ - 4, 9, 9, floor, 6);
                g.rooms.add(hall);
                Link link = new Link(hall, Dir.E, 5, floor, floor);
                connect(g, link, new Room(Kind.BOSS, link.x(link.len + 1), midZ - 12, 25, 25, floor, 11));
            }
            case REST -> g.rooms.add(new Room(Kind.REST, west, midZ - 7, 17, 15, floor, 7));
        }
        if (previous != null) {
            g.rooms.getFirst().doors.add(Dir.W);
        }
        Room last = g.rooms.getFirst();
        int east = last.x1;
        for (Room r : g.rooms) {
            east = Math.max(east, r.x1);
            if (!r.leaf() && !r.doors.contains(Dir.E) && (r.x1 > last.x1 || last.doors.contains(Dir.E))) {
                last = r;
            }
        }
        g.exit = new Link(last, Dir.E, EXIT_LEN + (east - last.x1), last.y, last.y);
        last.doors.add(Dir.E);
        return g;
    }

    private static void normal(Group g, boolean first, int west, int floor, int midZ, Random rnd) {
        Room start;
        if (first) {
            start = new Room(Kind.START, west, midZ - 5, 11, 11, floor, 6);
        } else {
            int w = odd(rnd, 13, 19), d = odd(rnd, 13, 19);
            start = new Room(randomCombat(rnd), west, midZ - d / 2, w, d, floor, 6 + rnd.nextInt(4));
        }
        g.rooms.add(start);
        int main = 3 + rnd.nextInt(3) + Math.min(2, g.index / 4);
        for (int tries = 0; g.rooms.size() < main && tries < 400; tries++) {
            attach(g, west, null, rnd);
        }
        for (int tries = 0; tries < 200 && !attach(g, west, Kind.BONUS, rnd); tries++) {
        }
        if (rnd.nextInt(3) > 0) {
            for (int tries = 0; tries < 200 && !attach(g, west, Kind.SECRET, rnd); tries++) {
            }
        }
    }

    private static Kind randomCombat(Random rnd) {
        Kind[] kinds = { Kind.HALL, Kind.ARENA, Kind.BRIDGE, Kind.POOL, Kind.GALLERY, Kind.TRAP };
        return kinds[rnd.nextInt(kinds.length)];
    }

    private static int odd(Random rnd, int min, int max) {
        return min + 2 * rnd.nextInt((max - min) / 2 + 1);
    }

    private static boolean attach(Group g, int west, Kind leaf, Random rnd) {
        Room from = g.rooms.get(rnd.nextInt(g.rooms.size()));
        if (from.leaf()) {
            return false;
        }
        Dir[] dirs = { Dir.E, Dir.E, Dir.N, Dir.S };
        Dir dir = dirs[rnd.nextInt(dirs.length)];
        // тупики с наградой не ставим на восток: восток нужен основному пути и выходу
        if (from.doors.contains(dir) || (leaf != null && dir == Dir.E)) {
            return false;
        }
        int len = leaf == Kind.SECRET ? 3 : rnd.nextBoolean() ? 7 : 3 + rnd.nextInt(3);
        int dy = len == 7 ? (rnd.nextInt(3) - 1) * 3 : 0;
        if (from.y + dy < 70 || from.y + dy > 160) {
            dy = 0;
        }
        int w = 9, d = 9, h = 5;
        Kind kind = leaf;
        if (leaf == null) {
            kind = randomCombat(rnd);
            w = odd(rnd, 13, 21);
            d = odd(rnd, 13, 21);
            h = 6 + rnd.nextInt(4);
        }
        Link link = new Link(from, dir, len, from.y, from.y + dy);
        link.secret = leaf == Kind.SECRET;
        int px = link.x(len + 1), pz = link.z(len + 1);
        int x0 = dir == Dir.E ? px : px - w / 2;
        int z0 = dir == Dir.S ? pz : dir == Dir.N ? pz - d + 1 : pz - d / 2;
        Room room = new Room(kind, x0, z0, w, d, from.y + dy, h);
        if (room.x0 < west) {
            return false;
        }
        for (Room other : g.rooms) {
            if (room.x0 <= other.x1 + 2 && room.x1 >= other.x0 - 2 && room.z0 <= other.z1 + 2 && room.z1 >= other.z0 - 2) {
                return false;
            }
            if (other != from && crosses(link, other)) {
                return false;
            }
        }
        for (Link l : g.links) {
            if (crosses(l, room) || touches(l, link)) {
                return false;
            }
        }
        connect(g, link, room);
        return true;
    }

    private static boolean crosses(Link link, Room room) {
        for (int k = 1; k <= link.len; k++) {
            if (link.x(k) >= room.x0 - 2 && link.x(k) <= room.x1 + 2 && link.z(k) >= room.z0 - 2 && link.z(k) <= room.z1 + 2) {
                return true;
            }
        }
        return false;
    }

    private static boolean touches(Link a, Link b) {
        for (int i = 1; i <= a.len; i++) {
            for (int j = 1; j <= b.len; j++) {
                if (Math.abs(a.x(i) - b.x(j)) <= 4 && Math.abs(a.z(i) - b.z(j)) <= 4) {
                    return true;
                }
            }
        }
        return false;
    }

    private static void connect(Group g, Link link, Room room) {
        link.from.doors.add(link.dir);
        room.doors.add(link.dir.opposite());
        g.links.add(link);
        g.rooms.add(room);
    }
}
