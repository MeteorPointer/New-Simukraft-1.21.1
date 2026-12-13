package common.cn.nsimu.simukraft.material;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;


public final class WorkContainerService {
    /**
     * MAX_VERTICAL_STACK: 向上追一层箱子塔最多走几格。
     * <p>只是防死循环的护栏，实际会停在上方第一个非容器方块处。
     */
    private static final int MAX_VERTICAL_STACK = 32;

    private WorkContainerService() {
    }

    /**
     * adjacentContainers: 收集工作方块六面紧贴的容器，并顺着每个容器向上把箱子塔一并收进来。
     *
     * <p>箱子可以竖直叠成塔。塔的第二层以上与工作方块是斜对角关系，只扫六面永远扫不到，
     * 于是"在旁边的箱子上再叠一个箱子"就变成了一个看不见的仓库——玩家看到的是自己的箱子没被算进去。
     *
     * <p><b>只向上延伸，不向水平方向延伸。</b>横向摆开的一排箱子是各自独立的储物单元，
     * 顺着它们继续往外走会把整面墙的箱子都算成同一个工作台，那是另一种"看不见的越权"。
     */
    public static List<BlockPos> adjacentContainers(ServerLevel level, BlockPos workBlockPos) {
        if (level == null || workBlockPos == null) {
            return List.of();
        }
        Set<BlockPos> positions = new LinkedHashSet<>();
        for (Direction direction : Direction.values()) {
            BlockPos candidate = workBlockPos.relative(direction);
            if (GenericContainerAccess.isContainer(level, candidate)) {
                collectWithVerticalStack(level, candidate, positions);
            }
        }
        return List.copyOf(positions);
    }

    /**
     * collectWithVerticalStack: 收下一个容器，并沿 Y 轴向上继续收同一摞的容器。
     *
     * <p>从<b>原始</b>坐标往上走而不是从规范化坐标走：大箱子的两个半边都要各自向上探，
     * 否则上层只有半边能被收进来。
     */
    private static void collectWithVerticalStack(ServerLevel level, BlockPos bottom, Set<BlockPos> positions) {
        positions.add(GenericContainerAccess.canonicalContainerPos(level, bottom));
        BlockPos cursor = bottom.above();
        for (int step = 0; step < MAX_VERTICAL_STACK; step++) {
            if (!GenericContainerAccess.isContainer(level, cursor)) {
                return;
            }
            positions.add(GenericContainerAccess.canonicalContainerPos(level, cursor));
            cursor = cursor.above();
        }
    }

    // orderedAdjacentContainers: 将玩家选中的容器排在首位，其它相邻容器作为备用。
    public static List<BlockPos> orderedAdjacentContainers(ServerLevel level, BlockPos workBlockPos, @Nullable BlockPos preferredPos) {
        List<BlockPos> adjacent = adjacentContainers(level, workBlockPos);
        if (level == null || preferredPos == null || !GenericContainerAccess.isContainer(level, preferredPos)) {
            return adjacent;
        }
        BlockPos preferredCanonical = GenericContainerAccess.canonicalContainerPos(level, preferredPos);
        if (!adjacent.contains(preferredCanonical)) {
            return adjacent;
        }
        List<BlockPos> ordered = new ArrayList<>();
        ordered.add(preferredCanonical);
        for (BlockPos containerPos : adjacent) {
            if (!containerPos.equals(preferredCanonical)) {
                ordered.add(containerPos);
            }
        }
        return List.copyOf(ordered);
    }

    // firstAdjacentContainer: 返回第一个紧贴工作方块的容器，用于旧界面展示和兼容判断。
    @Nullable
    public static BlockPos firstAdjacentContainer(ServerLevel level, BlockPos workBlockPos) {
        List<BlockPos> containers = adjacentContainers(level, workBlockPos);
        return containers.isEmpty() ? null : containers.getFirst();
    }

    // hasItem: 判断候选容器中是否存在指定物品。
    public static boolean hasItem(ServerLevel level, List<BlockPos> containerPositions, Item item) {
        if (level == null || item == null || containerPositions == null || containerPositions.isEmpty()) {
            return false;
        }
        for (BlockPos containerPos : containerPositions) {
            for (GenericContainerAccess.SlotSnapshot slot : GenericContainerAccess.snapshotSlots(level, containerPos)) {
                if (slot.stack().getItem() == item) {
                    return true;
                }
            }
        }
        return false;
    }

    // consumeItem: 从候选容器中按顺序消耗一个指定物品。
    public static boolean consumeItem(ServerLevel level, List<BlockPos> containerPositions, Item item) {
        if (level == null || item == null || containerPositions == null || containerPositions.isEmpty()) {
            return false;
        }
        for (BlockPos containerPos : containerPositions) {
            for (GenericContainerAccess.SlotSnapshot slot : GenericContainerAccess.snapshotSlots(level, containerPos)) {
                if (slot.stack().getItem() == item
                        && GenericContainerAccess.consumeSingleItemAtSlot(level, containerPos, slot.slot(), slot.access(), slot.side(), item)) {
                    return true;
                }
            }
        }
        return false;
    }

    // insertIntoAny: 按顺序把物品塞入候选容器，返回仍未放入的剩余堆。
    public static ItemStack insertIntoAny(ServerLevel level, List<BlockPos> containerPositions, ItemStack stack) {
        if (level == null || stack == null || stack.isEmpty() || containerPositions == null || containerPositions.isEmpty()) {
            return stack == null ? ItemStack.EMPTY : stack;
        }
        ItemStack leftover = stack;
        for (BlockPos containerPos : containerPositions) {
            if (leftover.isEmpty()) {
                break;
            }
            leftover = GenericContainerAccess.insert(level, containerPos, leftover);
        }
        return leftover;
    }

    // depositDropsOrDrop: 掉落物优先入候选容器，放不下时回落到世界掉落。
    public static void depositDropsOrDrop(ServerLevel level, List<BlockPos> containerPositions, List<ItemStack> drops, BlockPos fallbackPos) {
        if (level == null || drops == null || fallbackPos == null) {
            return;
        }
        for (ItemStack drop : drops) {
            if (drop.isEmpty()) {
                continue;
            }
            ItemStack leftover = insertIntoAny(level, containerPositions, drop);
            if (!leftover.isEmpty()) {
                Block.popResource(level, fallbackPos, leftover);
            }
        }
    }
}
