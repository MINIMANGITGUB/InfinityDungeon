package idg;

import idg.gen.Floor;
import idg.gen.FloorPainter;
import idg.gen.Painter.P;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;

import java.util.Random;

/** Прогулка по этажу без мобов, чтобы посмотреть планировку. Спуск по лестнице строит следующий этаж. */
final class Walk {

    private static int number;
    private static FloorPainter current;
    private static ServerPlayer walker;
    private static final Random RANDOM = new Random();

    private Walk() {
    }

    static void start(ServerPlayer player) {
        ServerLevel level = (ServerLevel) player.level();
        boolean labyrinth = number % 2 == 1;
        Floor floor = Floor.generate(RANDOM.nextLong(), labyrinth);
        current = new FloorPainter(floor, RANDOM, number * 200, 100, -2000 - RANDOM.nextInt(50) * 200);
        current.blocks.forEach((p, s) -> Mc.set(level, Mc.pos(p), s));
        current.blocks.forEach((p, s) -> {
            if (Mc.connectable(s)) {
                Mc.connect(level, Mc.pos(p));
            }
        });
        number++;
        walker = player;
        player.setGameMode(GameType.CREATIVE);
        P at = current.entry;
        Mc.teleport(player, level, at.x(), at.y(), at.z(), current.entryYaw);
        Mc.say(player, "§6Этаж " + number + (labyrinth ? " с лабиринтом" : "") + ": §7" + String.join(", ", current.names()));
        Mc.say(player, "§7Мобов нет, режим творческий. Лестница вниз ведёт на новый этаж.");
    }

    static void stop() {
        current = null;
        walker = null;
    }

    static void tick() {
        if (current == null || walker.isRemoved()) {
            return;
        }
        P a = current.stairsFrom, b = current.stairsTo;
        if (walker.getY() < b.y() - 1.2 && walker.getY() > a.y() && walker.getX() > a.x() && walker.getX() < b.x()
                && walker.getZ() > a.z() && walker.getZ() < b.z()) {
            start(walker);
        }
    }
}
