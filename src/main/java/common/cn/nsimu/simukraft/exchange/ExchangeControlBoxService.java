package common.cn.nsimu.simukraft.exchange;

import common.cn.nsimu.simukraft.building.PlacedBuildingRecord;
import common.cn.nsimu.simukraft.building.PlacedBuildingService;
import common.cn.nsimu.simukraft.building.PublicBuildingTypes;
import common.cn.nsimu.simukraft.building.controlbox.ControlBoxRemovalSupport;
import common.cn.nsimu.simukraft.citizen.CitizenData;
import common.cn.nsimu.simukraft.job.CitizenEmploymentService;
import common.cn.nsimu.simukraft.registry.ModBlocks;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;

/**
 * ExchangeControlBoxService: 交易所控制箱绑定与经纪人岗位。
 */
public final class ExchangeControlBoxService {
    public static final String HIRE_SOURCE_TYPE = "exchange_control_box";
    public static final String HIRE_ROLE = "broker";

    private ExchangeControlBoxService() {
    }

    /**
     * resolveBuilding: 解析包含该控制箱且 JSON type 为交易所的已完成公共建筑。
     */
    public static PlacedBuildingRecord resolveBuilding(ServerLevel level, BlockPos boxPos) {
        if (!isExchangeControlBox(level, boxPos)) {
            return null;
        }
        // 交易所可能和别的公共建筑重叠，按登记过的主控制箱坐标定归属。
        return ControlBoxRemovalSupport.resolveOwner(boxPos,
                PlacedBuildingService.findAllContainedPos(level, boxPos).stream()
                        .filter(PublicBuildingTypes::isExchange)
                        .toList());
    }

    /**
     * findAssignedBroker: 查询经纪人。
     */
    public static CitizenData findAssignedBroker(ServerLevel level, BlockPos boxPos) {
        return CitizenEmploymentService.findAssigned(level, HIRE_SOURCE_TYPE, HIRE_ROLE, boxPos).orElse(null);
    }

    /**
     * isOperational: 交易所可交易。
     */
    public static boolean isOperational(ServerLevel level, BlockPos boxPos) {
        return resolveBuilding(level, boxPos) != null && findAssignedBroker(level, boxPos) != null;
    }

    /**
     * onRemoved: 拆除时解雇经纪人并注销建筑。
     */
    public static void onRemoved(ServerLevel level, BlockPos boxPos) {
        if (level == null || boxPos == null) {
            return;
        }
        PlacedBuildingRecord building = resolveBuilding(level, boxPos);
        CitizenEmploymentService.fireAssigned(level,
                CitizenEmploymentService.workplaceId(HIRE_SOURCE_TYPE, HIRE_ROLE, boxPos),
                HIRE_SOURCE_TYPE, HIRE_ROLE, boxPos, "exchange_control_box_removed");
        // 楼里还有别的交易所控制箱就只清本箱数据，最后一个才注销整栋登记。
        ControlBoxRemovalSupport.settle(level, boxPos, building, ModBlocks.EXCHANGE_CONTROL_BOX.get());
    }

    /**
     * isExchangeControlBox: 坐标处是否为交易所控制箱。
     */
    public static boolean isExchangeControlBox(ServerLevel level, BlockPos pos) {
        return level != null && pos != null && level.isLoaded(pos)
                && level.getBlockState(pos).is(ModBlocks.EXCHANGE_CONTROL_BOX.get());
    }
}
