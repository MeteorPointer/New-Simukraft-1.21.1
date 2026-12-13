package common.cn.nsimu.simukraft.building;

import net.minecraft.core.BlockPos;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * 已建成建筑的登记记录。
 *
 * <p>{@code controlBoxPos} 是这栋建筑的主控制箱位置。旧存档可能为空，此时退回"按包围盒包含"
 * 的老判定；拆箱时若发现主箱被拆而建筑里还有别的同类控制箱，会把它提升为新的主箱。
 */
public record PlacedBuildingRecord(UUID buildingId,
                                   UUID cityId,
                                   UUID districtId,
                                   String dimensionId,
                                   String category,
                                   String buildingFileName,
                                   String displayName,
                                   String amount,
                                   String structureFileName,
                                   String facing,
                                   BlockPos worldOrigin,
                                   BlockPos structureAnchor,
                                   BlockPos minPos,
                                   BlockPos maxPos,
                                   long completedAt,
                                   BuildingVoxelSnapshot voxels,
                                   List<BuildingPoiDefinition> poiDefinitions,
                                   List<BuildingPoiInstance> poiInstances,
                                   List<BuildingUnitDefinition> unitDefinitions,
                                   List<BuildingUnitInstance> unitInstances,
                                   BlockPos controlBoxPos) {
    public PlacedBuildingRecord {
        voxels = voxels != null ? voxels : BuildingVoxelSnapshot.empty();
    }

    public PlacedBuildingRecord(UUID buildingId,
                                UUID cityId,
                                String dimensionId,
                                String category,
                                String buildingFileName,
                                String displayName,
                                String amount,
                                String structureFileName,
                                String facing,
                                BlockPos worldOrigin,
                                BlockPos structureAnchor,
                                BlockPos minPos,
                                BlockPos maxPos,
                                long completedAt,
                                List<BuildingBlockData> blocks,
                                List<BuildingPoiDefinition> poiDefinitions,
                                List<BuildingPoiInstance> poiInstances,
                                List<BuildingUnitDefinition> unitDefinitions,
                                List<BuildingUnitInstance> unitInstances) {
        this(buildingId, cityId, null, dimensionId, category, buildingFileName, displayName, amount, structureFileName, facing,
                worldOrigin, structureAnchor, minPos, maxPos, completedAt, BuildingVoxelSnapshot.of(blocks),
                poiDefinitions, poiInstances, unitDefinitions, unitInstances, null);
    }

    public PlacedBuildingRecord(UUID buildingId,
                                UUID cityId,
                                UUID districtId,
                                String dimensionId,
                                String category,
                                String buildingFileName,
                                String displayName,
                                String amount,
                                String structureFileName,
                                String facing,
                                BlockPos worldOrigin,
                                BlockPos structureAnchor,
                                BlockPos minPos,
                                BlockPos maxPos,
                                long completedAt,
                                List<BuildingBlockData> blocks,
                                List<BuildingPoiDefinition> poiDefinitions,
                                List<BuildingPoiInstance> poiInstances,
                                List<BuildingUnitDefinition> unitDefinitions,
                                List<BuildingUnitInstance> unitInstances) {
        this(buildingId, cityId, districtId, dimensionId, category, buildingFileName, displayName, amount, structureFileName,
                facing, worldOrigin, structureAnchor, minPos, maxPos, completedAt, BuildingVoxelSnapshot.of(blocks),
                poiDefinitions, poiInstances, unitDefinitions, unitInstances, null);
    }

    public List<BuildingBlockData> blocks() {
        return voxels.blocks();
    }

    /**
     * withDistrictId: 复制建筑记录并替换分区归属，其它字段保持不变。
     */
    public PlacedBuildingRecord withDistrictId(UUID districtId) {
        if (Objects.equals(this.districtId, districtId)) {
            return this;
        }
        return new PlacedBuildingRecord(buildingId, cityId, districtId, dimensionId, category, buildingFileName,
                displayName, amount, structureFileName, facing, worldOrigin, structureAnchor, minPos, maxPos,
                completedAt, voxels, poiDefinitions, poiInstances, unitDefinitions, unitInstances, controlBoxPos);
    }

    /**
     * withControlBox: 复制建筑记录并替换主控制箱位置，传 null 表示退回包围盒判定。
     */
    public PlacedBuildingRecord withControlBox(BlockPos controlBoxPos) {
        if (Objects.equals(this.controlBoxPos, controlBoxPos)) {
            return this;
        }
        return new PlacedBuildingRecord(buildingId, cityId, districtId, dimensionId, category, buildingFileName,
                displayName, amount, structureFileName, facing, worldOrigin, structureAnchor, minPos, maxPos,
                completedAt, voxels, poiDefinitions, poiInstances, unitDefinitions, unitInstances, controlBoxPos);
    }
}
