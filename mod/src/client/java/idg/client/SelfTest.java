package idg.client;

import idg.InfDungeon;
import idg.gen.Layout;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Relative;
import net.minecraft.world.level.GameType;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** Проверка без участия человека: -Didg.shots=папка. Обходит хаб и комнаты, делает снимки и закрывает игру. */
final class SelfTest {

    private record Step(int delay, Runnable action) {
    }

    private static final List<Step> STEPS = new ArrayList<>();
    private static int timer, next;
    private static File dir;

    private SelfTest() {
    }

    static void register(String folder) {
        dir = new File(folder);
        plan();
        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            if (mc.player == null || mc.getSingleplayerServer() == null || next >= STEPS.size()) {
                return;
            }
            if (++timer >= STEPS.get(next).delay) {
                timer = 0;
                STEPS.get(next++).action.run();
            }
        });
    }

    private static void server(java.util.function.Consumer<ServerPlayer> action) {
        var server = Minecraft.getInstance().getSingleplayerServer();
        server.execute(() -> action.accept(server.getPlayerList().getPlayers().getFirst()));
    }

    private static void look(ServerPlayer p, double x, double y, double z, float yaw, float pitch) {
        p.setGameMode(GameType.SPECTATOR);
        p.teleportTo(p.level().getServer().overworld(), x, y, z, Set.<Relative>of(), yaw, pitch, true);
    }

    private static void shot(String name) {
        Minecraft mc = Minecraft.getInstance();
        Screenshot.grab(dir, name + ".png", mc.gameRenderer.mainRenderTarget(), 1, c -> InfDungeon.LOG.info("[test] {}", c.getString()));
    }

    private static void plan() {
        add(200, () -> shot("00_hub_first_person"));
        add(20, () -> server(p -> look(p, -12, 108, -10, -50, 25)));
        add(60, () -> shot("01_hub"));
        add(10, () -> server(InfDungeon::debugRun));
        add(100, () -> shot("02_start"));
        // обходим комнаты первых восьми групп: по разу каждый вид
        List<String> seen = new ArrayList<>();
        for (int g = 0; g < 8; g++) {
            final int group = g;
            for (int i = 0; i < 9; i++) {
                final int room = i;
                add(1, () -> server(p -> {
                    Layout.Room r = InfDungeon.debugRoom(group, room);
                    if (r == null) {
                        return;
                    }
                    String key = InfDungeon.debugTheme(group) + "_" + r.kind;
                    if (seen.contains(key)) {
                        return;
                    }
                    seen.add(key);
                    look(p, r.x0 + 1.5, r.y + r.h - 1.5, r.z0 + 1.5, -45, 28);
                    pending = "g" + group + "_" + key;
                }));
                add(30, () -> {
                    if (pending != null) {
                        shot(pending);
                        pending = null;
                    }
                });
            }
            add(5, () -> server(p -> InfDungeon.debugOpen()));
        }
        play();
        add(40, () -> Minecraft.getInstance().stop());
    }

    /** Игровой цикл: комнаты, ключ, ворота, босс, магазин, смерть. */
    private static void play() {
        add(20, () -> server(InfDungeon::debugRun));
        for (int g = 0; g < 4; g++) {
            final int group = g;
            for (int i = 0; i < 9; i++) {
                final int room = i;
                add(2, () -> server(p -> {
                    Layout.Room r = InfDungeon.debugRoom(group, room);
                    if (r != null) {
                        p.setGameMode(GameType.ADVENTURE);
                        p.addEffect(new MobEffectInstance(MobEffects.RESISTANCE, 2000, 4));
                        p.teleportTo(p.level().getServer().overworld(), r.cx() + 0.5, r.y + 1, r.cz() + 0.5, Set.<Relative>of(), -90, 10, true);
                    }
                }));
                add(25, () -> {
                    if (group >= 2 && room < 2) {
                        shot("play_g" + group + "_" + room);
                    }
                    report("group " + group + " room " + room);
                });
                add(2, () -> server(p -> InfDungeon.debugAction("kill", p)));
                add(15, () -> report("after kill"));
            }
            if (g < 2) {
                add(5, () -> server(p -> {
                    InfDungeon.debugAction("key", p);
                    InfDungeon.debugAction("gate", p);
                }));
                add(20, () -> report("after gate " + group));
            }
        }
        add(10, () -> server(p -> InfDungeon.debugAction("exit", p)));
        add(60, () -> report("after exit"));
        add(10, () -> server(InfDungeon::debugRun));
        add(40, () -> server(p -> {
            p.removeAllEffects();
            InfDungeon.debugAction("die", p);
        }));
        add(60, () -> report("after death"));
        add(10, () -> shot("play_hub_after"));
    }

    private static void report(String when) {
        server(p -> InfDungeon.LOG.info("[check] {}: {} hp={}", when, InfDungeon.debugState(), p.getHealth()));
    }

    private static volatile String pending;

    private static void add(int wait, Runnable action) {
        STEPS.add(new Step(wait, action));
    }
}
