package common.cn.nsimu.simukraft.farmland;

import common.cn.nsimu.simukraft.citizen.CitizenData;
import common.cn.nsimu.simukraft.citizen.CitizenJobVisualService;
import common.cn.nsimu.simukraft.citizen.CitizenService;
import common.cn.nsimu.simukraft.citizen.CitizenWorkStatus;
import common.cn.nsimu.simukraft.city.CityChunkManager;
import common.cn.nsimu.simukraft.city.poi.CityPoiService;
import common.cn.nsimu.simukraft.job.CitizenEmploymentService;
import common.cn.nsimu.simukraft.job.CityJobType;
import common.cn.nsimu.simukraft.material.WorkContainerService;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;

import java.util.List;
import java.util.UUID;

/**
 * 农田盒服务端入口：城市归属校验、配置修改、视图构建、雇佣绑定。
 * 所有改变世界/数据的操作都在这里集中校验，再由 Manager 持久化、由网络包同步客户端。
 */


public final class FarmlandBoxService {
    public static final String HIRE_SOURCE_TYPE = "farmland_box";
    public static final String HIRE_ROLE = "farmer";

    private FarmlandBoxService() {
    }

    // 与雇佣系统一致的合成 workplaceId：NpcHireAssignPacket 用相同公式绑定农民到农田盒。
    public static UUID hireWorkplaceId(BlockPos boxPos) {
        return CitizenEmploymentService.workplaceId(HIRE_SOURCE_TYPE, HIRE_ROLE, boxPos);
    }

    public static UUID cityIdFor(ServerLevel level, BlockPos boxPos) {
        return CityChunkManager.get(level).getChunkOwner(new ChunkPos(boxPos).toLong());
    }

    public static CitizenData findAssignedFarmer(ServerLevel level, BlockPos boxPos) {
        CitizenData data = findAssignedWorker(level, boxPos);
        if (data == null || data.jobType() != CityJobType.FARMER) {
            return null;
        }
        return data;
    }

    // findAssignedWorker：只按农田盒岗位绑定查找，用于显示/解雇旧版错误职业数据。
    public static CitizenData findAssignedWorker(ServerLevel level, BlockPos boxPos) {
        return CitizenEmploymentService.findAssigned(level, HIRE_SOURCE_TYPE, HIRE_ROLE, boxPos).orElse(null);
    }

    public static FarmlandBoxView buildView(ServerLevel level, BlockPos boxPos) {
        FarmlandBoxData data = FarmlandBoxManager.get(level).get(boxPos);
        boolean hasCity = cityIdFor(level, boxPos) != null;
        CitizenData assignedWorker = findAssignedWorker(level, boxPos);
        if (data == null) {
            return new FarmlandBoxView(boxPos.immutable(), hasCity, "", false, BlockPos.ZERO, BlockPos.ZERO, false, BlockPos.ZERO, false, assignedWorker != null, assignedWorker != null ? assignedWorker.name() : "");
        }
        FarmlandPlot plot = data.plot();
        BlockPos chest = resolveAdjacentChest(level, boxPos);
        return new FarmlandBoxView(
                boxPos.immutable(),
                hasCity,
                data.crop() != null ? data.crop().id() : "",
                plot != null,
                plot != null ? plot.min() : BlockPos.ZERO,
                plot != null ? plot.max() : BlockPos.ZERO,
                chest != null,
                chest != null ? chest : BlockPos.ZERO,
                data.running(),
                assignedWorker != null,
                assignedWorker != null ? assignedWorker.name() : "");
    }

    public static final int MAX_AREA_HALF_EXTENT = 16;

    // 按作物 id 设置作物（来自客户端弹出菜单的选择）。运行中不允许改，避免半种半收的混乱状态。
    public static boolean setCrop(ServerLevel level, BlockPos boxPos, String cropId) {
        FarmCrop crop = FarmCrop.fromId(cropId);
        if (crop == null) {
            return false;
        }
        FarmlandBoxManager manager = FarmlandBoxManager.get(level);
        FarmlandBoxData data = manager.getOrCreate(boxPos);
        if (data.running()) {
            return false;
        }
        data.setCrop(crop);
        manager.persist(data);
        return true;
    }

    // 按客户端框选的 min/max 设置作业区域。Y 强制取农田盒所在层，作业平面始终水平。
    public static boolean setArea(ServerLevel level, BlockPos boxPos, BlockPos min, BlockPos max) {
        if (min == null || max == null) {
            return false;
        }
        FarmlandBoxManager manager = FarmlandBoxManager.get(level);
        FarmlandBoxData data = manager.getOrCreate(boxPos);
        if (data.running()) {
            return false;
        }
        int cropY = boxPos.getY();
        BlockPos clampedMin = new BlockPos(min.getX(), cropY, min.getZ());
        BlockPos clampedMax = new BlockPos(max.getX(), cropY, max.getZ());
        FarmlandPlot candidate = new FarmlandPlot(clampedMin, clampedMax);
        // 边长上限仍是 33。配置里的默认半径是 3，拿它限制框选会把正常农田判成无效。
        int maxSide = MAX_AREA_HALF_EXTENT * 2 + 1;
        if (candidate.width() > maxSide || candidate.depth() > maxSide) {
            return false;
        }
        // 防止两个农田盒的作业区域重叠导致互相抢格子。上下差一层也算重叠，因为土槽在作物下面一格。
        for (FarmlandBoxData other : manager.all()) {
            if (other.boxPos().equals(data.boxPos()) || other.plot() == null) {
                continue;
            }
            if (candidate.overlapsWork(other.plot())) {
                return false;
            }
        }
        data.setPlot(candidate);
        manager.persist(data);
        return true;
    }

    // 开始/停止耕作。开始前要求作物+区域已配置、有相邻仓储箱、已雇佣农民，避免空转。
    public static ToggleResult toggleRunning(ServerLevel level, BlockPos boxPos) {
        FarmlandBoxManager manager = FarmlandBoxManager.get(level);
        FarmlandBoxData data = manager.getOrCreate(boxPos);
        if (data.running()) {
            data.setRunning(false);
            manager.persist(data);
            releaseFarmerWorkState(level, boxPos);
            return ToggleResult.STOPPED;
        }
        if (!data.isConfigured()) {
            return ToggleResult.NOT_CONFIGURED;
        }
        if (resolveAdjacentChest(level, boxPos) == null) {
            return ToggleResult.NO_CHEST;
        }
        if (findAssignedFarmer(level, boxPos) == null) {
            return ToggleResult.NO_FARMER;
        }
        data.setRunning(true);
        manager.persist(data);
        return ToggleResult.STARTED;
    }

    // 强制停止耕作（例如农民被解雇时）。
    public static void toggleRunningOff(ServerLevel level, BlockPos boxPos) {
        FarmlandBoxManager manager = FarmlandBoxManager.get(level);
        FarmlandBoxData data = manager.get(boxPos);
        if (data != null && data.running()) {
            data.setRunning(false);
            manager.persist(data);
            releaseFarmerWorkState(level, boxPos);
        }
    }

    // releaseFarmerWorkState：停止耕作后清掉头顶状态和主手工具，避免锄、桶一直留在手上。
    public static void releaseFarmerWorkState(ServerLevel level, BlockPos boxPos) {
        CitizenData farmer = findAssignedWorker(level, boxPos);
        if (farmer == null) {
            return;
        }
        CitizenJobVisualService.clearMainHandOverride(farmer.uuid());
        String detail = farmer.workNeedDetail();
        if (detail != null && detail.startsWith("farm:")) {
            farmer.setWorkStatus(CitizenWorkStatus.IDLE);
            farmer.setStatusLabel("");
            farmer.setWorkNeedDetail("");
            CitizenService.save(level, farmer.uuid());
        }
    }

    // 农田盒被移除时清理配置、注销农田 POI，并自动解雇该盒的农民。
    public static void onRemoved(ServerLevel level, BlockPos boxPos) {
        releaseFarmerWorkState(level, boxPos);
        FarmlandBoxManager.get(level).remove(boxPos);
        CityPoiService.deactivatePoi(level, boxPos);
        CitizenData assignedWorker = findAssignedWorker(level, boxPos);
        if (assignedWorker != null) {
            CitizenEmploymentService.fire(level, assignedWorker.uuid(), HIRE_SOURCE_TYPE, HIRE_ROLE, boxPos, "farmland_box_removed");
        }
    }

    /**
     * 自动检测仓储箱：认紧贴农田盒六个面的容器，外加它们正上方叠起来的箱子塔，按固定方向顺序取第一个。
     * <p>横向摆开的箱子不串成一串——规则见 {@link WorkContainerService#adjacentContainers}。
     */
    public static BlockPos resolveAdjacentChest(ServerLevel level, BlockPos boxPos) {
        return WorkContainerService.firstAdjacentContainer(level, boxPos);
    }

    // resolveAdjacentChests: 返回农田盒可用的容器列表（含箱子塔），农民运行时按顺序切换。
    public static List<BlockPos> resolveAdjacentChests(ServerLevel level, BlockPos boxPos) {
        return WorkContainerService.adjacentContainers(level, boxPos);
    }

    public enum ToggleResult {
        STARTED,
        STOPPED,
        NOT_CONFIGURED,
        NO_CHEST,
        NO_FARMER
    }
}
