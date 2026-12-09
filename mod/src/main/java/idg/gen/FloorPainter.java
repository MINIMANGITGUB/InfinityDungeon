package idg.gen;

import idg.gen.Floor.Cell;
import idg.gen.Floor.Door;
import idg.gen.Floor.Piece;
import idg.gen.Floor.Type;
import idg.gen.Painter.P;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * Превращает план этажа в блоки по меркам из мира «Постройки»: клетка 9x9 со стенами (стена по линии сетки общая для
 * соседей, внутри 7), стены высотой 5 без потолка, проход 2x3, коридоры шириной 6, пол из полированного андезита.
 */
public final class FloorPainter {

    private static final int S = 8, H = 5;
    private static final String WALL = "stone_bricks", FLOOR = "polished_andesite", TRIM = "chiseled_stone_bricks";
    private static final String[] AWAY = { "west", "east", "north", "south" };

    public final Map<P, String> blocks = new LinkedHashMap<>();
    /** Где появляется игрок и в какую сторону смотрит. */
    public final P entry;
    public final float entryYaw;
    /** Углы клетки с лестницей: спустившийся сюда уходит на следующий этаж. */
    public final P stairsFrom, stairsTo;

    private final Floor floor;
    private final Random rnd;
    private final int ox, y, oz;

    public FloorPainter(Floor floor, Random rnd, int ox, int y, int oz) {
        this.floor = floor;
        this.rnd = rnd;
        this.ox = ox;
        this.y = y;
        this.oz = oz;
        floorsAndWalls();
        for (Door d : floor.doors) {
            door(d);
        }
        for (Piece p : floor.pieces) {
            furnish(p);
        }
        Cell c = floor.pieces.getFirst().cells.getFirst();
        entry = new P(ox + c.x() * S + 4, y + 1, oz + c.y() * S + 4);
        float yaw = 0;
        for (Door d : floor.doors) {
            if (d.a().equals(c)) {
                int dx = d.b().x() - c.x(), dz = d.b().y() - c.y();
                yaw = dx == 1 ? -90 : dx == -1 ? 90 : dz == 1 ? 0 : 180;
            }
        }
        entryYaw = yaw;
        Piece stairs = floor.pieces.stream().filter(p -> p.type == Type.STAIRS).findFirst().orElseThrow();
        Cell s = stairs.cells.getFirst();
        stairs(s);
        stairsFrom = new P(ox + s.x() * S, y - 4, oz + s.y() * S);
        stairsTo = new P(ox + s.x() * S + S, y, oz + s.y() * S + S);
    }

    private void set(int x, int h, int z, String state) {
        blocks.put(new P(ox + x, y + h, oz + z), state);
    }

    private boolean empty(int x, int h, int z) {
        String s = blocks.get(new P(ox + x, y + h, oz + z));
        return s == null || s.equals("air");
    }

    // ---- основа ----

    /** Заготовка, которой принадлежит столбец блоков, или null, если там стена или пустота. */
    private Piece pieceAt(int x, int z) {
        int cx = Math.floorDiv(x, S), cz = Math.floorDiv(z, S), ix = Math.floorMod(x, S), iz = Math.floorMod(z, S);
        Cell cell = new Cell(cx, cz);
        Piece here = floor.map.get(cell);
        if (here == null) {
            return null;
        }
        // коридор уже клетки на блок: стена сдвинута внутрь с западной или северной глухой стороны
        if (here.type == Type.CORRIDOR && ((ix == 1 && blind(cell, 1)) || (iz == 1 && blind(cell, 3)))) {
            return null;
        }
        if (ix > 0 && iz > 0) {
            return here;
        }
        if (ix == 0 && iz > 0) {
            return joined(here, cell, new Cell(cx - 1, cz)) ? here : null;
        }
        if (iz == 0 && ix > 0) {
            return joined(here, cell, new Cell(cx, cz - 1)) ? here : null;
        }
        // перекрёсток линий открыт, только если все четыре клетки из одной заготовки
        boolean all = here.type != Type.MAZE && floor.map.get(new Cell(cx - 1, cz)) == here
                && floor.map.get(new Cell(cx, cz - 1)) == here && floor.map.get(new Cell(cx - 1, cz - 1)) == here;
        return all ? here : null;
    }

    private boolean joined(Piece p, Cell a, Cell b) {
        return floor.map.get(b) == p && (p.type != Type.MAZE || floor.maze.contains(java.util.Set.of(a, b)));
    }

    /** Глухая ли сторона клетки: 0 восток, 1 запад, 2 юг, 3 север. */
    private boolean blind(Cell c, int side) {
        Cell n = c.add(Floor.DIRS[side]);
        if (joined(floor.map.get(c), c, n)) {
            return false;
        }
        for (Door d : floor.doors) {
            if ((d.a().equals(c) && d.b().equals(n)) || (d.a().equals(n) && d.b().equals(c))) {
                return false;
            }
        }
        return true;
    }

    private void floorsAndWalls() {
        int max = Floor.SIZE * S;
        for (int x = 0; x <= max; x++) {
            for (int z = 0; z <= max; z++) {
                if (pieceAt(x, z) != null) {
                    set(x, -1, z, "stone");
                    set(x, 0, z, FLOOR);
                    for (int h = 1; h <= H; h++) {
                        set(x, h, z, "air");
                    }
                    continue;
                }
                boolean near = false;
                for (int dx = -1; dx <= 1; dx++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        near |= pieceAt(x + dx, z + dz) != null;
                    }
                }
                if (near) {
                    for (int h = 0; h <= H; h++) {
                        set(x, h, z, WALL);
                    }
                }
            }
        }
    }

    /** Проём 2 в ширину и 3 в высоту. */
    private void door(Door d) {
        boolean alongZ = d.a().x() != d.b().x();
        int line = alongZ ? Math.max(d.a().x(), d.b().x()) * S : Math.max(d.a().y(), d.b().y()) * S;
        int base = alongZ ? d.a().y() * S : d.a().x() * S;
        for (int i = 3; i <= 4; i++) {
            int x = alongZ ? line : base + i, z = alongZ ? base + i : line;
            set(x, 0, z, FLOOR);
            for (int h = 1; h <= 3; h++) {
                set(x, h, z, "air");
            }
            // пометки замков над проёмом
            if (d.lock() != 0) {
                set(x, 4, z, d.lock() == 1 ? "gold_block" : "red_wool");
            }
        }
    }

    // ---- наполнение ----

    /** Клетка внутри блоков: i и j от 1 до 7. */
    private int bx(Cell c, int i) {
        return c.x() * S + i;
    }

    private int bz(Cell c, int j) {
        return c.y() * S + j;
    }

    /** Блок у стены side, в позиции along вдоль неё (1..7). */
    private int[] atWall(Cell c, int side, int along) {
        int low = floor.map.get(c).type == Type.CORRIDOR ? 2 : 1;
        return switch (side) {
            case 0 -> new int[] { bx(c, 7), bz(c, along) };
            case 1 -> new int[] { bx(c, low), bz(c, along) };
            case 2 -> new int[] { bx(c, along), bz(c, 7) };
            default -> new int[] { bx(c, along), bz(c, low) };
        };
    }

    private void torch(Cell c, int side) {
        int[] p = atWall(c, side, 4);
        if (empty(p[0], 3, p[1])) {
            set(p[0], 3, p[1], "wall_torch[facing=" + AWAY[side] + "]");
        }
    }

    private void furnish(Piece p) {
        if (p.type == Type.STAIRS) {
            return;
        }
        // колонны на внутренних перекрёстках и пилястры там, где внутренняя линия упирается в стену
        if (p.type != Type.MAZE && p.type != Type.CORRIDOR) {
            for (Cell c : p.cells) {
                int x = c.x() * S, z = c.y() * S;
                if (pieceAt(x, z) == p) {
                    column(x, z);
                }
                if (pieceAt(x, z + 1) == p && pieceAt(x, z) == null) {
                    column(x, z + 1);
                }
                if (pieceAt(x + 1, z) == p && pieceAt(x, z) == null) {
                    column(x + 1, z);
                }
            }
        }
        int n = 0;
        for (Cell c : p.cells) {
            boolean lit = false;
            for (int side = 0; side < 4; side++) {
                if (blind(c, side) && (!lit || rnd.nextInt(3) == 0)) {
                    torch(c, side);
                    lit = true;
                }
            }
            switch (p.name) {
                case "Склеп" -> sarcophagus(c);
                case "Библиотека" -> library(c, n);
                case "Гробница" -> {
                    if (n == p.cells.size() / 2) {
                        dais(c);
                    } else if (n % 2 == 0) {
                        brazier(c);
                    }
                }
                case "Собор" -> cathedral(c, n);
                case "Катакомбы" -> catacombs(c, n);
                case "Караульня" -> guardroom(c, n);
                case "Сокровищница" -> treasure(c);
                default -> {
                }
            }
            n++;
        }
    }

    private void column(int x, int z) {
        for (int h = 1; h <= H; h++) {
            set(x, h, z, h == 1 || h == H ? TRIM : WALL);
        }
    }

    private void sarcophagus(Cell c) {
        for (int i = 3; i <= 4; i++) {
            for (int j = 3; j <= 5; j++) {
                set(bx(c, i), 1, bz(c, j), j == 3 ? TRIM : "smooth_stone_slab");
            }
        }
        if (rnd.nextBoolean()) {
            set(bx(c, 3), 2, bz(c, 3), "candle[candles=3,lit=true]");
        }
    }

    private void library(Cell c, int n) {
        for (int i = 3; i <= 5; i++) {
            for (int h = 1; h <= 3; h++) {
                set(bx(c, i), h, bz(c, 5), "bookshelf");
            }
        }
        set(bx(c, 3), 4, bz(c, 5), "lantern");
        // шкафы вдоль дальней стены
        if (blind(c, 3)) {
            for (int i = 1; i <= 7; i++) {
                for (int h = 1; h <= 2; h++) {
                    if (empty(bx(c, i), h, bz(c, 1))) {
                        set(bx(c, i), h, bz(c, 1), "bookshelf");
                    }
                }
            }
        } else if (n % 2 == 0) {
            set(bx(c, 4), 1, bz(c, 2), "lectern[facing=south]");
        }
    }

    private void dais(Cell c) {
        for (int i = 1; i <= 7; i++) {
            for (int j = 1; j <= 7; j++) {
                boolean rim = i == 1 || i == 7 || j == 1 || j == 7;
                if (rim) {
                    String face = j == 1 ? "south" : j == 7 ? "north" : i == 1 ? "east" : "west";
                    set(bx(c, i), 1, bz(c, j), "stone_brick_stairs[facing=" + face + "]");
                } else {
                    set(bx(c, i), 1, bz(c, j), WALL);
                    if (i >= 3 && i <= 5 && j >= 3 && j <= 5) {
                        set(bx(c, i), 2, bz(c, j), j == 3 ? TRIM : "smooth_stone_slab");
                    }
                }
            }
        }
    }

    private void brazier(Cell c) {
        set(bx(c, 4), 1, bz(c, 4), "stone_brick_wall");
        set(bx(c, 4), 2, bz(c, 4), "campfire");
    }

    private void cathedral(Cell c, int n) {
        for (int i = 1; i <= 7; i++) {
            for (int j = 3; j <= 4; j++) {
                set(bx(c, i), 1, bz(c, j), "red_carpet");
            }
        }
        if (n % 2 == 0) {
            for (int i : new int[] { 2, 6 }) {
                set(bx(c, i), 1, bz(c, 2), "spruce_stairs[facing=south]");
                set(bx(c, i), 1, bz(c, 5), "spruce_stairs[facing=north]");
            }
        }
        if (blind(c, 3)) {
            set(bx(c, 2), 4, bz(c, 1), "red_wall_banner[facing=south]");
            set(bx(c, 6), 4, bz(c, 1), "red_wall_banner[facing=south]");
        }
    }

    private void catacombs(Cell c, int n) {
        for (int side = 0; side < 4; side++) {
            if (!blind(c, side)) {
                continue;
            }
            for (int along : new int[] { 1, 7 }) {
                int[] p = atWall(c, side, along);
                if (empty(p[0], 1, p[1])) {
                    set(p[0], 1, p[1], "bone_block");
                    if (rnd.nextBoolean()) {
                        set(p[0], 2, p[1], "skeleton_skull[rotation=" + rnd.nextInt(16) + "]");
                    }
                }
            }
        }
        if (n % 2 == 0) {
            sarcophagus(c);
        }
    }

    private void guardroom(Cell c, int n) {
        for (int side : new int[] { 1, 3, 0 }) {
            if (blind(c, side)) {
                int[] a = atWall(c, side, 1);
                set(a[0], 1, a[1], "barrel[facing=up]");
                if (rnd.nextBoolean()) {
                    set(a[0], 2, a[1], "barrel[facing=up]");
                }
                break;
            }
        }
        if (n == 0) {
            for (int i = 2; i <= 3; i++) {
                set(bx(c, i), 1, bz(c, 5), "oak_slab[type=top]");
                set(bx(c, i), 1, bz(c, 6), "spruce_stairs[facing=south]");
            }
            set(bx(c, 2), 2, bz(c, 5), "candle[candles=2,lit=true]");
        }
    }

    private void treasure(Cell c) {
        for (int i = 2; i <= 6; i++) {
            for (int j = 2; j <= 6; j++) {
                set(bx(c, i), 1, bz(c, j), "red_carpet");
            }
        }
        set(bx(c, 4), 1, bz(c, 4), "chest[facing=south]");
    }

    /** Ступени вниз от двери: три шага и тёмная площадка. */
    private void stairs(Cell c) {
        Door door = floor.doors.stream().filter(d -> d.b().equals(c)).findFirst().orElseThrow();
        int dx = door.b().x() - door.a().x(), dz = door.b().y() - door.a().y();
        String face = dx == 1 ? "west" : dx == -1 ? "east" : dz == 1 ? "north" : "south";
        for (int depth = 1; depth <= 7; depth++) {
            for (int across = 1; across <= 6; across++) {
                int i = dx == 1 ? depth : dx == -1 ? 8 - depth : across;
                int j = dz == 1 ? depth : dz == -1 ? 8 - depth : across;
                // крайние ряды образуют стенки проёма
                if (across == 1 || across == 6) {
                    for (int h = -4; h < 0; h++) {
                        set(bx(c, i), h, bz(c, j), WALL);
                    }
                    continue;
                }
                int down = Math.max(0, Math.min(3, depth - 2));
                for (int h = 0; h > -down; h--) {
                    set(bx(c, i), h, bz(c, j), "air");
                }
                String step = down == 0 ? FLOOR : depth <= 5 ? "stone_brick_stairs[facing=" + face + "]" : WALL;
                set(bx(c, i), -down, bz(c, j), step);
                set(bx(c, i), -down - 1, bz(c, j), WALL);
            }
        }
        for (int side = 0; side < 4; side++) {
            if (blind(c, side)) {
                torch(c, side);
            }
        }
    }

    public List<String> names() {
        return floor.pieces.stream().map(p -> p.name).filter(n -> !n.isEmpty()).toList();
    }
}
