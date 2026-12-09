package idg;

import idg.gen.Layout;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.commands.Commands;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.gamerules.GameRules;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Точка входа. Соло: один игрок, один забег. */
public final class InfDungeon implements ModInitializer {

    public static final Logger LOG = LoggerFactory.getLogger("infdungeon");
    /** Имя мира, в котором работает режим. Другие миры мод не трогает. */
    public static final String WORLD_NAME = "Infinity Dungeon";

    private static Profile profile;
    private static Run run;
    private static boolean active;
    private static int ticks, labelsIn;
    private static ServerPlayer leaving;
    private static boolean died;

    @Override
    public void onInitialize() {
        ServerLifecycleEvents.SERVER_STARTED.register(InfDungeon::start);
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            if (run != null) {
                finish(false);
            }
            active = false;
        });
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
            if (active) {
                server.execute(() -> {
                    toHub(handler.getPlayer());
                    if (Boolean.getBoolean("idg.walk")) {
                        Walk.start(handler.getPlayer());
                    }
                });
            }
        });
        ServerTickEvents.END_SERVER_TICK.register(InfDungeon::tick);
        UseBlockCallback.EVENT.register((player, world, hand, hit) -> {
            if (!active || hand != InteractionHand.MAIN_HAND || !(player instanceof ServerPlayer p)) {
                return InteractionResult.PASS;
            }
            boolean ours = run != null ? run.use(hit.getBlockPos()) : Hub.use(p, hit.getBlockPos(), profile);
            return ours ? InteractionResult.SUCCESS : InteractionResult.PASS;
        });
        ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> {
            if (run != null) {
                run.killed(entity);
            }
        });
        // вместо экрана смерти: возврат в хаб с половиной монет
        ServerLivingEntityEvents.ALLOW_DEATH.register((entity, source, amount) -> {
            if (active && run != null && entity == run.player) {
                run.player.setHealth(run.player.getMaxHealth());
                leave(run.player, true);
                return false;
            }
            return true;
        });
        CommandRegistrationCallback.EVENT.register((dispatcher, registry, environment) -> dispatcher.register(Commands.literal("idg")
                .then(Commands.literal("hub").executes(c -> {
                    leave(c.getSource().getPlayerOrException(), false);
                    return 1;
                }))
                .then(Commands.literal("run").executes(c -> {
                    begin(c.getSource().getPlayerOrException());
                    return 1;
                }))
                .then(Commands.literal("floor").executes(c -> {
                    Walk.start(c.getSource().getPlayerOrException());
                    return 1;
                }))
                .then(Commands.literal("open").executes(c -> {
                    if (run != null) {
                        run.forceOpen();
                    }
                    return 1;
                }))));
    }

    private static void start(MinecraftServer server) {
        Walk.stop();
        active = server.getWorldData().getLevelName().equals(WORLD_NAME);
        run = null;
        leaving = null;
        if (!active) {
            return;
        }
        profile = new Profile(server);
        GameRules rules = server.getGameRules();
        for (var rule : java.util.List.of(GameRules.ADVANCE_TIME, GameRules.ADVANCE_WEATHER, GameRules.SPAWN_MOBS, GameRules.SPAWN_MONSTERS,
                GameRules.SPAWN_PHANTOMS, GameRules.SPAWN_PATROLS, GameRules.SPAWN_WANDERING_TRADERS, GameRules.MOB_GRIEFING,
                GameRules.MOB_DROPS, GameRules.BLOCK_DROPS, GameRules.SHOW_ADVANCEMENT_MESSAGES)) {
            rules.set(rule, false, server);
        }
        rules.set(GameRules.KEEP_INVENTORY, true, server);
        ServerLevel level = server.overworld();
        Mc.command(level, "time set midnight");
        Mc.command(level, "weather clear");
        Hub.build(level);
        LOG.info("Хаб построен");
    }

    private static void tick(MinecraftServer server) {
        if (!active) {
            return;
        }
        ticks++;
        Walk.tick();
        if (leaving != null) {
            ServerPlayer p = leaving;
            Walk.stop();
            leaving = null;
            finish(died);
            toHub(p);
        }
        if (labelsIn > 0 && --labelsIn == 0) {
            Hub.labels(server.overworld(), profile);
        }
        for (ServerPlayer p : server.getPlayerList().getPlayers()) {
            if (ticks % 40 == 0) {
                p.getFoodData().setSaturation(Math.max(p.getFoodData().getSaturationLevel(), 1));
            }
            if (run == null && Hub.inPortal(p)) {
                Walk.stop();
                begin(p);
            }
        }
        if (run != null) {
            run.tick();
        } else if (ticks % 5 == 0) {
            Hub.particles(server.overworld());
        }
    }

    /** Возврат откладывается на конец тика: его вызывают из середины игровой логики. */
    static void leave(ServerPlayer player, boolean death) {
        leaving = player;
        died = death;
    }

    static void begin(ServerPlayer player) {
        if (run != null) {
            finish(false);
        }
        prepare(player);
        run = new Run(player, profile);
    }

    private static void finish(boolean death) {
        if (run == null) {
            return;
        }
        int earned = death ? run.coins / 2 : run.coins;
        int level = run.current + 1;
        run.close();
        profile.coins += earned;
        profile.save();
        Mc.say(run.player, (death ? "§cТы пал на уровне " : "§aЗабег окончен на уровне ") + level + ". §6Монет получено: " + earned);
        run.player.getInventory().clearContent();
        run = null;
    }

    private static void prepare(ServerPlayer player) {
        player.setGameMode(GameType.ADVENTURE);
        var health = player.getAttribute(Attributes.MAX_HEALTH);
        health.setBaseValue(20 + 2 * profile.health);
        player.setHealth(player.getMaxHealth());
        player.getFoodData().setFoodLevel(20);
        player.clearFire();
    }

    private static void toHub(ServerPlayer player) {
        ServerLevel level = player.level().getServer().overworld();
        prepare(player);
        player.removeAllEffects();
        if (run == null) {
            player.getInventory().clearContent();
        }
        player.addEffect(new MobEffectInstance(MobEffects.NIGHT_VISION, 20 * 5, 0, false, false));
        Mc.teleport(player, level, -2.5, Hub.Y + 1, 0.5, -90);
        labelsIn = 40;
    }

    // ---- для проверки из клиента ----

    public static void debugRun(ServerPlayer player) {
        begin(player);
    }

    public static void debugOpen() {
        if (run != null) {
            run.forceOpen();
        }
    }

    public static Layout.Room debugRoom(int group, int room) {
        return run == null || room >= run.rooms(group).size() ? null : run.rooms(group).get(room);
    }

    public static int debugRooms(int group) {
        return run == null ? 0 : run.rooms(group).size();
    }

    public static String debugTheme(int group) {
        return run == null ? "" : run.theme(group).name();
    }

    public static String debugState() {
        return run == null ? "hub coins=" + profile.coins : run.debugState();
    }

    public static void debugAction(String what, ServerPlayer player) {
        switch (what) {
            case "kill" -> Mc.command(player.level().getServer().overworld(), "kill @e[tag=idg_mob]");
            case "die" -> player.hurtServer(player.level().getServer().overworld(), player.damageSources().genericKill(), 10000);
            case "key" -> run.debugTakeKey();
            case "gate" -> run.debugGate();
            case "exit" -> run.debugShopExit();
            default -> {
            }
        }
    }
}
