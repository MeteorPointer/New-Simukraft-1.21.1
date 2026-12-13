package common.cn.nsimu.simukraft.building.controlbox;

import common.cn.nsimu.simukraft.SimuKraft;
import common.cn.nsimu.simukraft.building.BuildingPoiInstance;
import common.cn.nsimu.simukraft.building.PlacedBuildingRecord;
import common.cn.nsimu.simukraft.building.PlacedBuildingService;
import common.cn.nsimu.simukraft.city.poi.CityPoiData;
import common.cn.nsimu.simukraft.city.poi.CityPoiManager;
import common.cn.nsimu.simukraft.network.toast.InfoToastService;
import common.cn.nsimu.simukraft.registry.ModBlocks;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;

import java.util.ArrayList;
import java.util.List;

/**
 * 控制箱与建筑登记的绑定关系。
 *
 * <p>一栋楼里可能放了不止一个同类控制箱，拆箱时不能只凭"坐标落在包围盒里"就注销整栋建筑——
 * 那会留下"方块全在、登记没了"的静默数据损坏。这里统一回答一个问题：<b>拆掉这个箱子之后，
 * 这栋楼里还有没有同类控制箱？</b>有就只清本箱的运行时数据，最后一个才注销登记。
 *
 * <p>判断依据是<b>实时世界扫描</b>而不是方块快照：快照是建成那一刻的记录，玩家可能已经陆续拆掉了
 * 别的箱子，拿快照判断会得出"还有箱子"的错误结论。未加载的区块按"可能有箱子"处理——宁可多留一次
 * 登记（可以靠 {@code /simukraft building relink} 修），也不要静默删掉整栋建筑。
 *
 * <p>主控制箱坐标（{@link PlacedBuildingRecord#controlBoxPos()}）只用来解决<b>归属</b>问题：
 * 两栋楼重叠时，同一个坐标可能同时落在两个包围盒里，这时以登记过的主箱坐标为准。
 */
public final class ControlBoxRemovalSupport {
    /** 提示玩家的范围：拆箱的人一定在附近，远处的玩家不需要被这条消息打扰。 */
    private static final double NOTIFY_RADIUS = 32.0D;

    private ControlBoxRemovalSupport() {
    }

    /**
     * RemovalDecision: 拆箱后的处置结论。
     *
     * @param releaseBuilding 是否应当注销整栋建筑（楼里已经没有同类控制箱）
     * @param building        处置后的建筑记录；主箱换人时已经带上新的 {@code controlBoxPos}
     * @param remainingBoxes  扫描到的剩余同类控制箱数量；{@code -1} 表示有区块未加载、数量未知
     */
    public record RemovalDecision(boolean releaseBuilding, PlacedBuildingRecord building, int remainingBoxes) {
        public boolean countKnown() {
            return remainingBoxes >= 0;
        }
    }

    /**
     * Scan: 一次包围盒扫描的结果。
     *
     * @param complete 包围盒覆盖的区块是否全部已加载；false 时 {@code positions} 只是下限
     */
    private record Scan(boolean complete, List<BlockPos> positions) {
    }

    /**
     * decide: 判断拆掉 {@code removedPos} 上的控制箱后，这栋建筑的登记该怎么办。
     * <p>调用方负责执行结论（{@link #release} / {@link #keep}），本方法只读不写。
     */
    public static RemovalDecision decide(ServerLevel level, BlockPos removedPos, PlacedBuildingRecord building, Block boxBlock) {
        if (level == null || removedPos == null || building == null || boxBlock == null) {
            return new RemovalDecision(false, building, 0);
        }
        Scan scan = scan(level, building, boxBlock, removedPos);
        if (!scan.complete()) {
            // 判断不了就别动登记：多留一次可以靠 relink 修，删错了只能回档。
            SimuKraft.LOGGER.warn("Simukraft: control box at {} was removed but part of building {} is in unloaded chunks; "
                            + "keeping the building registration (found {} box(es) in loaded chunks).",
                    removedPos.toShortString(), building.buildingId(), scan.positions().size());
            return new RemovalDecision(false, building, -1);
        }
        if (scan.positions().isEmpty()) {
            return new RemovalDecision(true, building, 0);
        }
        return new RemovalDecision(false, building.withControlBox(electPrimary(building, scan.positions())), scan.positions().size());
    }

    /**
     * settle: decide + 执行结论的一条龙入口，返回是否注销了整栋建筑。
     * <p>需要在"保留"分支里额外做事（例如住宅不能驱逐住户）的服务，自己拆开调 {@link #decide}。
     */
    public static boolean settle(ServerLevel level, BlockPos removedPos, PlacedBuildingRecord building, Block boxBlock) {
        if (building == null) {
            return false;
        }
        RemovalDecision decision = decide(level, removedPos, building, boxBlock);
        if (decision.releaseBuilding()) {
            release(level, building);
            return true;
        }
        keep(level, building, decision);
        return false;
    }

    /**
     * keep: 建筑登记保留；主控制箱换了就落库，并告诉附近的玩家"楼还在，登记没删"。
     */
    public static void keep(ServerLevel level, PlacedBuildingRecord building, RemovalDecision decision) {
        if (level == null || building == null || decision == null) {
            return;
        }
        PlacedBuildingRecord updated = decision.building();
        if (updated != null && updated != building) {
            PlacedBuildingService.register(level, updated);
            SimuKraft.LOGGER.info("Simukraft: building {} kept after a control box removal; primary control box moved to {}.",
                    building.buildingId(), updated.controlBoxPos() != null ? updated.controlBoxPos().toShortString() : "none");
        } else if (decision.countKnown()) {
            SimuKraft.LOGGER.info("Simukraft: building {} kept after a control box removal ({} box(es) still present).",
                    building.buildingId(), decision.remainingBoxes());
        }
        if (decision.countKnown() && decision.remainingBoxes() > 0) {
            notifyNearby(level, building, InfoToastService::success,
                    Component.translatable("message.simukraft.control_box.kept", decision.remainingBoxes()));
        }
    }

    /**
     * release: 楼里已经没有控制箱了，停用 POI 再注销登记。
     * <p>停用 POI 这一步以前只有住宅服务自己做，其余七个服务都漏了，导致注销之后城市里还留着指向
     * 空气的岗位和床位。统一收到这里，八个服务就不会再各写一份。
     */
    public static void release(ServerLevel level, PlacedBuildingRecord building) {
        if (level == null || building == null) {
            return;
        }
        CityPoiManager poiManager = CityPoiManager.get(level);
        int deactivated = 0;
        for (BuildingPoiInstance poi : building.poiInstances()) {
            CityPoiData registered = poiManager.getPoiAt(poi.worldPos());
            if (registered != null && poiManager.deactivatePoi(registered.poiId())) {
                deactivated++;
            }
        }
        PlacedBuildingService.unregister(level, building.buildingId());
        SimuKraft.LOGGER.info("Simukraft: building {} released after its last control box was removed ({} POI deactivated).",
                building.buildingId(), deactivated);
        notifyNearby(level, building, InfoToastService::warning,
                Component.translatable("message.simukraft.control_box.released"));
    }

    /**
     * resolveOwner: 在"坐标落在包围盒里"的候选建筑中挑出真正拥有这个控制箱的那一栋。
     * <p>优先看登记过的主箱坐标；旧存档没有登记时退回第一个候选，等同改造前的行为。
     */
    public static PlacedBuildingRecord resolveOwner(BlockPos boxPos, List<PlacedBuildingRecord> candidates) {
        if (boxPos == null || candidates == null || candidates.isEmpty()) {
            return null;
        }
        if (candidates.size() == 1) {
            return candidates.getFirst();
        }
        BlockPos pos = boxPos.immutable();
        for (PlacedBuildingRecord candidate : candidates) {
            if (pos.equals(candidate.controlBoxPos())) {
                return candidate;
            }
        }
        return candidates.getFirst();
    }

    /**
     * isControlBoxBlock: 这个方块状态是不是带建筑绑定的控制箱之一。
     * <p>只认八个有服务端的控制箱；{@code other_control_box} 之类的装饰箱不参与建筑绑定。
     */
    public static boolean isControlBoxBlock(BlockState state) {
        if (state == null) {
            return false;
        }
        return state.is(ModBlocks.INDUSTRIAL_CONTROL_BOX.get())
                || state.is(ModBlocks.COMMERCIAL_CONTROL_BOX.get())
                || state.is(ModBlocks.MEDICAL_CONTROL_BOX.get())
                || state.is(ModBlocks.BANK_CONTROL_BOX.get())
                || state.is(ModBlocks.EXCHANGE_CONTROL_BOX.get())
                || state.is(ModBlocks.GLOBAL_MARKET_CONTROL_BOX.get())
                || state.is(ModBlocks.MINERAL_DRILLING_CONTROL_BOX.get())
                || state.is(ModBlocks.RESIDENTIAL_CONTROL_BOX.get());
    }

    /**
     * onControlBoxPlaced: 控制箱放下时把它登记成所在建筑的主控制箱。
     *
     * <p>只在建筑<b>还没有</b>主箱时写。已经有主箱说明这栋楼已经认过一个"官方"的箱子，
     * 玩家多放一个不该悄悄改掉登记——那正好是把归属搞乱的开始。
     */
    public static void onControlBoxPlaced(ServerLevel level, BlockPos boxPos, BlockState placedState) {
        if (level == null || boxPos == null || !isControlBoxBlock(placedState)) {
            return;
        }
        PlacedBuildingRecord owner = resolveOwner(boxPos, PlacedBuildingService.findAllContainedPos(level, boxPos));
        if (owner == null || owner.controlBoxPos() != null) {
            return;
        }
        PlacedBuildingService.register(level, owner.withControlBox(boxPos.immutable()));
        SimuKraft.LOGGER.info("Simukraft: building {} bound to its first control box at {}.",
                owner.buildingId(), boxPos.toShortString());
    }

    /**
     * electPrimary: 从剩下的控制箱里选一个当主箱。
     * <p>原来那个还在就继续用它；否则取离原主箱（没有就取建筑原点）最近的一个，保证结果可复现。
     */
    private static BlockPos electPrimary(PlacedBuildingRecord building, List<BlockPos> remaining) {
        BlockPos current = building.controlBoxPos();
        if (current != null && remaining.contains(current)) {
            return current;
        }
        BlockPos reference = current != null ? current : building.worldOrigin();
        if (reference == null) {
            return remaining.getFirst();
        }
        BlockPos best = remaining.getFirst();
        double bestDistance = Double.MAX_VALUE;
        for (BlockPos candidate : remaining) {
            double distance = candidate.distSqr(reference);
            if (distance < bestDistance) {
                bestDistance = distance;
                best = candidate;
            }
        }
        return best;
    }

    /**
     * scan: 在建筑包围盒里找同类控制箱。
     * <p>按区块取 {@link LevelChunk} 再逐格读，避免 {@code level.getBlockState} 在未加载区块上触发同步加载。
     */
    private static Scan scan(ServerLevel level, PlacedBuildingRecord building, Block boxBlock, BlockPos excluded) {
        BlockPos min = building.minPos();
        BlockPos max = building.maxPos();
        if (min == null || max == null) {
            return new Scan(false, List.of());
        }
        int minX = Math.min(min.getX(), max.getX());
        int minY = Math.min(min.getY(), max.getY());
        int minZ = Math.min(min.getZ(), max.getZ());
        int maxX = Math.max(min.getX(), max.getX());
        int maxY = Math.max(min.getY(), max.getY());
        int maxZ = Math.max(min.getZ(), max.getZ());
        int floorY = level.getMinBuildHeight();
        int ceilingY = level.getMaxBuildHeight() - 1;
        if (minY < floorY) {
            minY = floorY;
        }
        if (maxY > ceilingY) {
            maxY = ceilingY;
        }

        List<BlockPos> found = new ArrayList<>();
        boolean complete = true;
        for (int chunkX = minX >> 4; chunkX <= maxX >> 4; chunkX++) {
            for (int chunkZ = minZ >> 4; chunkZ <= maxZ >> 4; chunkZ++) {
                LevelChunk chunk = level.getChunkSource().getChunkNow(chunkX, chunkZ);
                if (chunk == null) {
                    complete = false;
                    continue;
                }
                int fromX = Math.max(minX, chunkX << 4);
                int toX = Math.min(maxX, (chunkX << 4) + 15);
                int fromZ = Math.max(minZ, chunkZ << 4);
                int toZ = Math.min(maxZ, (chunkZ << 4) + 15);
                for (int x = fromX; x <= toX; x++) {
                    for (int z = fromZ; z <= toZ; z++) {
                        for (int y = minY; y <= maxY; y++) {
                            BlockPos pos = new BlockPos(x, y, z);
                            if (pos.equals(excluded)) {
                                continue;
                            }
                            if (chunk.getBlockState(pos).is(boxBlock)) {
                                found.add(pos.immutable());
                            }
                        }
                    }
                }
            }
        }
        return new Scan(complete, List.copyOf(found));
    }

    /**
     * notifyNearby: 把拆箱结论告诉箱子附近的玩家。
     * <p>拆箱走的是方块 {@code onRemove}，那里拿不到玩家引用，只能按距离广播。
     */
    private static void notifyNearby(ServerLevel level, PlacedBuildingRecord building, Notifier notifier, Component message) {
        if (level.getServer() == null) {
            return;
        }
        BlockPos center = building.controlBoxPos() != null ? building.controlBoxPos() : building.worldOrigin();
        if (center == null) {
            return;
        }
        for (ServerPlayer player : level.players()) {
            if (player.blockPosition().distSqr(center) <= NOTIFY_RADIUS * NOTIFY_RADIUS) {
                notifier.send(player, message);
            }
        }
    }

    @FunctionalInterface
    private interface Notifier {
        void send(ServerPlayer player, Component message);
    }
}
