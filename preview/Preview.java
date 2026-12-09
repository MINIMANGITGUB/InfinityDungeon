import javax.imageio.ImageIO;
import java.awt.*;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.io.*;
import java.util.*;
import java.util.List;
import java.util.zip.ZipFile;

/**
 * Изометрические картинки комнат из Rooms.java. Текстуры берутся по очереди из переданных архивов:
 * java Preview.java <папка для картинок> <ресурспак.zip> <programmer_art.zip> <клиент.jar>
 */
public class Preview {

    static final int W = 20, H = 10, V = 22;
    static final List<ZipFile> PACKS = new ArrayList<>();
    static final Map<String, BufferedImage> TEXTURES = new HashMap<>(), SHADED = new HashMap<>();

    public static void main(String[] args) throws Exception {
        File out = new File(args[0]);
        out.mkdirs();
        for (int i = 1; i < args.length; i++) {
            PACKS.add(new ZipFile(args[i]));
        }
        for (Rooms.Room r : Rooms.all()) {
            ImageIO.write(render(r), "png", new File(out, r.file + ".png"));
            System.out.println(r.file);
        }
    }

    static BufferedImage texture(String name) {
        return TEXTURES.computeIfAbsent(name, n -> {
            try {
                for (ZipFile z : PACKS) {
                    var e = z.getEntry("assets/minecraft/textures/block/" + n + ".png");
                    if (e != null) {
                        BufferedImage img = ImageIO.read(z.getInputStream(e));
                        BufferedImage copy = new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB);
                        copy.getGraphics().drawImage(img, 0, 0, 16, 16, 0, 0, img.getWidth(), img.getWidth(), null);
                        return copy;
                    }
                }
            } catch (IOException ex) {
                throw new UncheckedIOException(ex);
            }
            throw new IllegalStateException("нет текстуры " + n);
        });
    }

    /** Копия текстуры с освещением: level 0..32 яркость, warm 0..8 теплота от огня. */
    static BufferedImage shaded(String name, int level, int warm) {
        return SHADED.computeIfAbsent(name + ":" + level + ":" + warm, k -> {
            BufferedImage src = texture(name), img = new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB);
            float l = level / 24f, w = warm / 8f;
            for (int x = 0; x < 16; x++) {
                for (int y = 0; y < 16; y++) {
                    int c = src.getRGB(x, y);
                    int r = clamp(((c >> 16) & 255) * l * (1 + 0.28f * w));
                    int g = clamp(((c >> 8) & 255) * l * (1 + 0.03f * w));
                    int b = clamp((c & 255) * l * (1 - 0.25f * w));
                    img.setRGB(x, y, (c & 0xff000000) | r << 16 | g << 8 | b);
                }
            }
            return img;
        });
    }

    static int clamp(float v) {
        return Math.max(0, Math.min(255, Math.round(v)));
    }

    /** Часть блока в шестнадцатых долях. */
    record Box(float x0, float y0, float z0, float x1, float y1, float z1, String side, String top, boolean glow) {
        static Box of(float x0, float y0, float z0, float x1, float y1, float z1, String tex) {
            return new Box(x0, y0, z0, x1, y1, z1, tex, tex, false);
        }
    }

    static String prop(String state, String key, String def) {
        int i = state.indexOf(key + "=");
        if (i < 0) {
            return def;
        }
        int j = i + key.length() + 1, e = j;
        while (e < state.length() && state.charAt(e) != ',' && state.charAt(e) != ']') {
            e++;
        }
        return state.substring(j, e);
    }

    static List<Box> shape(String state) {
        String id = state.contains("[") ? state.substring(0, state.indexOf('[')) : state;
        List<Box> b = new ArrayList<>();
        if (id.equals("air")) {
            return b;
        }
        String material = id.startsWith("stone_brick") ? "stone_bricks" : id.startsWith("spruce") ? "spruce_planks"
                : id.startsWith("oak") ? "oak_planks" : id.startsWith("smooth_stone") ? "smooth_stone" : id;
        if (id.endsWith("_slab")) {
            boolean top = prop(state, "type", "bottom").equals("top");
            b.add(Box.of(0, top ? 8 : 0, 0, 16, top ? 16 : 8, 16, material));
        } else if (id.endsWith("_stairs")) {
            boolean top = prop(state, "half", "bottom").equals("top");
            String f = prop(state, "facing", "north");
            Box base = Box.of(0, top ? 8 : 0, 0, 16, top ? 16 : 8, 16, material);
            float y0 = top ? 0 : 8, y1 = top ? 8 : 16;
            Box step = switch (f) {
                case "north" -> Box.of(0, y0, 0, 16, y1, 8, material);
                case "south" -> Box.of(0, y0, 8, 16, y1, 16, material);
                case "west" -> Box.of(0, y0, 0, 8, y1, 16, material);
                default -> Box.of(8, y0, 0, 16, y1, 16, material);
            };
            b.add(top ? step : base);
            b.add(top ? base : step);
        } else if (id.endsWith("_wall")) {
            b.add(Box.of(4, 0, 4, 12, 16, 12, material));
        } else if (id.endsWith("_carpet")) {
            b.add(Box.of(0, 0, 0, 16, 1, 16, "red_wool"));
        } else if (id.equals("red_wall_banner")) {
            boolean south = prop(state, "facing", "south").equals("south");
            b.add(south ? Box.of(2, -22, 0, 14, 16, 2, "red_wool") : Box.of(0, -22, 2, 2, 16, 14, "red_wool"));
        } else if (id.equals("wall_torch")) {
            boolean south = prop(state, "facing", "south").equals("south");
            float x = south ? 7 : 1, z = south ? 1 : 7;
            b.add(Box.of(x, 2, z, x + 2, 11, z + 2, "oak_planks"));
            b.add(new Box(x - 1, 11, z - 1, x + 3, 15, z + 3, "glowstone", "glowstone", true));
        } else if (id.equals("campfire")) {
            b.add(Box.of(1, 0, 1, 15, 4, 15, "cobblestone"));
            b.add(new Box(4, 4, 4, 12, 10, 12, "glowstone", "glowstone", true));
            b.add(new Box(6, 10, 6, 10, 14, 10, "glowstone", "glowstone", true));
        } else if (id.equals("lantern")) {
            b.add(Box.of(5, 0, 5, 11, 2, 11, "cobblestone"));
            b.add(new Box(5, 2, 5, 11, 8, 11, "glowstone", "glowstone", true));
        } else if (id.equals("candle")) {
            for (int[] c : new int[][] { { 5, 5, 6 }, { 9, 7, 8 }, { 6, 10, 5 } }) {
                b.add(Box.of(c[0], 0, c[1], c[0] + 2, c[2], c[1] + 2, "sandstone_top"));
                b.add(new Box(c[0], c[2], c[1], c[0] + 2, c[2] + 2, c[1] + 2, "glowstone", "glowstone", true));
            }
        } else if (id.equals("iron_bars")) {
            for (int i = 1; i < 16; i += 5) {
                b.add(Box.of(7, 0, i, 9, 16, i + 2, "anvil"));
            }
            b.add(Box.of(7, 13, 0, 9, 15, 16, "anvil"));
        } else if (id.equals("skeleton_skull")) {
            b.add(Box.of(4, 0, 4, 12, 8, 12, "bone_block_top"));
        } else if (id.equals("chest")) {
            b.add(Box.of(1, 0, 1, 15, 10, 15, "oak_planks"));
            b.add(Box.of(1, 11, 1, 15, 14, 15, "oak_planks"));
            b.add(Box.of(1, 10, 1, 15, 11, 15, "anvil"));
        } else if (id.equals("barrel")) {
            b.add(new Box(0, 0, 0, 16, 16, 16, "barrel_side", "barrel_top", false));
        } else if (id.equals("bookshelf")) {
            b.add(new Box(0, 0, 0, 16, 16, 16, "bookshelf", "oak_planks", false));
        } else if (id.equals("bone_block")) {
            b.add(new Box(0, 0, 0, 16, 16, 16, "bone_block_side", "bone_block_top", false));
        } else if (id.equals("lectern")) {
            b.add(Box.of(2, 0, 2, 14, 2, 14, "oak_planks"));
            b.add(Box.of(5, 2, 5, 11, 12, 11, "oak_planks"));
            b.add(new Box(1, 12, 3, 15, 15, 13, "oak_planks", "bookshelf", false));
        } else {
            b.add(Box.of(0, 0, 0, 16, 16, 16, material));
        }
        return b;
    }

    static boolean light(String s) {
        return s.startsWith("wall_torch") || s.equals("campfire") || s.equals("lantern") || s.equals("candle");
    }

    static BufferedImage render(Rooms.Room room) {
        var blocks = room.blocks;
        List<float[]> lights = new ArrayList<>();
        int minX = 999, maxX = -999, minZ = 999, maxZ = -999, maxY = 0;
        for (var e : blocks.entrySet()) {
            var p = e.getKey();
            minX = Math.min(minX, p.x());
            maxX = Math.max(maxX, p.x());
            minZ = Math.min(minZ, p.z());
            maxZ = Math.max(maxZ, p.z());
            maxY = Math.max(maxY, p.y());
            if (light(e.getValue())) {
                float power = e.getValue().equals("candle") ? 0.4f : e.getValue().equals("campfire") ? 1f : 0.8f;
                lights.add(new float[] { p.x() + 0.5f, p.y() + 0.7f, p.z() + 0.5f, power });
            }
        }
        int left = (minX - maxZ - 1) * W, right = (maxX - minZ + 1) * W;
        int top = (minX + minZ) * H - (maxY + 1) * V, bottom = (maxX + maxZ + 2) * H + V;
        int margin = 30;
        BufferedImage img = new BufferedImage(right - left + 2 * margin, bottom - top + 2 * margin, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setColor(new Color(10, 9, 11));
        g.fillRect(0, 0, img.getWidth(), img.getHeight());
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
        g.translate(margin - left, margin - top);

        var order = new ArrayList<>(blocks.keySet());
        order.sort(Comparator.comparingInt((Rooms.Pos p) -> p.x() + p.y() + p.z()).thenComparingInt(p -> p.y()));
        for (var p : order) {
            for (Box b : shape(blocks.get(p))) {
                float x0 = p.x() + b.x0 / 16, x1 = p.x() + b.x1 / 16, y0 = p.y() + b.y0 / 16, y1 = p.y() + b.y1 / 16,
                        z0 = p.z() + b.z0 / 16, z1 = p.z() + b.z1 / 16;
                float cx = (x0 + x1) / 2, cy = (y0 + y1) / 2, cz = (z0 + z1) / 2;
                float sum = 0;
                for (float[] l : lights) {
                    double d = Math.sqrt((l[0] - cx) * (l[0] - cx) + (l[1] - cy) * (l[1] - cy) + (l[2] - cz) * (l[2] - cz));
                    sum += (float) (l[3] * Math.pow(Math.max(0, 1 - d / 9), 1.5));
                }
                sum = Math.min(sum, 1);
                float base = 0.52f + 0.72f * sum;
                int warm = Math.round(Math.min(1, sum * 1.4f) * 8);
                // верх, левая грань (+z), правая грань (+x)
                face(g, b, b.top, level(b, base, 1f), warm, x0, y1, z0, x1, y1, z0, x0, y1, z1, b.x0, b.z0, b.x1, b.z1);
                face(g, b, b.side, level(b, base, 0.76f), warm, x0, y1, z1, x1, y1, z1, x0, y0, z1, b.x0, 16 - b.y1, b.x1, 16 - b.y0);
                face(g, b, b.side, level(b, base, 0.56f), warm, x1, y1, z1, x1, y1, z0, x1, y0, z1, 16 - b.z1, 16 - b.y1, 16 - b.z0, 16 - b.y0);
            }
        }
        g.setTransform(new AffineTransform());
        g.setColor(new Color(220, 210, 190));
        g.setFont(new Font("Dialog", Font.BOLD, 22));
        g.drawString(room.title, 16, 30);
        g.dispose();
        return img;
    }

    static int level(Box b, float base, float side) {
        return b.glow ? 30 : Math.min(32, Math.round(base * side * 24));
    }

    /** Параллелограмм: (a) начало, (u) конец по горизонтали текстуры, (v) конец по вертикали. */
    static void face(Graphics2D g, Box box, String tex, int level, int warm, float ax, float ay, float az, float ux, float uy, float uz,
                     float vx, float vy, float vz, float tx0, float ty0, float tx1, float ty1) {
        double px = (ax - az) * W, py = (ax + az) * H - ay * V;
        double qx = (ux - uz) * W, qy = (ux + uz) * H - uy * V;
        double rx = (vx - vz) * W, ry = (vx + vz) * H - vy * V;
        int u0 = Math.floorMod((int) tx0, 16), v0 = Math.floorMod((int) ty0, 16);
        int tw = Math.max(1, Math.min(16 - u0, Math.round(tx1 - tx0))), th = Math.max(1, Math.min(16 - v0, Math.round(ty1 - ty0)));
        BufferedImage part = shaded(tex, level, box.glow ? 8 : warm).getSubimage(u0, v0, tw, th);
        AffineTransform t = new AffineTransform((qx - px) / tw, (qy - py) / tw, (rx - px) / th, (ry - py) / th, px, py);
        // чуть шире грани, чтобы не было щелей между блоками
        t.translate(-0.02 * tw, -0.02 * th);
        t.scale(1.045, 1.045);
        g.drawImage(part, t, null);
    }
}
