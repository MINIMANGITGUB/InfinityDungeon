package idg;

import com.mojang.brigadier.StringReader;
import idg.gen.Painter.P;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.commands.arguments.item.ItemParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.Relative;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/** Мелкие обёртки над Minecraft: блоки и предметы по строке, мобы, надписи. */
final class Mc {

    private static final Map<String, BlockState> STATES = new HashMap<>();
    private static final int FLAGS = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;

    private Mc() {
    }

    static BlockPos pos(P p) {
        return new BlockPos(p.x(), p.y(), p.z());
    }

    static BlockState state(ServerLevel level, String text) {
        return STATES.computeIfAbsent(text, t -> {
            try {
                return BlockStateParser.parseForBlock(level.registryAccess().lookupOrThrow(Registries.BLOCK), t, false).blockState();
            } catch (Exception e) {
                InfDungeon.LOG.error("Неизвестный блок {}", t, e);
                return Blocks.STONE.defaultBlockState();
            }
        });
    }

    static void set(ServerLevel level, BlockPos pos, String text) {
        level.setBlock(pos, state(level, text), FLAGS, 512);
    }

    /** Соединяет решётки, заборы и стенки с соседями: при быстрой постройке они этого не делают сами. */
    static void connect(ServerLevel level, BlockPos pos) {
        BlockState old = level.getBlockState(pos);
        BlockState now = Block.updateFromNeighbourShapes(old, level, pos);
        if (now != old && !now.isAir()) {
            level.setBlock(pos, now, FLAGS, 512);
        }
    }

    static boolean connectable(String state) {
        return state.startsWith("iron_bars") || state.contains("_wall") || state.contains("_fence") || state.contains("_stairs");
    }

    static ItemStack item(ServerLevel level, String text, int count) {
        try {
            return new ItemParser(level.registryAccess()).parse(new StringReader(text)).createItemStack(count);
        } catch (Exception e) {
            InfDungeon.LOG.error("Неизвестный предмет {}", text, e);
            return ItemStack.EMPTY;
        }
    }

    static void give(ServerPlayer player, String text, int count) {
        ItemStack stack = item((ServerLevel) player.level(), text, count);
        if (!stack.isEmpty() && !player.getInventory().add(stack)) {
            say(player, "§7Инвентарь полон: предмет пропал.");
        }
    }

    static Mob mob(ServerLevel level, String id, double x, double y, double z) {
        EntityType<?> type = BuiltInRegistries.ENTITY_TYPE.getValue(Identifier.withDefaultNamespace(id));
        Entity entity = type.create(level, EntitySpawnReason.COMMAND);
        if (!(entity instanceof Mob mob)) {
            return null;
        }
        mob.snapTo(x, y, z, level.getRandom().nextFloat() * 360, 0);
        mob.finalizeSpawn(level, level.getCurrentDifficultyAt(mob.blockPosition()), EntitySpawnReason.COMMAND, null);
        mob.setPersistenceRequired();
        mob.addTag("idg_mob");
        level.addFreshEntity(mob);
        return mob;
    }

    static void command(ServerLevel level, String command) {
        level.getServer().getCommands().performPrefixedCommand(level.getServer().createCommandSourceStack().withSuppressedOutput(), command);
    }

    static void label(ServerLevel level, double x, double y, double z, String text) {
        command(level, "summon minecraft:text_display " + x + " " + y + " " + z + " {Tags:[\"idg_label\"],billboard:\"center\",text:\""
                + text.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + "\"}");
    }

    static void teleport(ServerPlayer player, ServerLevel level, double x, double y, double z, float yaw) {
        player.teleportTo(level, x, y, z, Set.<Relative>of(), yaw, 0, true);
        player.fallDistance = 0;
    }

    static void say(ServerPlayer player, String text) {
        player.sendSystemMessage(Component.literal(text));
    }

    static void bar(ServerPlayer player, String text) {
        player.sendOverlayMessage(Component.literal(text));
    }
}
