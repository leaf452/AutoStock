package com.yg.autostock;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;

import static com.yg.autostock.Warehouse.*;

final class ServuxQuery {
    private static final int CAPACITY = 8;
    private static final int REQUESTS_PER_TICK = 2;
    private static final int TIMEOUT_TICKS = 60;

    record Result(Node node, List<ItemStack> stacks) {}
    record Snapshot(long time, CompoundTag nbt) {}

    interface Source {
        boolean available();
        boolean request(BlockPos pos);
        Snapshot snapshot(BlockPos pos);
    }

    private static final class Half {
        final BlockPos pos;
        final BlockEntity entity;
        long after = Long.MIN_VALUE;
        boolean requested;
        List<ItemStack> stacks;

        Half(BlockPos pos, BlockEntity entity) {
            this.pos = pos;
            this.entity = entity;
        }
    }

    private record Pending(List<Half> halves, long deadline) {}

    private final ClientLevel level;
    private final Source source;
    private final LinkedHashMap<Node, Pending> pending = new LinkedHashMap<>();
    private final ArrayDeque<Result> done = new ArrayDeque<>();
    private long ticks;

    ServuxQuery(ClientLevel level) { this(level, optionalSource(level)); }

    ServuxQuery(ClientLevel level, Source source) {
        this.level = level;
        this.source = source;
    }

    private static Source optionalSource(ClientLevel level) {
        var loader = FabricLoader.getInstance();
        if (!loader.isModLoaded("litematica") || !loader.isModLoaded("malilib")) return null;
        try { return new ServuxLitematica(level); }
        catch (LinkageError e) { return null; }
    }

    boolean available() {
        try { return source != null && source.available(); }
        catch (LinkageError | RuntimeException e) { return false; }
    }

    boolean offer(Node node) { return offer(node, Mode.NORMAL); }

    boolean offer(Node node, Mode mode) {
        if (!mode.supply() || !available() || !intact(level, node)) return false;
        if (!supported(level.getBlockState(node.p().pos()).getBlock(), mode)) return false;
        if (pending.containsKey(node) || done.stream().anyMatch(result -> result.node().equals(node))) return true;
        if (pending.size() + done.size() >= CAPACITY) return false;
        Half first = half(node.p());
        if (first == null) return false;
        if (node.other() == null) {
            pending.put(node, new Pending(List.of(first), ticks + TIMEOUT_TICKS));
        } else {
            Half second = half(node.other());
            if (second == null) return false;
            pending.put(node, new Pending(List.of(first, second), ticks + TIMEOUT_TICKS));
        }
        return true;
    }

    private Half half(P place) {
        BlockPos pos = place.pos();
        var entity = level.getBlockEntity(pos);
        return entity instanceof Container ? new Half(pos, entity) : null;
    }

    void tick() {
        ticks++;
        if (pending.isEmpty()) return;
        boolean connected = available();
        int remaining = REQUESTS_PER_TICK;
        for (var it = pending.entrySet().iterator(); it.hasNext();) {
            var entry = it.next();
            var node = entry.getKey();
            var job = entry.getValue();
            boolean failed = !connected || !intact(level, node) || ticks >= job.deadline();
            List<ItemStack> result = new ArrayList<>();
            boolean complete = true;
            if (!failed) {
                for (var half : job.halves()) {
                    if (level.getBlockEntity(half.pos) != half.entity) { failed = true; break; }
                    try {
                        if (!half.requested && remaining > 0) {
                            remaining--;
                            Snapshot old = source.snapshot(half.pos);
                            half.after = Math.max(System.currentTimeMillis() - 1, old == null ? Long.MIN_VALUE : old.time());
                            half.requested = source.request(half.pos);
                            if (!half.requested) { failed = true; break; }
                        } else if (half.requested && half.stacks == null) {
                            Snapshot reply = source.snapshot(half.pos);
                            if (reply != null && reply.time() > half.after) {
                                String id = BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(half.entity.getType()).toString();
                                half.stacks = decode(reply.nbt(), half.pos, id, ((Container) half.entity).getContainerSize(), level.registryAccess());
                                if (half.stacks == null) { failed = true; break; }
                            }
                        }
                    } catch (LinkageError | RuntimeException e) { failed = true; break; }
                    if (half.stacks == null) complete = false;
                    else result.addAll(half.stacks);
                }
            }
            if (failed || complete) {
                done.addLast(new Result(node, failed ? null : List.copyOf(result)));
                it.remove();
            }
        }
    }

    Result poll() { return done.pollFirst(); }

    void clear() {
        pending.clear();
        done.clear();
    }

    static List<ItemStack> decode(CompoundTag nbt, BlockPos pos, String blockEntityId, int size, RegistryAccess registries) {
        if (nbt == null || size <= 0 || nbt.contains("LootTable")
                || !nbt.getStringOr("id", "").equals(blockEntityId)
                || !nbt.getInt("x").filter(x -> x == pos.getX()).isPresent()
                || !nbt.getInt("y").filter(y -> y == pos.getY()).isPresent()
                || !nbt.getInt("z").filter(z -> z == pos.getZ()).isPresent()) return null;
        var items = nbt.getList("Items").orElse(null);
        if (items == null || items.size() > size) return null;
        var slots = new ArrayList<>(Collections.nCopies(size, ItemStack.EMPTY));
        var ops = registries.createSerializationContext(NbtOps.INSTANCE);
        for (var raw : items) {
            if (!(raw instanceof CompoundTag item)) return null;
            int slot = item.getIntOr("Slot", -1);
            if (slot < 0 || slot >= size || !slots.get(slot).isEmpty()) return null;
            var stack = ItemStack.CODEC.parse(ops, item).result().orElse(ItemStack.EMPTY);
            if (stack.isEmpty()) return null;
            slots.set(slot, stack);
        }
        return List.copyOf(slots);
    }
}
