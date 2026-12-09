package idg;

import idg.gen.Layout;
import idg.gen.Layout.Kind;
import idg.gen.Layout.Room;
import idg.gen.Painter;
import idg.gen.Painter.Marks;
import idg.gen.Painter.P;
import idg.gen.Theme;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerBossEvent;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.BossEvent;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.phys.AABB;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

/**
 * Один забег. Группы комнат строятся на одну вперёд: пока игрок в текущей, следующая порциями ставится за запертыми
 * воротами. В обычной группе ворота открывает ключ, у босса они открываются после победы.
 */
final class Run {

    private static final String KEY = "tripwire_hook[custom_name=\"Ключ от ворот\",enchantment_glint_override=true]";
    private static final int BLOCKS_PER_TICK = 6000;

    private final class Zone {
        final Marks marks;
        final Part part;
        final List<UUID> mobs = new ArrayList<>();
        boolean entered, locked;

        Zone(Part part, Marks marks) {
            this.part = part;
            this.marks = marks;
        }
    }

    private final class Part {
        final Layout.Group group;
        final Theme theme;
        final Painter painter;
        final List<Zone> zones = new ArrayList<>();
        Zone keyZone;
        boolean keyInChest, open, built;

        Part(Layout.Group group) {
            this.group = group;
            this.theme = themes.get((group.index / 4) % themes.size());
            this.painter = new Painter(group, theme, rnd);
            for (Marks m : painter.rooms) {
                zones.add(new Zone(this, m));
            }
        }
    }

    private record Offer(String title, int cost, Runnable buy) {
    }

    private record Job(Part part, Iterator<Map.Entry<P, String>> blocks) {
    }

    final ServerPlayer player;
    private final ServerLevel level;
    private final Profile profile;
    private final Random rnd = new Random();
    private final List<Theme> themes = new ArrayList<>(Arrays.asList(Theme.values()));
    private final List<Part> parts = new ArrayList<>();
    private final ArrayDeque<Job> building = new ArrayDeque<>();
    private final Map<BlockPos, Offer> offers = new HashMap<>();
    private final Map<BlockPos, Zone> mimics = new HashMap<>();

    /** Номер группы, в которой сейчас игрок: растёт с каждыми открытыми воротами. */
    int current;
    int coins;
    private int ticks, sharpness, armor;
    private ServerBossEvent bossBar;
    private LivingEntity boss;
    private Zone bossZone;
    private int bossStage;

    Run(ServerPlayer player, Profile profile) {
        this.player = player;
        this.level = (ServerLevel) player.level();
        this.profile = profile;
        Collections.shuffle(themes, rnd);
        int z = 1000 + profile.runs * 800;
        profile.runs++;
        profile.save();
        parts.add(new Part(Layout.next(null, 0, 100, z, rnd)));
        queue(parts.getFirst());
        build(Integer.MAX_VALUE);
        addNext();
        kit();
        Room start = parts.getFirst().group.rooms.getFirst();
        Mc.teleport(player, level, start.cx() + 0.5, start.y + 1, start.cz() + 0.5, -90);
        Mc.say(player, "§6Этаж: " + parts.getFirst().theme.title + ". §7Найди ключ и открой ворота.");
    }

    private void kit() {
        player.getInventory().clearContent();
        player.removeAllEffects();
        String[] swords = { "stone_sword", "iron_sword", "iron_sword[enchantments={sharpness:2}]", "diamond_sword" };
        Mc.give(player, swords[Math.min(profile.weapon, 3)] + "", 1);
        Mc.give(player, "bow", 1);
        Mc.give(player, "arrow", 24);
        Mc.give(player, "bread", 8);
        if (profile.potions > 0) {
            for (int i = 0; i < profile.potions; i++) {
                Mc.give(player, "potion[potion_contents={potion:\"minecraft:healing\"}]", 1);
            }
        }
        player.setItemSlot(EquipmentSlot.HEAD, Mc.item(level, "leather_helmet", 1));
        player.setItemSlot(EquipmentSlot.CHEST, Mc.item(level, "leather_chestplate", 1));
        player.setItemSlot(EquipmentSlot.LEGS, Mc.item(level, "leather_leggings", 1));
        player.setItemSlot(EquipmentSlot.FEET, Mc.item(level, "leather_boots", 1));
    }

    // ---- постройка ----

    private void addNext() {
        Part part = new Part(Layout.next(parts.getLast().group, 0, 0, 0, rnd));
        parts.add(part);
        queue(part);
    }

    private void queue(Part part) {
        building.add(new Job(part, part.painter.blocks.entrySet().iterator()));
    }

    /** Ставит очередную порцию; когда группа готова, соединяет решётки и наполняет сундуки. */
    private void build(int budget) {
        while (!building.isEmpty()) {
            Job job = building.peek();
            while (job.blocks.hasNext() && budget > 0) {
                Map.Entry<P, String> e = job.blocks.next();
                Mc.set(level, Mc.pos(e.getKey()), e.getValue());
                budget--;
            }
            if (job.blocks.hasNext()) {
                return;
            }
            building.poll();
            finish(job.part);
        }
    }

    private void finish(Part part) {
        part.painter.blocks.forEach((p, s) -> {
            if (Mc.connectable(s)) {
                Mc.connect(level, Mc.pos(p));
            }
        });
        if (part.group.type == Layout.Type.NORMAL) {
            List<Zone> combat = part.zones.stream().filter(z -> !z.marks.room.leaf() && !z.marks.mobs.isEmpty()).toList();
            part.keyZone = combat.isEmpty() ? part.zones.getLast() : combat.get(rnd.nextInt(combat.size()));
            part.keyInChest = !part.keyZone.marks.chests.isEmpty() && rnd.nextBoolean();
        }
        int tier = part.group.index / 4;
        for (Zone zone : part.zones) {
            boolean first = true;
            for (P p : zone.marks.chests) {
                BlockPos pos = Mc.pos(p);
                boolean key = first && zone == part.keyZone && part.keyInChest;
                first = false;
                if (!key && !zone.marks.room.leaf() && rnd.nextInt(100) < 15) {
                    mimics.put(pos, zone);
                    continue;
                }
                if (level.getBlockEntity(pos) instanceof ChestBlockEntity chest) {
                    fill(chest, tier, zone.marks.room.kind == Kind.SECRET);
                    if (key) {
                        chest.setItem(13, Mc.item(level, KEY, 1));
                    }
                }
            }
        }
        part.built = true;
    }

    private void fill(ChestBlockEntity chest, int tier, boolean rich) {
        String[] common = { "bread", "arrow", "cooked_beef", "apple", "arrow" };
        String[] rare = { "golden_apple", "potion[potion_contents={potion:\"minecraft:healing\"}]",
                "potion[potion_contents={potion:\"minecraft:swiftness\"}]", "shield", "splash_potion[potion_contents={potion:\"minecraft:harming\"}]" };
        String[][] gear = {
                { "chainmail_chestplate", "chainmail_leggings", "iron_helmet", "iron_sword", "crossbow" },
                { "iron_chestplate", "iron_leggings", "iron_boots", "iron_sword[enchantments={sharpness:2}]", "bow[enchantments={power:2}]" },
                { "diamond_chestplate", "diamond_leggings", "diamond_helmet", "diamond_sword[enchantments={sharpness:2}]", "bow[enchantments={power:4}]" } };
        for (int i = 0; i < 3; i++) {
            String it = common[rnd.nextInt(common.length)];
            chest.setItem(rnd.nextInt(27), Mc.item(level, it, it.equals("arrow") ? 4 + rnd.nextInt(8) : 1 + rnd.nextInt(3)));
        }
        if (rich || rnd.nextInt(100) < 45) {
            chest.setItem(rnd.nextInt(27), Mc.item(level, rare[rnd.nextInt(rare.length)], 1));
        }
        if (rich || rnd.nextInt(100) < 25) {
            String[] set = gear[Math.min(tier + (rich ? 1 : 0), gear.length - 1)];
            chest.setItem(rnd.nextInt(27), Mc.item(level, set[rnd.nextInt(set.length)], 1));
        }
    }

    // ---- ход игры ----

    void tick() {
        ticks++;
        build(BLOCKS_PER_TICK);
        // по номеру: комната отдыха открывает ворота прямо во время обхода и добавляет группу в список
        for (int i = Math.max(0, current - 1); i <= current; i++) {
            Part part = parts.get(i);
            for (Zone zone : part.zones) {
                if (!zone.entered && inside(zone.marks.room, player)) {
                    enter(zone);
                }
                if (zone.entered && ticks % 10 == 0) {
                    check(zone);
                }
                if (!zone.marks.traps.isEmpty() && zone.entered) {
                    trap(zone);
                }
            }
        }
        if (boss != null) {
            bossTick();
        }
        if (ticks % 10 == 0) {
            Part part = parts.get(current);
            String key = part.group.type == Layout.Type.NORMAL ? (hasKey() ? " §a| ключ есть" : " §7| ищи ключ") : "";
            Mc.bar(player, "§eУровень " + (current + 1) + " §7| " + part.theme.title + " §6| монеты " + coins + key);
        }
        // свалился за пределы подземелья
        Room here = parts.get(current).group.rooms.getFirst();
        if (player.getY() < 40) {
            Mc.teleport(player, level, here.cx() + 0.5, here.y + 1, here.cz() + 0.5, -90);
        }
    }

    private static boolean inside(Room r, ServerPlayer p) {
        return p.getX() > r.x0 + 1.6 && p.getX() < r.x1 - 0.6 && p.getZ() > r.z0 + 1.6 && p.getZ() < r.z1 - 0.6
                && p.getY() > r.y - 4 && p.getY() < r.y + r.h;
    }

    private void enter(Zone zone) {
        zone.entered = true;
        Room r = zone.marks.room;
        Part part = zone.part;
        int tier = part.group.index;
        if (r.kind == Kind.REST) {
            shop(zone);
            return;
        }
        if (r.kind == Kind.BOSS) {
            spawnBoss(zone);
            lock(zone, true);
            return;
        }
        if (part.group.type == Layout.Type.BOSS) {
            return;
        }
        int count = Math.min(zone.marks.mobs.size(), 2 + rnd.nextInt(2) + tier / 3);
        List<P> spots = new ArrayList<>(zone.marks.mobs);
        Collections.shuffle(spots, rnd);
        for (int i = 0; i < count; i++) {
            P p = spots.get(i);
            spawn(zone, part.theme.mobs[rnd.nextInt(part.theme.mobs.length)], p, tier);
        }
        if (zone == part.keyZone && !part.keyInChest) {
            Mob keeper = spawn(zone, part.theme.mobs[0], spots.isEmpty() ? new P(r.cx(), r.y + 1, r.cz()) : spots.getLast(), tier + 2);
            if (keeper != null) {
                keeper.setCustomName(Component.literal("§eХранитель ключа"));
                keeper.setCustomNameVisible(true);
                keeper.setGlowingTag(true);
                keeper.addTag("idg_key");
            }
        }
        if (r.kind == Kind.ARENA && !zone.mobs.isEmpty()) {
            lock(zone, true);
            Mc.say(player, "§cРешётки опустились. Перебей всех!");
        }
    }

    private Mob spawn(Zone zone, String id, P p, int tier) {
        Mob mob = Mc.mob(level, id, p.x() + 0.5, p.y(), p.z() + 0.5);
        if (mob == null) {
            return null;
        }
        scale(mob, Attributes.MAX_HEALTH, 1 + 0.08 * tier);
        scale(mob, Attributes.ATTACK_DAMAGE, 1 + 0.05 * tier);
        mob.setHealth(mob.getMaxHealth());
        mob.setTarget(player);
        level.sendParticles(ParticleTypes.LARGE_SMOKE, mob.getX(), mob.getY() + 1, mob.getZ(), 12, 0.3, 0.5, 0.3, 0.02);
        zone.mobs.add(mob.getUUID());
        return mob;
    }

    private static void scale(LivingEntity e, net.minecraft.core.Holder<net.minecraft.world.entity.ai.attributes.Attribute> a, double k) {
        AttributeInstance attr = e.getAttribute(a);
        if (attr != null) {
            attr.setBaseValue(attr.getBaseValue() * k);
        }
    }

    private void check(Zone zone) {
        zone.mobs.removeIf(id -> {
            Entity e = level.getEntity(id);
            return e == null || !e.isAlive() || e.getY() < zone.marks.room.y - 8;
        });
        if (zone.locked && zone.mobs.isEmpty() && zone.marks.room.kind != Kind.BOSS) {
            lock(zone, false);
            Mc.say(player, "§aАрена зачищена.");
            reward(10);
        }
    }

    private void lock(Zone zone, boolean on) {
        zone.locked = on;
        for (P p : zone.marks.doorways) {
            Mc.set(level, Mc.pos(p), on ? "iron_bars" : "air");
        }
        if (on) {
            zone.marks.doorways.forEach(p -> Mc.connect(level, Mc.pos(p)));
        }
        sound(on ? SoundEvents.IRON_DOOR_CLOSE : SoundEvents.IRON_DOOR_OPEN);
    }

    private void trap(Zone zone) {
        int phase = ticks % 60;
        if (phase < 30) {
            return;
        }
        if (phase < 42) {
            if (phase % 4 == 0) {
                for (P p : zone.marks.traps) {
                    level.sendParticles(ParticleTypes.SMOKE, p.x() + 0.5, p.y() + 0.05, p.z() + 0.5, 1, 0.2, 0, 0.2, 0);
                }
            }
        } else if (phase == 42) {
            BlockPos feet = player.blockPosition();
            for (P p : zone.marks.traps) {
                level.sendParticles(ParticleTypes.FLAME, p.x() + 0.5, p.y() + 0.2, p.z() + 0.5, 4, 0.2, 0.3, 0.2, 0.01);
                if (feet.equals(Mc.pos(p))) {
                    player.hurtServer(level, level.damageSources().magic(), 4);
                }
            }
        }
    }

    // ---- босс ----

    private void spawnBoss(Zone zone) {
        Room r = zone.marks.room;
        Part part = zone.part;
        int tier = part.group.index / 4;
        Mob mob = Mc.mob(level, part.theme.boss, r.cx() + 0.5, r.y + 1, r.cz() + 0.5);
        if (mob == null) {
            open(part);
            return;
        }
        double health = 100 + 70 * tier;
        AttributeInstance hp = mob.getAttribute(Attributes.MAX_HEALTH);
        hp.setBaseValue(health);
        mob.setHealth((float) health);
        scale(mob, Attributes.SCALE, part.theme.boss.equals("ravager") ? 1.1 : 1.5);
        scale(mob, Attributes.ATTACK_DAMAGE, 1 + 0.25 * tier);
        if (part.theme == Theme.TEMPLE) {
            mob.setItemSlot(EquipmentSlot.MAINHAND, Mc.item(level, "trident", 1));
        } else if (part.theme == Theme.CRYPT) {
            mob.setItemSlot(EquipmentSlot.HEAD, Mc.item(level, "golden_helmet", 1));
        } else if (part.theme == Theme.FORGE) {
            mob.setItemSlot(EquipmentSlot.MAINHAND, Mc.item(level, "golden_axe", 1));
            mob.setItemSlot(EquipmentSlot.CHEST, Mc.item(level, "netherite_chestplate", 1));
        }
        mob.setCustomName(Component.literal("§c" + part.theme.bossName));
        mob.setTarget(player);
        boss = mob;
        bossZone = zone;
        bossStage = 0;
        bossBar = new ServerBossEvent(UUID.randomUUID(), Component.literal(part.theme.bossName), BossEvent.BossBarColor.RED,
                BossEvent.BossBarOverlay.PROGRESS);
        bossBar.addPlayer(player);
        sound(SoundEvents.WITHER_SPAWN);
    }

    private void bossTick() {
        if (!boss.isAlive() || boss.isRemoved()) {
            Part part = bossZone.part;
            clearBoss();
            lock(bossZone, false);
            for (UUID id : bossZone.mobs) {
                Entity e = level.getEntity(id);
                if (e != null) {
                    e.discard();
                }
            }
            bossZone.mobs.clear();
            reward(60 + 20 * (part.group.index / 4));
            Mc.give(player, "golden_apple", 2);
            open(part);
            Mc.say(player, "§6" + part.theme.bossName + " повержен! Ворота открыты.");
            return;
        }
        float share = boss.getHealth() / boss.getMaxHealth();
        bossBar.setProgress(share);
        if (bossStage < 2 && share < (bossStage == 0 ? 0.66f : 0.33f)) {
            bossStage++;
            List<P> spots = bossZone.marks.mobs;
            for (int i = 0; i < Math.min(2 + bossStage, spots.size()); i++) {
                spawn(bossZone, bossZone.part.theme.mobs[rnd.nextInt(bossZone.part.theme.mobs.length)], spots.get(i), bossZone.part.group.index);
            }
            Mc.say(player, "§c" + bossZone.part.theme.bossName + " зовёт подмогу!");
        }
    }

    private void clearBoss() {
        if (bossBar != null) {
            bossBar.removeAllPlayers();
        }
        bossBar = null;
        boss = null;
    }

    // ---- магазин в комнате отдыха ----

    private void shop(Zone zone) {
        Room r = zone.marks.room;
        Part part = zone.part;
        Mc.say(player, "§aПередышка. Здесь можно потратить монеты или уйти с добычей.");
        player.setHealth(player.getMaxHealth());
        offer(r, -4, -4, "smoker", "Припасы", 15, () -> {
            Mc.give(player, "cooked_beef", 6);
            Mc.give(player, "arrow", 16);
        });
        offer(r, 0, -4, "brewing_stand", "Зелье лечения", 20, () -> Mc.give(player, "potion[potion_contents={potion:\"minecraft:strong_healing\"}]", 1));
        offer(r, 4, -4, "enchanting_table", "Заточить меч в руке", 50 + 30 * sharpness, this::sharpen);
        String[] pieces = { "iron_chestplate", "iron_leggings", "diamond_chestplate", "diamond_leggings" };
        offer(r, -4, 4, "smithing_table", "Доспех получше", 70 + 40 * armor, () -> {
            String piece = pieces[Math.min(armor, pieces.length - 1)];
            armor++;
            player.setItemSlot(piece.endsWith("leggings") ? EquipmentSlot.LEGS : EquipmentSlot.CHEST, Mc.item(level, piece, 1));
        });
        offer(r, 4, 4, "lodestone", "Вернуться в хаб\nсо всеми монетами", 0, () -> InfDungeon.leave(player, false));
        // ворота после отдыха открыты
        open(part);
    }

    private void sharpen() {
        ItemStack held = player.getMainHandItem();
        var id = net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(held.getItem());
        if (!id.getPath().endsWith("_sword")) {
            Mc.bar(player, "Возьми меч в руку");
            coins += 50 + 30 * sharpness;
            return;
        }
        sharpness++;
        ItemStack better = Mc.item(level, id.getPath() + "[enchantments={sharpness:" + Math.min(10, 1 + sharpness) + "}]", 1);
        better.set(DataComponents.CUSTOM_NAME, Component.literal("§bЗаточенный меч +" + sharpness));
        player.setItemSlot(EquipmentSlot.MAINHAND, better);
    }

    private void offer(Room r, int dx, int dz, String block, String title, int cost, Runnable buy) {
        BlockPos pos = new BlockPos(r.cx() + dx, r.y + 1, r.cz() + dz);
        Mc.set(level, pos, block);
        offers.put(pos, new Offer(title, cost, buy));
        Mc.label(level, pos.getX() + 0.5, pos.getY() + 1.8, pos.getZ() + 0.5, title + (cost > 0 ? "\n" + cost + " монет" : ""));
    }

    // ---- нажатия ----

    /** true, если блок наш и обычное действие нужно отменить. */
    boolean use(BlockPos pos) {
        Offer offer = offers.get(pos);
        if (offer != null) {
            if (coins < offer.cost) {
                Mc.bar(player, "Нужно " + offer.cost + " монет, у тебя " + coins);
            } else {
                coins -= offer.cost;
                sound(SoundEvents.EXPERIENCE_ORB_PICKUP);
                offer.buy.run();
            }
            return true;
        }
        Zone mimic = mimics.remove(pos);
        if (mimic != null) {
            Mc.set(level, pos, "air");
            Mob mob = spawn(mimic, "vindicator", new P(pos.getX(), pos.getY(), pos.getZ()), current + 2);
            if (mob != null) {
                mob.setCustomName(Component.literal("§4Мимик"));
                mob.setItemSlot(EquipmentSlot.HEAD, Mc.item(level, "chest", 1));
                mob.addTag("idg_mimic");
            }
            sound(SoundEvents.EVOKER_PREPARE_ATTACK);
            return true;
        }
        P p = new P(pos.getX(), pos.getY(), pos.getZ());
        for (Part part : parts) {
            if (!part.open && part.painter.gate.contains(p)) {
                if (part.group.type != Layout.Type.NORMAL) {
                    Mc.bar(player, part.group.type == Layout.Type.BOSS ? "Ворота держит босс" : "Заперто");
                } else if (!takeKey()) {
                    Mc.bar(player, "Заперто. Нужен ключ.");
                } else {
                    open(part);
                }
                return true;
            }
            for (Zone zone : part.zones) {
                if (zone.marks.secret.contains(p)) {
                    zone.marks.secret.forEach(s -> Mc.set(level, Mc.pos(s), "air"));
                    zone.marks.secret.clear();
                    sound(SoundEvents.ZOMBIE_BREAK_WOODEN_DOOR);
                    Mc.say(player, "§dСтена осыпалась: тайник!");
                    return true;
                }
            }
        }
        return false;
    }

    private boolean hasKey() {
        return player.getInventory().contains((ItemStack s) -> s.is(net.minecraft.world.item.Items.TRIPWIRE_HOOK));
    }

    private boolean takeKey() {
        for (int i = 0; i < player.getInventory().getContainerSize(); i++) {
            if (player.getInventory().getItem(i).is(net.minecraft.world.item.Items.TRIPWIRE_HOOK)) {
                player.getInventory().removeItem(i, 1);
                return true;
            }
        }
        return false;
    }

    /** Открывает ворота группы и строит следующую за той, куда игрок сейчас пойдёт. */
    void open(Part part) {
        if (part.open) {
            return;
        }
        build(Integer.MAX_VALUE);
        part.open = true;
        part.painter.gate.forEach(p -> Mc.set(level, Mc.pos(p), "air"));
        sound(SoundEvents.IRON_DOOR_OPEN);
        current = part.group.index + 1;
        profile.best = Math.max(profile.best, current + 1);
        profile.save();
        Theme next = parts.get(current).theme;
        if (next != part.theme) {
            Mc.say(player, "§6Новый этаж: " + next.title);
        }
        addNext();
    }

    // ---- монеты и конец ----

    void killed(LivingEntity e) {
        if (!e.entityTags().contains("idg_mob")) {
            return;
        }
        reward(e.entityTags().contains("idg_mimic") ? 25 : 3 + current / 4);
        if (e.entityTags().contains("idg_key")) {
            Mc.give(player, KEY, 1);
            Mc.say(player, "§eКлюч у тебя!");
        }
    }

    private void reward(int amount) {
        coins += amount;
    }

    private void sound(net.minecraft.sounds.SoundEvent s) {
        level.playSound(null, player.blockPosition(), s, SoundSource.BLOCKS, 0.8f, 1);
    }

    /** Убирает мобов и полоску босса. */
    void close() {
        clearBoss();
        for (Part part : parts) {
            for (Zone zone : part.zones) {
                for (UUID id : zone.mobs) {
                    Entity e = level.getEntity(id);
                    if (e != null) {
                        e.discard();
                    }
                }
            }
            Room r = part.group.rooms.getFirst();
            for (Entity e : level.getEntitiesOfClass(Entity.class, new AABB(r.x0 - 5, 40, r.z0 - 60, r.x1 + 80, 200, r.z1 + 60),
                    e -> e.entityTags().contains("idg_label") || e.entityTags().contains("idg_mob"))) {
                e.discard();
            }
        }
    }

    // ---- для проверки ----

    List<Room> rooms(int group) {
        return parts.get(group).group.rooms;
    }

    Theme theme(int group) {
        return parts.get(group).theme;
    }

    String debugState() {
        int mobs = 0;
        for (Part part : parts) {
            for (Zone zone : part.zones) {
                mobs += zone.mobs.size();
            }
        }
        return "level=" + (current + 1) + " coins=" + coins + " mobs=" + mobs + " key=" + hasKey() + " boss=" + (boss != null)
                + " offers=" + offers.size() + " type=" + parts.get(current).group.type;
    }

    void debugTakeKey() {
        Part part = parts.get(current);
        if (part.keyZone == null || !part.keyInChest) {
            return;
        }
        for (P p : part.keyZone.marks.chests) {
            if (level.getBlockEntity(Mc.pos(p)) instanceof ChestBlockEntity chest && chest.getItem(13).is(net.minecraft.world.item.Items.TRIPWIRE_HOOK)) {
                player.getInventory().add(chest.removeItemNoUpdate(13));
            }
        }
    }

    void debugGate() {
        use(Mc.pos(parts.get(current).painter.gate.getFirst()));
    }

    void debugShopExit() {
        offers.entrySet().stream().filter(e -> e.getValue().cost == 0).findFirst().ifPresent(e -> use(e.getKey()));
    }

    void forceOpen() {
        open(parts.get(current));
    }
}
