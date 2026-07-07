package com.proto777blip.Link.schematic.compatibility;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.logging.LogUtils;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.*;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import org.slf4j.Logger;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

@Mod(LinkCompat.MOD_ID)
public class LinkCompat {
    public static final String MOD_ID = "createschematiclinkcompat";
    public static final Logger LOGGER = LogUtils.getLogger();

    public LinkCompat() {
        NeoForge.EVENT_BUS.register(this);
    }

    @SubscribeEvent
    public void registerCommands(RegisterCommandsEvent event) {
        event.getDispatcher().register(
                Commands.literal("clsc")
                        .requires(source -> source.hasPermission(2))

                        .then(Commands.literal("help")
                                .executes(ctx -> {
                                    ctx.getSource().sendSuccess(() -> Component.literal("=== Create Schematic Link Compatibility ==="), false);
                                    ctx.getSource().sendSuccess(() -> Component.literal("/clsc help - Shows this help message."), false);
                                    ctx.getSource().sendSuccess(() -> Component.literal("/clsc save <name> <pos1> <pos2>"), false);
                                    ctx.getSource().sendSuccess(() -> Component.literal("Saves block entity/link data inside the selected area."), false);
                                    ctx.getSource().sendSuccess(() -> Component.literal("Example: /clsc save ship1 100 64 200 180 95 260"), false);
                                    ctx.getSource().sendSuccess(() -> Component.literal("/clsc restore <name> <new_origin>"), false);
                                    ctx.getSource().sendSuccess(() -> Component.literal("Restores saved data after pasting the schematic."), false);
                                    ctx.getSource().sendSuccess(() -> Component.literal("new_origin = the lowest X/Y/Z corner of the pasted ship."), false);
                                    ctx.getSource().sendSuccess(() -> Component.literal("Example: /clsc restore ship1 500 70 -120"), false);
                                    return 1;
                                }))

                        .then(Commands.literal("save")
                                .then(Commands.argument("name", StringArgumentType.word())
                                        .then(Commands.argument("pos1", BlockPosArgument.blockPos())
                                                .then(Commands.argument("pos2", BlockPosArgument.blockPos())
                                                        .executes(ctx -> {
                                                            try {
                                                                String name = StringArgumentType.getString(ctx, "name");
                                                                ServerLevel level = ctx.getSource().getLevel();
                                                                BlockPos pos1 = BlockPosArgument.getLoadedBlockPos(ctx, "pos1");
                                                                BlockPos pos2 = BlockPosArgument.getLoadedBlockPos(ctx, "pos2");

                                                                int saved = saveArea(ctx.getSource().getServer(), level, name, pos1, pos2);

                                                                ctx.getSource().sendSuccess(
                                                                        () -> Component.literal("CLSC saved " + saved + " block entities as '" + name + "'."),
                                                                        false
                                                                );

                                                                return saved;
                                                            } catch (Exception e) {
                                                                ctx.getSource().sendFailure(Component.literal("CLSC save failed: " + e.getMessage()));
                                                                LOGGER.error("CLSC save failed", e);
                                                                return 0;
                                                            }
                                                        })))))

                        .then(Commands.literal("restore")
                                .then(Commands.argument("name", StringArgumentType.word())
                                        .then(Commands.argument("new_origin", BlockPosArgument.blockPos())
                                                .executes(ctx -> {
                                                    try {
                                                        String name = StringArgumentType.getString(ctx, "name");
                                                        ServerLevel level = ctx.getSource().getLevel();
                                                        BlockPos newOrigin = BlockPosArgument.getLoadedBlockPos(ctx, "new_origin");

                                                        int restored = restoreArea(ctx.getSource().getServer(), level, name, newOrigin);

                                                        ctx.getSource().sendSuccess(
                                                                () -> Component.literal("CLSC restored " + restored + " block entities from '" + name + "'."),
                                                                false
                                                        );

                                                        return restored;
                                                    } catch (Exception e) {
                                                        ctx.getSource().sendFailure(Component.literal("CLSC restore failed: " + e.getMessage()));
                                                        LOGGER.error("CLSC restore failed", e);
                                                        return 0;
                                                    }
                                                }))))
        );
    }

    private static int saveArea(MinecraftServer server, ServerLevel level, String name, BlockPos pos1, BlockPos pos2) throws IOException {
        BlockPos min = new BlockPos(
                Math.min(pos1.getX(), pos2.getX()),
                Math.min(pos1.getY(), pos2.getY()),
                Math.min(pos1.getZ(), pos2.getZ())
        );

        BlockPos max = new BlockPos(
                Math.max(pos1.getX(), pos2.getX()),
                Math.max(pos1.getY(), pos2.getY()),
                Math.max(pos1.getZ(), pos2.getZ())
        );

        CompoundTag root = new CompoundTag();
        root.putInt("origin_x", min.getX());
        root.putInt("origin_y", min.getY());
        root.putInt("origin_z", min.getZ());

        ListTag blockEntities = new ListTag();
        int count = 0;

        for (BlockPos pos : BlockPos.betweenClosed(min, max)) {
            BlockEntity blockEntity = level.getBlockEntity(pos);

            if (blockEntity == null) {
                continue;
            }

            CompoundTag savedData = blockEntity.saveWithFullMetadata(level.registryAccess());

            CompoundTag entry = new CompoundTag();
            entry.putInt("dx", pos.getX() - min.getX());
            entry.putInt("dy", pos.getY() - min.getY());
            entry.putInt("dz", pos.getZ() - min.getZ());
            entry.put("data", savedData);

            blockEntities.add(entry);
            count++;
        }

        root.put("block_entities", blockEntities);

        Path folder = getSaveFolder(server);
        Files.createDirectories(folder);

        Path file = folder.resolve(name + ".nbt");
        NbtIo.writeCompressed(root, file);

        LOGGER.info("CLSC saved {} block entities to {}", count, file);
        return count;
    }

    private static int restoreArea(MinecraftServer server, ServerLevel level, String name, BlockPos newOrigin) throws IOException {
        Path file = getSaveFolder(server).resolve(name + ".nbt");

        if (!Files.exists(file)) {
            throw new IOException("Save file does not exist: " + file);
        }

        CompoundTag root = NbtIo.readCompressed(file, NbtAccounter.unlimitedHeap());

        int oldOriginX = root.getInt("origin_x");
        int oldOriginY = root.getInt("origin_y");
        int oldOriginZ = root.getInt("origin_z");

        int offsetX = newOrigin.getX() - oldOriginX;
        int offsetY = newOrigin.getY() - oldOriginY;
        int offsetZ = newOrigin.getZ() - oldOriginZ;

        ListTag blockEntities = root.getList("block_entities", Tag.TAG_COMPOUND);

        int restored = 0;

        for (Tag rawEntry : blockEntities) {
            CompoundTag entry = (CompoundTag) rawEntry;

            int dx = entry.getInt("dx");
            int dy = entry.getInt("dy");
            int dz = entry.getInt("dz");

            BlockPos targetPos = newOrigin.offset(dx, dy, dz);
            BlockEntity blockEntity = level.getBlockEntity(targetPos);

            if (blockEntity == null) {
                continue;
            }

            CompoundTag data = entry.getCompound("data").copy();

            translateCoordinates(data, offsetX, offsetY, offsetZ);

            data.putInt("x", targetPos.getX());
            data.putInt("y", targetPos.getY());
            data.putInt("z", targetPos.getZ());

            blockEntity.loadWithComponents(data, level.registryAccess());
            blockEntity.setChanged();

            level.sendBlockUpdated(
                    targetPos,
                    level.getBlockState(targetPos),
                    level.getBlockState(targetPos),
                    3
            );

            restored++;
        }

        LOGGER.info("CLSC restored {} block entities from {}", restored, file);
        return restored;
    }

    private static void translateCoordinates(CompoundTag tag, int offsetX, int offsetY, int offsetZ) {
        if (tag.contains("x", Tag.TAG_INT) && tag.contains("y", Tag.TAG_INT) && tag.contains("z", Tag.TAG_INT)) {
            tag.putInt("x", tag.getInt("x") + offsetX);
            tag.putInt("y", tag.getInt("y") + offsetY);
            tag.putInt("z", tag.getInt("z") + offsetZ);
        }

        for (String key : tag.getAllKeys()) {
            Tag value = tag.get(key);

            if (value instanceof CompoundTag compound) {
                translateCoordinates(compound, offsetX, offsetY, offsetZ);
            }

            if (value instanceof ListTag list) {
                for (Tag listValue : list) {
                    if (listValue instanceof CompoundTag compound) {
                        translateCoordinates(compound, offsetX, offsetY, offsetZ);
                    }
                }
            }
        }
    }

    private static Path getSaveFolder(MinecraftServer server) {
        return server.getWorldPath(LevelResource.ROOT).resolve("clsc_link_saves");
    }
}