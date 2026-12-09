import javax.imageio.ImageIO;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.File;
import java.util.*;
import java.util.List;

/**
 * Генератор этажа из заготовок: залы, коридоры, лабиринт, запертые части, лестница вниз.
 * Клетка плана = 7x7 блоков. Запуск: java Floor.java <папка для картинок>
 */
public class Floor {

    static final int SIZE = 20;
    static final int[][] DIRS = { { 1, 0 }, { -1, 0 }, { 0, 1 }, { 0, -1 } };

    record Cell(int x, int y) {
        Cell add(int[] d) {
            return new Cell(x + d[0], y + d[1]);
        }
    }

    // заготовки: X занята, точка пустая, строки через /
    static final String[] HALLS = { "XX/XX", "XX/XX/XX", "XXX/XXX/XXX", "XXX/XXX/.X.", "X./XX/XX" };
    static final String[] CORRIDORS = { "XX", "X./XX", "X./XX/.X", "X./XX/X.", "XX/.X/.X", "XXX/.X./.X." };

    enum Type { ENTRY, HALL, CORRIDOR, MAZE, ROOM, STAIRS }

    static final class Piece {
        final Type type;
        final List<Cell> cells;
        String name = "";

        Piece(Type type, List<Cell> cells) {
            this.type = type;
            this.cells = cells;
        }
    }

    /** Проход между двумя соседними клетками разных заготовок; lock: 0 открыт, 1 золотой замок, 2 красный. */
    record Door(Cell a, Cell b, int lock) {
    }

    final Random rnd;
    final Map<Cell, Piece> map = new HashMap<>();
    final List<Piece> pieces = new ArrayList<>();
    final List<Door> doors = new ArrayList<>();
    /** Открытые стенки внутри лабиринта. */
    final Set<Set<Cell>> maze = new HashSet<>();
    final Map<Cell, Integer> keys = new HashMap<>();

    Floor(Random rnd) {
        this.rnd = rnd;
    }

    /** Как в Diablo: не получилось разместить всё нужное, строим заново. */
    static Floor generate(long seed, boolean labyrinth) {
        Random rnd = new Random(seed);
        while (true) {
            Floor f = new Floor(rnd);
            if (f.build(labyrinth) && f.solvable()) {
                return f;
            }
        }
    }

    boolean build(boolean labyrinth) {
        Cell first = new Cell(1 + rnd.nextInt(3), 4 + rnd.nextInt(SIZE - 8));
        Piece at = new Piece(Type.ENTRY, List.of(first));
        put(at);
        List<Piece> path = new ArrayList<>(List.of(at));
        int halls = labyrinth ? 3 : 5;
        for (int i = 0; i < halls; i++) {
            at = attach(at, Type.CORRIDOR, pick(CORRIDORS), first, 0);
            if (at == null) {
                return false;
            }
            path.add(at);
            boolean isMaze = labyrinth && i == 1;
            at = isMaze ? attach(at, Type.MAZE, rect(6, 6), first, 0) : attach(at, Type.HALL, pick(HALLS), first, i == halls - 1 ? 1 : 0);
            if (at == null) {
                return false;
            }
            path.add(at);
            if (isMaze) {
                carve(at);
            }
        }
        Piece stairs = attach(at, Type.STAIRS, "X", first, 0);
        if (stairs == null) {
            return false;
        }
        // золотой замок стоит перед последним залом: ключ прячем в тупике до него
        if (!keyBranch(path.subList(1, path.size() - 1), 1)) {
            return false;
        }
        // боковая сокровищница под красным замком и ключ от неё в другом тупике
        List<Piece> before = path.subList(1, path.size() - 1);
        Piece vault = null;
        for (int t = 0; t < 20 && vault == null; t++) {
            vault = attach(before.get(rnd.nextInt(before.size())), Type.ROOM, "XX/XX", null, 2);
        }
        if (vault == null || !keyBranch(before, 2)) {
            return false;
        }
        vault.name = "Сокровищница";
        // пустые тупики, чтобы было где свернуть не туда
        for (int i = 0, made = 0; i < 30 && made < (labyrinth ? 2 : 4); i++) {
            Piece from = path.get(1 + rnd.nextInt(path.size() - 2));
            Piece c = attach(from, Type.CORRIDOR, pick(CORRIDORS), null, 0);
            if (c != null) {
                made++;
                if (rnd.nextBoolean()) {
                    attach(c, Type.ROOM, rnd.nextBoolean() ? "X" : "XX", null, 0);
                }
            }
        }
        name();
        return true;
    }

    boolean keyBranch(List<Piece> from, int key) {
        for (int t = 0; t < 30; t++) {
            Piece c = attach(from.get(rnd.nextInt(Math.max(1, from.size() - 2))), Type.CORRIDOR, pick(CORRIDORS), null, 0);
            if (c == null) {
                continue;
            }
            Piece room = attach(c, Type.ROOM, "XX/XX", null, 0);
            if (room == null) {
                room = attach(c, Type.ROOM, "X", null, 0);
            }
            if (room != null) {
                room.name = "Караульня";
                keys.put(room.cells.get(rnd.nextInt(room.cells.size())), key);
                return true;
            }
        }
        return false;
    }

    String pick(String[] shapes) {
        return shapes[rnd.nextInt(shapes.length)];
    }

    static String rect(int w, int h) {
        return String.join("/", Collections.nCopies(h, "X".repeat(w)));
    }

    void put(Piece p) {
        pieces.add(p);
        p.cells.forEach(c -> map.put(c, p));
    }

    /** Все повороты и отражения заготовки. */
    static List<List<Cell>> orientations(String shape) {
        List<Cell> base = new ArrayList<>();
        String[] rows = shape.split("/");
        for (int y = 0; y < rows.length; y++) {
            for (int x = 0; x < rows[y].length(); x++) {
                if (rows[y].charAt(x) == 'X') {
                    base.add(new Cell(x, y));
                }
            }
        }
        List<List<Cell>> all = new ArrayList<>();
        for (int t = 0; t < 8; t++) {
            List<Cell> o = new ArrayList<>();
            for (Cell c : base) {
                int x = (t & 4) != 0 ? -c.x : c.x, y = c.y;
                for (int r = 0; r < (t & 3); r++) {
                    int nx = -y;
                    y = x;
                    x = nx;
                }
                o.add(new Cell(x, y));
            }
            all.add(o);
        }
        return all;
    }

    /**
     * Пристраивает заготовку к parent так, чтобы они соприкасались только дверью. Если задан away, из нескольких мест
     * берётся самое дальнее от него: основной путь тянется от входа.
     */
    Piece attach(Piece parent, Type type, String shape, Cell away, int lock) {
        record Option(List<Cell> cells, Door door) {
        }
        List<Option> options = new ArrayList<>();
        List<List<Cell>> turns = orientations(shape);
        for (Cell c : parent.cells) {
            for (int[] d : DIRS) {
                Cell t = c.add(d);
                if (map.containsKey(t)) {
                    continue;
                }
                for (List<Cell> o : turns) {
                    for (Cell k : o) {
                        List<Cell> cells = o.stream().map(q -> new Cell(q.x - k.x + t.x, q.y - k.y + t.y)).toList();
                        if (fits(cells, t, c)) {
                            options.add(new Option(cells, new Door(c, t, lock)));
                        }
                    }
                }
            }
        }
        if (options.isEmpty()) {
            return null;
        }
        Option best = options.get(rnd.nextInt(options.size()));
        if (away != null) {
            for (int i = 0; i < 3; i++) {
                Option o = options.get(rnd.nextInt(options.size()));
                if (far(o.cells, away) > far(best.cells, away)) {
                    best = o;
                }
            }
        }
        Piece p = new Piece(type, best.cells);
        put(p);
        doors.add(best.door);
        return p;
    }

    static double far(List<Cell> cells, Cell from) {
        return cells.stream().mapToDouble(c -> Math.hypot(c.x - from.x, c.y - from.y)).average().orElse(0);
    }

    boolean fits(List<Cell> cells, Cell entry, Cell parent) {
        for (Cell c : cells) {
            if (c.x < 0 || c.y < 0 || c.x >= SIZE || c.y >= SIZE || map.containsKey(c)) {
                return false;
            }
            for (int[] d : DIRS) {
                Cell n = c.add(d);
                if (map.containsKey(n) && !(c.equals(entry) && n.equals(parent))) {
                    return false;
                }
            }
        }
        return true;
    }

    /** Лабиринт: обход в глубину плюс несколько лишних проходов, чтобы были петли. */
    void carve(Piece p) {
        Set<Cell> seen = new HashSet<>();
        Deque<Cell> stack = new ArrayDeque<>();
        stack.push(p.cells.getFirst());
        seen.add(stack.peek());
        while (!stack.isEmpty()) {
            Cell c = stack.peek();
            List<Cell> next = new ArrayList<>();
            for (int[] d : DIRS) {
                Cell n = c.add(d);
                if (map.get(n) == p && !seen.contains(n)) {
                    next.add(n);
                }
            }
            if (next.isEmpty()) {
                stack.pop();
                continue;
            }
            Cell n = next.get(rnd.nextInt(next.size()));
            maze.add(Set.of(c, n));
            seen.add(n);
            stack.push(n);
        }
        for (int i = 0; i < 3; i++) {
            Cell c = p.cells.get(rnd.nextInt(p.cells.size()));
            Cell n = c.add(DIRS[rnd.nextInt(4)]);
            if (map.get(n) == p) {
                maze.add(Set.of(c, n));
            }
        }
        p.name = "Лабиринт";
    }

    void name() {
        List<String> big = new ArrayList<>(List.of("Библиотека", "Гробница", "Собор"));
        List<String> mid = new ArrayList<>(List.of("Склеп", "Катакомбы"));
        Collections.shuffle(big, rnd);
        Collections.shuffle(mid, rnd);
        int b = 0, m = 0;
        for (Piece p : pieces) {
            if (p.type == Type.HALL) {
                p.name = p.cells.size() >= 6 ? big.get(b++ % big.size()) : mid.get(m++ % mid.size());
            }
        }
    }

    boolean open(Cell a, Cell b, int have) {
        Piece pa = map.get(a), pb = map.get(b);
        if (pa == null || pb == null) {
            return false;
        }
        if (pa == pb) {
            return pa.type != Type.MAZE || maze.contains(Set.of(a, b));
        }
        for (Door d : doors) {
            if ((d.a.equals(a) && d.b.equals(b)) || (d.a.equals(b) && d.b.equals(a))) {
                return d.lock == 0 || (have & (1 << d.lock)) != 0;
            }
        }
        return false;
    }

    /** Проверка: с подобранными по пути ключами доступна каждая клетка. */
    boolean solvable() {
        int have = 0;
        while (true) {
            Set<Cell> seen = new HashSet<>();
            Deque<Cell> queue = new ArrayDeque<>(pieces.getFirst().cells);
            seen.addAll(queue);
            int found = have;
            while (!queue.isEmpty()) {
                Cell c = queue.poll();
                found |= keys.containsKey(c) ? 1 << keys.get(c) : 0;
                for (int[] d : DIRS) {
                    Cell n = c.add(d);
                    if (!seen.contains(n) && open(c, n, have)) {
                        seen.add(n);
                        queue.add(n);
                    }
                }
            }
            if (found == have) {
                return seen.size() == map.size();
            }
            have = found;
        }
    }

    // ---- картинка ----

    static final int CELL = 34, LEFT = 24, TOP = 56;
    static final Color GOLD = new Color(240, 180, 0), RED_LOCK = new Color(150, 60, 200);

    BufferedImage render(String title) {
        int minX = map.keySet().stream().mapToInt(Cell::x).min().orElse(0), maxX = map.keySet().stream().mapToInt(Cell::x).max().orElse(0);
        int minY = map.keySet().stream().mapToInt(Cell::y).min().orElse(0), maxY = map.keySet().stream().mapToInt(Cell::y).max().orElse(0);
        int w = Math.max(620, (maxX - minX + 1) * CELL + 2 * LEFT), h = (maxY - minY + 1) * CELL + TOP + 76;
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, w, h);
        g.setColor(Color.BLACK);
        g.setFont(new Font("Dialog", Font.BOLD, 20));
        g.drawString(title, LEFT, 32);
        g.translate(LEFT - minX * CELL, TOP - minY * CELL);
        for (var e : map.entrySet()) {
            Cell c = e.getKey();
            g.setColor(switch (e.getValue().type) {
                case ENTRY -> new Color(70, 220, 20);
                case STAIRS -> new Color(235, 20, 20);
                case CORRIDOR -> new Color(64, 64, 64);
                case MAZE -> new Color(96, 96, 112);
                case HALL -> new Color(128, 128, 128);
                case ROOM -> new Color(150, 140, 125);
            });
            g.fillRect(c.x * CELL, c.y * CELL, CELL, CELL);
        }
        // стены: между разными заготовками и внутри лабиринта
        g.setStroke(new BasicStroke(3));
        g.setColor(Color.BLACK);
        for (Cell c : map.keySet()) {
            for (int[] d : DIRS) {
                if (!open(c, c.add(d), 6)) {
                    edge(g, c, d);
                }
            }
        }
        // замки
        g.setStroke(new BasicStroke(8));
        for (Door door : doors) {
            if (door.lock != 0) {
                g.setColor(door.lock == 1 ? GOLD : RED_LOCK);
                edge(g, door.a, new int[] { door.b.x - door.a.x, door.b.y - door.a.y });
            }
        }
        g.setFont(new Font("Dialog", Font.BOLD, 13));
        for (var k : keys.entrySet()) {
            g.setColor(k.getValue() == 1 ? GOLD : RED_LOCK);
            int x = k.getKey().x * CELL + 7, y = k.getKey().y * CELL + 7;
            g.fillOval(x, y, 20, 20);
            g.setColor(Color.WHITE);
            g.drawString("К", x + 6, y + 15);
        }
        for (Piece p : pieces) {
            if (p.name.isEmpty() || p.name.equals("Караульня")) {
                continue;
            }
            double cx = p.cells.stream().mapToInt(Cell::x).average().orElse(0), cy = p.cells.stream().mapToInt(Cell::y).average().orElse(0);
            int tx = (int) ((cx + 0.5) * CELL) - g.getFontMetrics().stringWidth(p.name) / 2, ty = (int) ((cy + 0.5) * CELL) + 5;
            g.setColor(Color.BLACK);
            g.drawString(p.name, tx + 1, ty + 1);
            g.setColor(Color.WHITE);
            g.drawString(p.name, tx, ty);
        }
        g.translate(minX * CELL - LEFT, minY * CELL - TOP);
        g.setFont(new Font("Dialog", Font.PLAIN, 14));
        g.setColor(Color.BLACK);
        g.drawString("зелёный: вход   красный: лестница вниз   тёмный: коридоры   серый: залы", LEFT, h - 42);
        g.drawString("жёлтая черта и К: замок на пути и его ключ   фиолетовые: сокровищница и ключ", LEFT, h - 20);
        g.dispose();
        return img;
    }

    static void edge(Graphics2D g, Cell c, int[] d) {
        int x = c.x * CELL, y = c.y * CELL;
        if (d[0] == 1) {
            g.drawLine(x + CELL, y, x + CELL, y + CELL);
        } else if (d[0] == -1) {
            g.drawLine(x, y, x, y + CELL);
        } else if (d[1] == 1) {
            g.drawLine(x, y + CELL, x + CELL, y + CELL);
        } else {
            g.drawLine(x, y, x + CELL, y);
        }
    }

    public static void main(String[] args) throws Exception {
        File out = new File(args[0]);
        out.mkdirs();
        for (int i = 0; i < 2000; i++) {
            if (!generate(i, i % 2 == 0).solvable()) {
                throw new IllegalStateException("непроходимый этаж " + i);
            }
        }
        System.out.println("2000 этажей проходимы");
        ImageIO.write(generate(11, false).render("Этаж 1: залы и коридоры"), "png", new File(out, "floor_halls.png"));
        ImageIO.write(generate(24, true).render("Этаж 2: с лабиринтом"), "png", new File(out, "floor_maze.png"));
        ImageIO.write(generate(37, false).render("Этаж 3: ещё один вариант"), "png", new File(out, "floor_halls2.png"));
    }
}
