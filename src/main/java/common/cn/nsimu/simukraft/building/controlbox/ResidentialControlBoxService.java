package common.cn.nsimu.simukraft.building.controlbox;

import common.cn.nsimu.simukraft.building.*;
import common.cn.nsimu.simukraft.citizen.CitizenManager;
import common.cn.nsimu.simukraft.citizen.CitizenService;
import common.cn.nsimu.simukraft.city.CityService;
import common.cn.nsimu.simukraft.city.poi.CityPoiData;
import common.cn.nsimu.simukraft.city.poi.CityPoiManager;
import common.cn.nsimu.simukraft.city.poi.CityPoiType;
import common.cn.nsimu.simukraft.economy.EconomyService;
import common.cn.nsimu.simukraft.economy.ResidentialRentService;
import common.cn.nsimu.simukraft.registry.ModBlocks;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;


public final class ResidentialControlBoxService {
    private ResidentialControlBoxService() {
    }

    /**
     * onRemoved：控制箱被移除时清理住户、停用POI并注销建筑记录。
     * <p>楼里还有别的住宅控制箱时不驱逐住户：楼还在，人还住着。
     */
    public static void onRemoved(ServerLevel level, BlockPos boxPos) {
        PlacedBuildingRecord building = resolveBuilding(level, boxPos);
        if (building == null) return;
        ControlBoxRemovalSupport.RemovalDecision decision =
                ControlBoxRemovalSupport.decide(level, boxPos, building, ModBlocks.RESIDENTIAL_CONTROL_BOX.get());
        if (!decision.releaseBuilding()) {
            ControlBoxRemovalSupport.keep(level, building, decision);
            return;
        }
        CityPoiManager poiManager = CityPoiManager.get(level);
        CitizenManager citizenManager = CitizenManager.get(level);
        // 收集该建筑所有住宅POI的ID
        Set<UUID> residentialPoiIds = building.poiInstances().stream()
                .filter(instance -> instance.poiType() == CityPoiType.RESIDENTIAL)
                .map(instance -> poiManager.getPoiAt(instance.worldPos()))
                .filter(poi -> poi != null)
                .map(CityPoiData::poiId)
                .collect(java.util.stream.Collectors.toSet());
        // 驱逐住户：清除homeId引用
        citizenManager.allCitizens().stream()
                .filter(citizen -> citizen.homeId() != null && residentialPoiIds.contains(citizen.homeId()))
                .forEach(citizen -> {
                    citizen.setHomeId(null);
                    common.cn.nsimu.simukraft.city.DistrictOwnershipSync.applyCitizen(level, citizen);
                    CitizenService.save(level, citizen.uuid());
                });
        // 停用所有住宅POI 并注销建筑记录（release 内部按 poiInstances 逐个停用）
        ControlBoxRemovalSupport.release(level, building);
    }

    public static ResidentialControlBoxView buildView(ServerLevel level, BlockPos controlBoxPos) {
        PlacedBuildingRecord building = resolveBuilding(level, controlBoxPos);
        List<CityPoiData> bedPois = resolveBedPois(level, building);
        int capacity = bedPois.size();
        List<ResidentialControlBoxView.ResidentEntry> residents = resolveResidents(level, bedPois);
        List<BlockPos> residentialPoiPositions = bedPois.stream()
                .map(poi -> poi.pos().immutable())
                .distinct()
                .toList();
        String buildingName = building != null && !BuildingCatalog.localizedDisplayName(building).isBlank()
                ? BuildingCatalog.localizedDisplayName(building)
                : "gui.residential_control_box.unknown_building";
        BlockPos min = building != null ? building.minPos() : BlockPos.ZERO;
        BlockPos max = building != null ? building.maxPos() : BlockPos.ZERO;
        BuildingIntegrityService.IntegrityPreview integrity = BuildingIntegrityService.preview(level, building);
        List<ResidentialControlBoxView.UnitView> units = buildUnitViews(building, bedPois, level);
        return new ResidentialControlBoxView(
                controlBoxPos.immutable(),
                buildingName,
                "gui.residential_control_box.building_type",
                residents.size(),
                capacity,
                residents,
                building != null,
                min,
                max,
                residentialPoiPositions,
                integrity.available(),
                integrity.percent(),
                integrity.repairableBlocks(),
                integrity.manualRepairBlocks(),
                integrity.repairCost(),
                building == null || ResidentialOccupancyService.isOccupancyAllowed(level, building.buildingId()),
                building != null ? ResidentialRentService.rentForBuilding(building) : 0.0D,
                units
        );
    }

    public static PlacedBuildingRecord findBuilding(ServerLevel level, BlockPos controlBoxPos) {
        return resolveBuilding(level, controlBoxPos);
    }

    /**
     * canManageBuilding: 城市官员或管理员权限才能驱离和改入住开关。
     */
    public static boolean canManageBuilding(ServerLevel level, ServerPlayer player, PlacedBuildingRecord building) {
        if (level == null || player == null || building == null || building.cityId() == null) {
            return false;
        }
        return player.hasPermissions(2) || CityService.canManageCity(level, building.cityId(), player.getUUID());
    }

    /**
     * toggleOccupancy: 切换该住宅是否允许被分配系统入住。
     */
    public static boolean toggleOccupancy(ServerLevel level, PlacedBuildingRecord building) {
        if (level == null || building == null) {
            return false;
        }
        boolean next = !ResidentialOccupancyService.isOccupancyAllowed(level, building.buildingId());
        ResidentialOccupancyService.setOccupancyAllowed(level, building.buildingId(), next);
        return next;
    }

    /**
     * evictResidents: 按该建筑租金扣费后清除本楼全部住户。
     */
    public static EvictResult evictResidents(ServerLevel level, ServerPlayer player, PlacedBuildingRecord building) {
        if (level == null || building == null || building.cityId() == null) {
            return new EvictResult(EvictResult.Status.NO_BUILDING, 0, 0.0D);
        }
        List<ResidentialControlBoxView.ResidentEntry> residents = resolveResidents(level, resolveBedPois(level, building));
        if (residents.isEmpty()) {
            return new EvictResult(EvictResult.Status.NO_RESIDENTS, 0, 0.0D);
        }
        double cost = EconomyService.normalizeAmount(ResidentialRentService.rentForBuilding(building));
        if (cost > 0.0D && !EconomyService.canAfford(level, building.cityId(), cost)) {
            return new EvictResult(EvictResult.Status.NOT_ENOUGH_FUNDS, 0, cost);
        }
        if (cost > 0.0D && !EconomyService.withdrawCityFunds(level, building.cityId(), player, cost, "residential_eviction")) {
            return new EvictResult(EvictResult.Status.NOT_ENOUGH_FUNDS, 0, cost);
        }
        for (ResidentialControlBoxView.ResidentEntry resident : residents) {
            CitizenService.setHome(level, resident.citizenId(), null);
        }
        return EvictResult.success(residents.size(), cost);
    }

    /**
     * EvictResult: 驱离结果，供网络层选择提示。
     */
    public record EvictResult(Status status, int evictedCount, double cost) {
        public static EvictResult success(int evictedCount, double cost) {
            return new EvictResult(Status.SUCCESS, evictedCount, cost);
        }

        public enum Status {
            SUCCESS,
            NO_RESIDENTS,
            NOT_ENOUGH_FUNDS,
            NO_BUILDING
        }
    }

    private static PlacedBuildingRecord resolveBuilding(ServerLevel level, BlockPos controlBoxPos) {
        PlacedBuildingRecord byControlBoxPoi = PlacedBuildingService.findByPoiPos(level, controlBoxPos);
        if (byControlBoxPoi != null) {
            return byControlBoxPoi;
        }
        PlacedBuildingRecord byRecordedControlBox = findByRecordedControlBox(level, controlBoxPos);
        if (byRecordedControlBox != null) {
            return byRecordedControlBox;
        }
        return PlacedBuildingService.findByContainedPos(level, controlBoxPos);
    }

    private static PlacedBuildingRecord findByRecordedControlBox(ServerLevel level, BlockPos controlBoxPos) {
        for (PlacedBuildingRecord building : PlacedBuildingService.getBuildings(level)) {
            // 控制箱一定落在所属建筑的包围盒内，先按边界筛掉无关建筑，避免遍历全维度体素。
            if (!intersects(building, controlBoxPos)) {
                continue;
            }
            boolean containsControlBoxBlock = building.blocks().stream()
                    .anyMatch(block -> controlBoxPos.equals(block.relativePos()) && block.state().is(ModBlocks.RESIDENTIAL_CONTROL_BOX.get()));
            if (containsControlBoxBlock) {
                return building;
            }
        }
        return null;
    }

    private static boolean intersects(PlacedBuildingRecord building, BlockPos pos) {
        BlockPos min = building.minPos();
        BlockPos max = building.maxPos();
        return min != null && max != null
                && pos.getX() >= Math.min(min.getX(), max.getX()) && pos.getX() <= Math.max(min.getX(), max.getX())
                && pos.getY() >= Math.min(min.getY(), max.getY()) && pos.getY() <= Math.max(min.getY(), max.getY())
                && pos.getZ() >= Math.min(min.getZ(), max.getZ()) && pos.getZ() <= Math.max(min.getZ(), max.getZ());
    }

    private static List<ResidentialControlBoxView.UnitView> buildUnitViews(
            PlacedBuildingRecord building, List<CityPoiData> bedPois, ServerLevel level) {
        if (building == null || building.unitInstances().isEmpty()) return List.of();
        Map<UUID, String> unitLabels = new LinkedHashMap<>();
        Map<UUID, UUID> unitIdByPoi = new HashMap<>();
        Map<UUID, List<ResidentialControlBoxView.ResidentEntry>> residentsByUnit = new LinkedHashMap<>();
        Map<UUID, Integer> bedCountByUnit = new HashMap<>();
        for (var unit : building.unitInstances()) {
            unitLabels.put(unit.unitId(), unit.label());
            residentsByUnit.put(unit.unitId(), new ArrayList<>());
            // 床位数按单元定义计，与下面只统计在用床位无关。
            bedCountByUnit.put(unit.unitId(), unit.poiIds().size());
            for (UUID poiId : unit.poiIds()) {
                unitIdByPoi.put(poiId, unit.unitId());
            }
        }
        // 居民按床位 POI 归一次组，避免每张床都重扫一遍全城居民。
        Map<UUID, List<ResidentialControlBoxView.ResidentEntry>> residentsByPoi = new HashMap<>();
        for (var citizen : CitizenManager.get(level).allCitizens()) {
            if (citizen.dead() || citizen.homeId() == null || !unitIdByPoi.containsKey(citizen.homeId())) {
                continue;
            }
            residentsByPoi.computeIfAbsent(citizen.homeId(), ignored -> new ArrayList<>())
                    .add(new ResidentialControlBoxView.ResidentEntry(citizen.uuid(), citizen.name()));
        }
        for (CityPoiData poi : bedPois) {
            UUID unitId = unitIdByPoi.get(poi.poiId());
            List<ResidentialControlBoxView.ResidentEntry> found = unitId == null ? null : residentsByPoi.get(poi.poiId());
            if (found != null) {
                residentsByUnit.get(unitId).addAll(found);
            }
        }
        return unitLabels.entrySet().stream()
                .map(e -> new ResidentialControlBoxView.UnitView(
                        e.getKey(), e.getValue(),
                        bedCountByUnit.get(e.getKey()),
                        residentsByUnit.get(e.getKey())))
                .toList();
    }

    private static List<CityPoiData> resolveBedPois(ServerLevel level, PlacedBuildingRecord building) {
        if (building == null) {
            return List.of();
        }
        CityPoiManager manager = CityPoiManager.get(level);
        List<CityPoiData> registeredPois = building.poiInstances().stream()
                .filter(instance -> instance.poiType() == CityPoiType.RESIDENTIAL)
                .map(instance -> manager.getPoiAt(instance.worldPos()))
                .filter(registeredPoi -> registeredPoi != null && registeredPoi.active() && registeredPoi.type() == CityPoiType.RESIDENTIAL && isRedBedHead(level.getBlockState(registeredPoi.pos())))
                .toList();
        if (!registeredPois.isEmpty()) {
            return registeredPois;
        }
        return repairMissingBedPois(level, building, manager);
    }

    private static List<CityPoiData> repairMissingBedPois(ServerLevel level, PlacedBuildingRecord building, CityPoiManager manager) {
        if (building.cityId() == null) {
            return List.of();
        }
        List<BuildingPoiInstance> bedPoiInstances = BuilderConstructionService.resolveResidentialBedPois(building);
        if (bedPoiInstances.isEmpty()) {
            return List.of();
        }
        List<CityPoiData> repaired = bedPoiInstances.stream()
                .map(instance -> manager.registerPoi(stablePoiId(instance, building.dimensionId()), building.cityId(), instance.worldPos(), CityPoiType.RESIDENTIAL, instance.capacity()))
                .toList();
        PlacedBuildingService.register(level, new PlacedBuildingRecord(
                building.buildingId(),
                building.cityId(),
                building.dimensionId(),
                building.category(),
                building.buildingFileName(),
                building.displayName(),
                building.amount(),
                building.structureFileName(),
                building.facing(),
                building.worldOrigin(),
                building.structureAnchor(),
                building.minPos(),
                building.maxPos(),
                building.completedAt(),
                building.blocks(),
                building.poiDefinitions(),
                mergePoiInstances(building.poiInstances(), bedPoiInstances),
                building.unitDefinitions(),
                building.unitInstances()
        ).withDistrictId(building.districtId()).withControlBox(building.controlBoxPos()));
        return repaired;
    }

    private static List<BuildingPoiInstance> mergePoiInstances(List<BuildingPoiInstance> existing, List<BuildingPoiInstance> additions) {
        java.util.LinkedHashMap<String, BuildingPoiInstance> merged = new java.util.LinkedHashMap<>();
        existing.forEach(instance -> merged.put(instance.key(), instance));
        additions.forEach(instance -> merged.putIfAbsent(instance.key(), instance));
        return List.copyOf(merged.values());
    }

    private static UUID stablePoiId(BuildingPoiInstance instance, String dimensionId) {
        try {
            return UUID.fromString(instance.key());
        } catch (IllegalArgumentException exception) {
            String scope = dimensionId == null || dimensionId.isBlank() ? "minecraft:overworld" : dimensionId;
            return UUID.nameUUIDFromBytes((scope + ":" + instance.poiType().name() + "@" + instance.worldPos().toShortString()).getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
    }

    private static List<ResidentialControlBoxView.ResidentEntry> resolveResidents(ServerLevel level, List<CityPoiData> bedPois) {
        Set<UUID> homePoiIds = bedPois.stream().map(CityPoiData::poiId).collect(java.util.stream.Collectors.toSet());
        if (homePoiIds.isEmpty()) {
            return List.of();
        }
        return CitizenManager.get(level).allCitizens().stream()
                .filter(citizen -> !citizen.dead())
                .filter(citizen -> homePoiIds.contains(citizen.homeId()))
                .sorted(Comparator.comparing(citizen -> safeName(citizen.name())))
                .map(citizen -> new ResidentialControlBoxView.ResidentEntry(citizen.uuid(), safeName(citizen.name())))
                .toList();
    }

    private static String safeName(String name) {
        return name == null || name.isBlank() ? "entity.simukraft.citizen" : name;
    }

    private static boolean isRedBedHead(BlockState state) {
        return state.is(Blocks.RED_BED)
                && (!state.hasProperty(BlockStateProperties.BED_PART)
                || state.getValue(BlockStateProperties.BED_PART) == BedPart.HEAD);
    }
}
