package common.cn.nsimu.simukraft.bank;

import common.cn.nsimu.simukraft.building.BuildingCatalog;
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
 * BankControlBoxService: 银行控制箱绑定、柜员岗位和视图。
 */
public final class BankControlBoxService {
    public static final String HIRE_SOURCE_TYPE = "bank_control_box";
    public static final String HIRE_ROLE = "teller";

    private BankControlBoxService() {
    }

    /**
     * buildView: 构建银行控制箱只读快照。
     */
    public static BankControlBoxView buildView(ServerLevel level, BlockPos boxPos, double cityFunds, double playerCash) {
        PlacedBuildingRecord building = resolveBuilding(level, boxPos);
        CitizenData teller = findAssignedTeller(level, boxPos);
        String statusKey = building == null
                ? "gui.simukraft.bank.status.no_building"
                : teller == null ? "gui.simukraft.bank.status.no_teller"
                : "gui.simukraft.bank.status.open";
        return new BankControlBoxView(
                boxPos,
                building != null,
                BuildingCatalog.localizedDisplayName(building),
                building != null ? building.cityId() : null,
                statusKey,
                teller != null,
                teller != null ? teller.uuid() : null,
                teller != null ? teller.name() : "",
                cityFunds,
                playerCash);
    }

    /**
     * resolveBuilding: 解析包含该控制箱且 JSON type 为银行的已完成公共建筑。
     */
    public static PlacedBuildingRecord resolveBuilding(ServerLevel level, BlockPos boxPos) {
        if (!isBankControlBox(level, boxPos)) {
            return null;
        }
        // 银行可能和别的公共建筑重叠，按登记过的主控制箱坐标定归属。
        return ControlBoxRemovalSupport.resolveOwner(boxPos,
                PlacedBuildingService.findAllContainedPos(level, boxPos).stream()
                        .filter(PublicBuildingTypes::isBank)
                        .toList());
    }

    /**
     * findAssignedTeller: 查询绑定柜员。
     */
    public static CitizenData findAssignedTeller(ServerLevel level, BlockPos boxPos) {
        return CitizenEmploymentService.findAssigned(level, HIRE_SOURCE_TYPE, HIRE_ROLE, boxPos).orElse(null);
    }

    /**
     * isOperational: 银行可办理业务。
     */
    public static boolean isOperational(ServerLevel level, BlockPos boxPos) {
        return resolveBuilding(level, boxPos) != null && findAssignedTeller(level, boxPos) != null;
    }

    /**
     * onRemoved: 拆除时解雇柜员并注销建筑。
     */
    public static void onRemoved(ServerLevel level, BlockPos boxPos) {
        if (level == null || boxPos == null) {
            return;
        }
        PlacedBuildingRecord building = resolveBuilding(level, boxPos);
        CitizenEmploymentService.fireAssigned(level,
                CitizenEmploymentService.workplaceId(HIRE_SOURCE_TYPE, HIRE_ROLE, boxPos),
                HIRE_SOURCE_TYPE, HIRE_ROLE, boxPos, "bank_control_box_removed");
        // 楼里还有别的银行控制箱就只清本箱数据，最后一个才注销整栋登记。
        ControlBoxRemovalSupport.settle(level, boxPos, building, ModBlocks.BANK_CONTROL_BOX.get());
    }

    /**
     * isBankControlBox: 坐标处是否为银行控制箱。
     */
    public static boolean isBankControlBox(ServerLevel level, BlockPos pos) {
        return level != null && pos != null && level.isLoaded(pos)
                && level.getBlockState(pos).is(ModBlocks.BANK_CONTROL_BOX.get());
    }
}
