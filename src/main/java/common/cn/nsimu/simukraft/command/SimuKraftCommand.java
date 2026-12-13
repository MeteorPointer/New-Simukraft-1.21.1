package common.cn.nsimu.simukraft.command;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import common.cn.nsimu.simukraft.building.BuildingBuiltinResourceService;
import common.cn.nsimu.simukraft.building.BuildingCatalog;
import common.cn.nsimu.simukraft.building.BuildingPackageCatalog;
import common.cn.nsimu.simukraft.building.PlacedBuildingRecord;
import common.cn.nsimu.simukraft.building.PlacedBuildingService;
import common.cn.nsimu.simukraft.building.controlbox.ControlBoxRemovalSupport;
import common.cn.nsimu.simukraft.citizen.*;
import common.cn.nsimu.simukraft.city.*;
import common.cn.nsimu.simukraft.city.poi.CityPoiData;
import common.cn.nsimu.simukraft.city.poi.CityPoiManager;
import common.cn.nsimu.simukraft.city.poi.CityPoiService;
import common.cn.nsimu.simukraft.city.poi.CityPoiType;
import common.cn.nsimu.simukraft.commercial.CommercialBoxManager;
import common.cn.nsimu.simukraft.commercial.CommercialDefinitionLoader;
import common.cn.nsimu.simukraft.commercial.CommercialStockManager;
import common.cn.nsimu.simukraft.config.ServerConfig;
import common.cn.nsimu.simukraft.economy.EconomyService;
import common.cn.nsimu.simukraft.economy.FinanceGateway;
import common.cn.nsimu.simukraft.entity.CitizenEntity;
import common.cn.nsimu.simukraft.farmland.FarmlandBoxManager;
import common.cn.nsimu.simukraft.industrial.IndustrialBoxManager;
import common.cn.nsimu.simukraft.industrial.IndustrialDefinitionLoader;
import common.cn.nsimu.simukraft.job.CityJobType;
import common.cn.nsimu.simukraft.logistics.LogisticsManager;
import common.cn.nsimu.simukraft.medical.DiseaseType;
import common.cn.nsimu.simukraft.medical.MedicalDefinitionLoader;
import common.cn.nsimu.simukraft.medical.MedicalService;
import common.cn.nsimu.simukraft.mineraldrilling.MineralDrillingBoxManager;
import common.cn.nsimu.simukraft.mineraldrilling.MineralDrillingDefinitionLoader;
import common.cn.nsimu.simukraft.virtualvein.VirtualVeinDefinitionLoader;
import common.cn.nsimu.simukraft.virtualvein.VirtualVeinFieldResolver;
import common.cn.nsimu.simukraft.virtualvein.VirtualVeinLocator;
import common.cn.nsimu.simukraft.virtualvein.VirtualVeinSlot;
import common.cn.nsimu.simukraft.network.building.BuildingCacheReloadPacket;
import common.cn.nsimu.simukraft.network.guidebook.ReloadGuideBookPacket;
import common.cn.nsimu.simukraft.network.hud.HudSyncService;
import common.cn.nsimu.simukraft.network.mail.MailStateService;
import common.cn.nsimu.simukraft.network.mail.MailWeeklyReportService;
import common.cn.nsimu.simukraft.path.CitizenNavigationService;
import common.cn.nsimu.simukraft.path.report.PathReportService;
import common.cn.nsimu.simukraft.path.report.PathReportWriter;
import common.cn.nsimu.simukraft.path.CitizenWanderService;
import common.cn.nsimu.simukraft.path.MovementIntent;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.commands.arguments.coordinates.Vec3Argument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.ChatFormatting;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;


public final class SimuKraftCommand {
    private static final double GOLDEN_ANGLE = Math.PI * (3.0D - Math.sqrt(5.0D));

    private SimuKraftCommand() {
    }

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        var root = Commands.literal("simukraft");
        root.then(Commands.literal("reload")
                .requires(source -> source.hasPermission(2))
                .executes(context -> reload(context.getSource()))
                .then(Commands.literal("database")
                        .executes(context -> reloadDatabase(context.getSource()))));
        // buildings 单独注册，不继承 reload 的 OP 限制，非 OP 可执行但仅覆写本地文件
        root.then(Commands.literal("reload")
                .then(Commands.literal("buildings")
                        .executes(context -> reloadOfficialBuildings(context.getSource()))));
        root.then(Commands.literal("storage")
                .requires(source -> source.hasPermission(2))
                .executes(context -> storageStats(context.getSource())));
        // 控制箱与建筑登记的绑定丢了（老存档没有主箱坐标、或拆箱逻辑出过岔子）时的手动修复入口。
        root.then(Commands.literal("building")
                .requires(source -> source.hasPermission(2))
                .then(Commands.literal("relink")
                        .executes(context -> relinkBuilding(context.getSource()))));
        root.then(Commands.literal("finance")
                .requires(source -> source.hasPermission(2))
                .then(Commands.literal("test")
                        .executes(context -> testFinanceGateway(context.getSource())))
                .then(Commands.literal("report")
                        .then(Commands.literal("test")
                                .executes(context -> testFinanceReport(context.getSource())))));
        root.then(Commands.literal("city")
                .then(Commands.literal("permission")
                        .then(Commands.literal("accept")
                                .then(Commands.argument("inviteId", StringArgumentType.word())
                                        .executes(context -> respondPermissionInvite(
                                                context.getSource(),
                                                StringArgumentType.getString(context, "inviteId"),
                                                true))))
                        .then(Commands.literal("reject")
                                .then(Commands.argument("inviteId", StringArgumentType.word())
                                        .executes(context -> respondPermissionInvite(
                                                context.getSource(),
                                                StringArgumentType.getString(context, "inviteId"),
                                                false)))))
                .then(Commands.literal("mayor")
                        .requires(source -> source.hasPermission(2))
                        .then(Commands.literal("transfer")
                                .then(Commands.argument("from", EntityArgument.player())
                                        .then(Commands.argument("to", EntityArgument.player())
                                                .executes(context -> transferMayor(
                                                        context.getSource(),
                                                        EntityArgument.getPlayer(context, "from"),
                                                        EntityArgument.getPlayer(context, "to"))))))
                        .then(Commands.literal("transfer-by-name")
                                .then(Commands.argument("cityName", StringArgumentType.string())
                                        .then(Commands.argument("to", EntityArgument.player())
                                                .executes(context -> transferMayorByName(
                                                        context.getSource(),
                                                        StringArgumentType.getString(context, "cityName"),
                                                        EntityArgument.getPlayer(context, "to")))))))
                .then(Commands.literal("funds")
                        .requires(source -> source.hasPermission(2))
                        .then(Commands.literal("add")
                                .then(Commands.argument("amount", DoubleArgumentType.doubleArg(0.01D))
                                        .executes(context -> addFundsToSelfCity(
                                                context.getSource(),
                                                DoubleArgumentType.getDouble(context, "amount")))
                                        .then(Commands.argument("player", EntityArgument.player())
                                                .executes(context -> addFundsToPlayerCity(
                                                        context.getSource(),
                                                        DoubleArgumentType.getDouble(context, "amount"),
                                                        EntityArgument.getPlayer(context, "player"))))))
                        .then(Commands.literal("remove")
                                .then(Commands.argument("amount", DoubleArgumentType.doubleArg(0.01D))
                                        .executes(context -> removeFundsFromSelfCity(
                                                context.getSource(),
                                                DoubleArgumentType.getDouble(context, "amount")))
                                        .then(Commands.argument("player", EntityArgument.player())
                                                .executes(context -> removeFundsFromPlayerCity(
                                                        context.getSource(),
                                                        DoubleArgumentType.getDouble(context, "amount"),
                                                        EntityArgument.getPlayer(context, "player"))))))
                        .then(Commands.literal("set")
                                .then(Commands.argument("amount", DoubleArgumentType.doubleArg(0.0D))
                                        .executes(context -> setFundsForSelfCity(
                                                context.getSource(),
                                                DoubleArgumentType.getDouble(context, "amount")))
                                        .then(Commands.argument("player", EntityArgument.player())
                                                .executes(context -> setFundsForPlayerCity(
                                                        context.getSource(),
                                                        DoubleArgumentType.getDouble(context, "amount"),
                                                        EntityArgument.getPlayer(context, "player")))))))
                .then(Commands.literal("lv")
                        .requires(source -> source.hasPermission(2))
                        .then(Commands.argument("level", IntegerArgumentType.integer(
                                        CityLevelDefinition.MIN_LEVEL,
                                        CityLevelDefinition.MAX_LEVEL))
                                .executes(context -> upgradeSelfCity(
                                        context.getSource(),
                                        IntegerArgumentType.getInteger(context, "level")))))
        );
        root.then(Commands.literal("path")
                .requires(source -> source.hasPermission(2))
                .then(Commands.literal("test")
                        .then(Commands.argument("target", Vec3Argument.vec3())
                                .executes(context -> testNearestCitizenPath(
                                        context.getSource(),
                                        Vec3Argument.getVec3(context, "target"))))
                        .then(Commands.argument("citizen", EntityArgument.entity())
                                .then(Commands.argument("target", Vec3Argument.vec3())
                                        .executes(context -> testSelectedCitizenPath(
                                                context.getSource(),
                                                EntityArgument.getEntity(context, "citizen"),
                                                Vec3Argument.getVec3(context, "target"))))))
                .then(Commands.literal("stress")
                        .then(Commands.argument("target", Vec3Argument.vec3())
                                .executes(context -> stressCityPath(
                                        context.getSource(),
                                        Vec3Argument.getVec3(context, "target"),
                                        -1))
                                .then(Commands.argument("spreadRadius", IntegerArgumentType.integer(0, 128))
                                        .executes(context -> stressCityPath(
                                                context.getSource(),
                                                Vec3Argument.getVec3(context, "target"),
                                                IntegerArgumentType.getInteger(context, "spreadRadius"))))))
                .then(Commands.literal("wander")
                        .executes(context -> wanderCityCitizens(context.getSource(), 12))
                        .then(Commands.argument("radius", IntegerArgumentType.integer(4, 64))
                                .executes(context -> wanderCityCitizens(
                                        context.getSource(),
                                        IntegerArgumentType.getInteger(context, "radius")))))
                .then(Commands.literal("matrix")
                        .executes(context -> matrixHomeCityPath(context.getSource(), 3))
                        .then(Commands.argument("spacing", IntegerArgumentType.integer(1, 16))
                                .executes(context -> matrixHomeCityPath(
                                        context.getSource(),
                                        IntegerArgumentType.getInteger(context, "spacing")))))
                .then(Commands.literal("report")
                        .then(Commands.literal("start")
                                .executes(context -> pathReportStart(context.getSource())))
                        .then(Commands.literal("stop")
                                .executes(context -> pathReportStop(context.getSource()))))
                .then(Commands.literal("status")
                        .executes(context -> pathStatus(context.getSource())))
                .then(Commands.literal("clear")
                        .executes(context -> clearPathDebug(context.getSource()))));
        var pregnancyCommand = Commands.literal("pregnancy");
        var pregnancyStartCommand = Commands.literal("start");
        pregnancyStartCommand.then(Commands.argument("citizen", EntityArgument.entity())
                .executes(context -> startNpcPregnancy(
                        context.getSource(), EntityArgument.getEntity(context, "citizen"))));
        pregnancyCommand.then(pregnancyStartCommand);

        var pregnancyProgressCommand = Commands.literal("progress");
        var pregnancyProgressAddCommand = Commands.literal("add");
        pregnancyProgressAddCommand.then(Commands.argument("citizen", EntityArgument.entity())
                .then(Commands.argument("days", IntegerArgumentType.integer(1, 3))
                        .executes(context -> changeNpcPregnancyProgress(
                                context.getSource(),
                                EntityArgument.getEntity(context, "citizen"),
                                IntegerArgumentType.getInteger(context, "days")))));
        pregnancyProgressCommand.then(pregnancyProgressAddCommand);

        var pregnancyProgressRemoveCommand = Commands.literal("remove");
        pregnancyProgressRemoveCommand.then(Commands.argument("citizen", EntityArgument.entity())
                .then(Commands.argument("days", IntegerArgumentType.integer(1, 3))
                        .executes(context -> changeNpcPregnancyProgress(
                                context.getSource(),
                                EntityArgument.getEntity(context, "citizen"),
                                -IntegerArgumentType.getInteger(context, "days")))));
        pregnancyProgressCommand.then(pregnancyProgressRemoveCommand);
        pregnancyCommand.then(pregnancyProgressCommand);

        root.then(Commands.literal("npc")
                .requires(source -> source.hasPermission(2))
                .then(Commands.literal("spawn")
                        .then(Commands.argument("count", IntegerArgumentType.integer(1, 500))
                                .executes(context -> spawnCitizensInSelfCity(
                                        context.getSource(),
                                        IntegerArgumentType.getInteger(context, "count")))))
                .then(Commands.literal("disease")
                        .then(Commands.literal("set")
                                .then(Commands.argument("citizen", EntityArgument.entity())
                                        .then(Commands.argument("disease", StringArgumentType.word())
                                                .suggests((context, builder) -> SharedSuggestionProvider.suggest(
                                                        List.of("generic", "cold", "flu", "food_poisoning"), builder))
                                                .executes(context -> setCitizenDisease(
                                                        context.getSource(),
                                                        EntityArgument.getEntity(context, "citizen"),
                                                        StringArgumentType.getString(context, "disease"))))))
                        .then(Commands.literal("clear")
                                .then(Commands.argument("citizen", EntityArgument.entity())
                                        .executes(context -> clearCitizenDisease(
                                                context.getSource(),
                                                EntityArgument.getEntity(context, "citizen"))))))
                .then(Commands.literal("hunger")
                        .then(Commands.literal("set")
                                .then(Commands.argument("citizen", EntityArgument.entity())
                                        .then(Commands.argument("hunger", IntegerArgumentType.integer(0, 20))
                                                .executes(context -> setNpcHunger(
                                                        context.getSource(),
                                                        EntityArgument.getEntity(context, "citizen"),
                                                        IntegerArgumentType.getInteger(context, "hunger")))))))
                .then(pregnancyCommand)
                .then(Commands.literal("xp")
                        .then(Commands.literal("add")
                                .then(Commands.argument("citizen", EntityArgument.entity())
                                        .then(Commands.argument("amount", IntegerArgumentType.integer(1))
                                                .executes(context -> addNpcXp(
                                                        context.getSource(),
                                                        EntityArgument.getEntity(context, "citizen"),
                                                        IntegerArgumentType.getInteger(context, "amount"))))))
                        .then(Commands.literal("remove")
                                .then(Commands.argument("citizen", EntityArgument.entity())
                                        .then(Commands.argument("amount", IntegerArgumentType.integer(1))
                                                .executes(context -> removeNpcXp(
                                                        context.getSource(),
                                                        EntityArgument.getEntity(context, "citizen"),
                                                        IntegerArgumentType.getInteger(context, "amount"))))))
                        .then(Commands.literal("set")
                                .then(Commands.argument("citizen", EntityArgument.entity())
                                        .then(Commands.argument("amount", IntegerArgumentType.integer(0))
                                                .executes(context -> setNpcXp(
                                                        context.getSource(),
                                                        EntityArgument.getEntity(context, "citizen"),
                                                        IntegerArgumentType.getInteger(context, "amount")))))))
                .then(Commands.literal("level")
                        .then(Commands.literal("add")
                                .then(Commands.argument("citizen", EntityArgument.entity())
                                        .then(Commands.argument("count", IntegerArgumentType.integer(1))
                                                .executes(context -> addNpcLevel(
                                                        context.getSource(),
                                                        EntityArgument.getEntity(context, "citizen"),
                                                        IntegerArgumentType.getInteger(context, "count"))))))
                        .then(Commands.literal("remove")
                                .then(Commands.argument("citizen", EntityArgument.entity())
                                        .then(Commands.argument("count", IntegerArgumentType.integer(1))
                                                .executes(context -> removeNpcLevel(
                                                        context.getSource(),
                                                        EntityArgument.getEntity(context, "citizen"),
                                                        IntegerArgumentType.getInteger(context, "count"))))))
                        .then(Commands.literal("set")
                                .then(Commands.argument("citizen", EntityArgument.entity())
                                        .then(Commands.argument("level", IntegerArgumentType.integer(1))
                                                .executes(context -> setNpcLevel(
                                                        context.getSource(),
                                                        EntityArgument.getEntity(context, "citizen"),
                                                        IntegerArgumentType.getInteger(context, "level"))))))));
        root.then(Commands.literal("vein")
                .requires(source -> source.hasPermission(2))
                .then(Commands.literal("find")
                        .then(Commands.argument("vein", StringArgumentType.word())
                                .suggests((context, builder) -> SharedSuggestionProvider.suggest(
                                        VirtualVeinLocator.suggestionIds(), builder))
                                .executes(context -> findNearestVein(
                                        context.getSource(),
                                        StringArgumentType.getString(context, "vein"),
                                        VirtualVeinLocator.DEFAULT_CELL_RADIUS))
                                .then(Commands.argument("radius", IntegerArgumentType.integer(1, VirtualVeinLocator.MAX_CELL_RADIUS))
                                        .executes(context -> findNearestVein(
                                                context.getSource(),
                                                StringArgumentType.getString(context, "vein"),
                                                IntegerArgumentType.getInteger(context, "radius")))))));
        dispatcher.register(root);
        dispatcher.register(Commands.literal("youjian")
                .then(Commands.literal("mail")
                        .then(Commands.literal("test")
                                .requires(source -> source.hasPermission(2))
                                .executes(context -> testMail(context.getSource())))
                        .then(Commands.literal("tutorial")
                                .then(Commands.literal("reset")
                                        .requires(source -> source.hasPermission(2))
                                        .executes(context -> resetMailTutorial(context.getSource()))))));
    }

    /** 发送一封测试邮件，验证服务端状态同步和客户端 HUD 提示。 */
    private static int testMail(CommandSourceStack source) {
        ServerPlayer player = source.getPlayer();
        if (player == null) {
            source.sendFailure(Component.translatable("message.simukraft.mail.test.player_only"));
            return 0;
        }
        int unread = common.cn.nsimu.simukraft.network.information.InformationGateway.sendTestMail(player);
        source.sendSuccess(() -> Component.translatable("message.simukraft.mail.test.sent", unread), false);
        return Command.SINGLE_SUCCESS;
    }

    /** 重置执行者的邮件教程状态，下次收到邮件时重新弹出。 */
    private static int resetMailTutorial(CommandSourceStack source) {
        ServerPlayer player = source.getPlayer();
        if (player == null) {
            source.sendFailure(Component.translatable("message.simukraft.mail.test.player_only"));
            return 0;
        }
        MailStateService.resetTutorial(player);
        source.sendSuccess(() -> Component.translatable("message.simukraft.mail.tutorial.reset"), false);
        return Command.SINGLE_SUCCESS;
    }

    /** 通过等额入账和扣款验证财政网关及流水，保持城市资金净额不变。 */
    private static int testFinanceGateway(CommandSourceStack source) {
        ServerPlayer player = source.getPlayer();
        if (player == null) {
            source.sendFailure(Component.translatable("message.simukraft.finance.test.player_only"));
            return 0;
        }
        ServerLevel level = player.serverLevel();
        Optional<CityData> city = CityService.findPlayerCity(level, player.getUUID());
        if (city.isEmpty()) {
            source.sendFailure(Component.translatable("message.simukraft.finance.test.no_city"));
            return 0;
        }
        double amount = 1.0D;
        double before = EconomyService.getCityBalance(level, city.get().cityId());
        if (!FinanceGateway.deposit(level, city.get().cityId(), player, amount, "finance_gateway_test_income")
                || !FinanceGateway.withdraw(level, city.get().cityId(), player, amount, "finance_gateway_test_expense")) {
            source.sendFailure(Component.translatable("message.simukraft.finance.test.failed"));
            return 0;
        }
        double after = EconomyService.getCityBalance(level, city.get().cityId());
        source.sendSuccess(() -> Component.translatable("message.simukraft.finance.test.success",
                city.get().cityName(), String.format(Locale.ROOT, "%.2f", before), String.format(Locale.ROOT, "%.2f", after)), false);
        return Command.SINGLE_SUCCESS;
    }

    /** 立即发送执行者所属城市的结算测试邮件。 */
    private static int testFinanceReport(CommandSourceStack source) {
        ServerPlayer player = source.getPlayer();
        if (player == null) {
            source.sendFailure(Component.translatable("message.simukraft.finance.report.player_only"));
            return 0;
        }
        if (!MailWeeklyReportService.sendTestReport(player)) {
            source.sendFailure(Component.translatable("message.simukraft.finance.report.no_city"));
            return 0;
        }
        source.sendSuccess(() -> Component.translatable("message.simukraft.finance.report.sent"), false);
        return Command.SINGLE_SUCCESS;
    }

    /**
     * findNearestVein: 在有限矿区格子里查找最近的指定矿脉。
     */
    private static int findNearestVein(CommandSourceStack source, String vein, int radius) {
        ServerPlayer player = source.getPlayer();
        if (player == null) {
            source.sendFailure(Component.translatable("message.simukraft.command.vein.player_required"));
            return 0;
        }
        ServerLevel level = player.serverLevel();
        if (!level.dimension().equals(net.minecraft.world.level.Level.OVERWORLD)) {
            source.sendFailure(Component.translatable("message.simukraft.command.vein.not_overworld"));
            return 0;
        }
        Optional<VirtualVeinLocator.NearestVein> found = VirtualVeinLocator.findNearest(
                level, player.blockPosition(), vein, radius);
        if (found.isEmpty()) {
            source.sendFailure(Component.translatable(
                    "message.simukraft.command.vein.not_found",
                    vein,
                    radius * VirtualVeinFieldResolver.FIELD_SIZE));
            return 0;
        }
        VirtualVeinLocator.NearestVein nearest = found.get();
        VirtualVeinSlot slot = nearest.slot();
        int x = nearest.key().centerX();
        int z = nearest.key().centerZ();
        String name = VirtualVeinDefinitionLoader.INSTANCE.localizedName(slot.veinId(), slot.displayName());
        Component coordinates = Component.literal(x + " " + slot.minY() + " " + z)
                .withStyle(style -> style.withColor(ChatFormatting.YELLOW)
                        .withClickEvent(new ClickEvent(ClickEvent.Action.SUGGEST_COMMAND, "/tp @s " + x + " " + slot.minY() + " " + z))
                        .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT,
                                Component.translatable("message.simukraft.command.vein.teleport_hint"))));
        source.sendSuccess(() -> Component.translatable(
                "message.simukraft.command.vein.found",
                name,
                coordinates,
                nearest.distanceBlocks(),
                slot.minY(),
                slot.maxY()), false);
        return Command.SINGLE_SUCCESS;
    }

    /**
     * addNpcXp：给选中 NPC 增加 XP。
     */
    private static int addNpcXp(CommandSourceStack source, Entity entity, int amount) {
        CitizenData citizen = resolveCommandCitizen(source, entity);
        if (citizen == null) return 0;
        ServerLevel level = (ServerLevel) entity.level();
        CitizenLevelService.LevelUpdateResult result = CitizenLevelService.addExperience(level, citizen.uuid(), CityJobType.RESIDENT, amount);
        CitizenSkillSnapshot after = result.after();
        source.sendSuccess(() -> Component.translatable("message.simukraft.command.npc_xp.added",
                citizen.name(), amount, result.before().xp(), after.xp(), after.level()), true);
        return Command.SINGLE_SUCCESS;
    }

    /**
     * removeNpcXp：从选中 NPC 扣除 XP（下限 0）。
     */
    private static int removeNpcXp(CommandSourceStack source, Entity entity, int amount) {
        CitizenData citizen = resolveCommandCitizen(source, entity);
        if (citizen == null) return 0;
        ServerLevel level = (ServerLevel) entity.level();
        CitizenLevelService.LevelUpdateResult result = CitizenLevelService.removeExperience(level, citizen.uuid(), CityJobType.RESIDENT, amount);
        CitizenSkillSnapshot after = result.after();
        source.sendSuccess(() -> Component.translatable("message.simukraft.command.npc_xp.removed",
                citizen.name(), amount, result.before().xp(), after.xp(), after.level()), true);
        return Command.SINGLE_SUCCESS;
    }

    /**
     * setNpcXp：将选中 NPC 的 XP 直接设为指定值。
     */
    private static int setNpcXp(CommandSourceStack source, Entity entity, int amount) {
        CitizenData citizen = resolveCommandCitizen(source, entity);
        if (citizen == null) return 0;
        ServerLevel level = (ServerLevel) entity.level();
        CitizenLevelService.LevelUpdateResult result = CitizenLevelService.setExperience(level, citizen.uuid(), CityJobType.RESIDENT, amount);
        CitizenSkillSnapshot after = result.after();
        source.sendSuccess(() -> Component.translatable("message.simukraft.command.npc_xp.set",
                citizen.name(), after.xp(), after.level()), true);
        return Command.SINGLE_SUCCESS;
    }

    /**
     * addNpcLevel：给选中 NPC 增加等级。
     */
    private static int addNpcLevel(CommandSourceStack source, Entity entity, int count) {
        CitizenData citizen = resolveCommandCitizen(source, entity);
        if (citizen == null) return 0;
        ServerLevel level = (ServerLevel) entity.level();
        CitizenSkillSnapshot current = CitizenLevelService.snapshot(citizen, CityJobType.RESIDENT);
        CitizenLevelService.LevelUpdateResult result = CitizenLevelService.setLevel(level, citizen.uuid(), CityJobType.RESIDENT, current.level() + count);
        source.sendSuccess(() -> Component.translatable("message.simukraft.command.npc_level.added",
                citizen.name(), count, result.before().level(), result.after().level()), true);
        return Command.SINGLE_SUCCESS;
    }

    /**
     * removeNpcLevel：从选中 NPC 扣除等级（下限 1）。
     */
    private static int removeNpcLevel(CommandSourceStack source, Entity entity, int count) {
        CitizenData citizen = resolveCommandCitizen(source, entity);
        if (citizen == null) return 0;
        ServerLevel level = (ServerLevel) entity.level();
        CitizenSkillSnapshot current = CitizenLevelService.snapshot(citizen, CityJobType.RESIDENT);
        CitizenLevelService.LevelUpdateResult result = CitizenLevelService.setLevel(level, citizen.uuid(), CityJobType.RESIDENT, current.level() - count);
        source.sendSuccess(() -> Component.translatable("message.simukraft.command.npc_level.removed",
                citizen.name(), count, result.before().level(), result.after().level()), true);
        return Command.SINGLE_SUCCESS;
    }

    /**
     * setNpcLevel：将选中 NPC 的等级直接设为指定值。
     */
    private static int setNpcLevel(CommandSourceStack source, Entity entity, int targetLevel) {
        CitizenData citizen = resolveCommandCitizen(source, entity);
        if (citizen == null) return 0;
        ServerLevel level = (ServerLevel) entity.level();
        CitizenLevelService.LevelUpdateResult result = CitizenLevelService.setLevel(level, citizen.uuid(), CityJobType.RESIDENT, targetLevel);
        CitizenSkillSnapshot after = result.after();
        source.sendSuccess(() -> Component.translatable("message.simukraft.command.npc_level.set",
                citizen.name(), after.level()), true);
        return Command.SINGLE_SUCCESS;
    }

    /**
     * setNpcHunger：将选中 NPC 的饥饿度设为 0-20 的整数并触发现有保存流程。
     */
    private static int setNpcHunger(CommandSourceStack source, Entity entity, int hunger) {
        CitizenData citizen = resolveCommandCitizen(source, entity);
        if (citizen == null) {
            return 0;
        }
        CitizenEntity citizenEntity = (CitizenEntity) entity;
        int previousHunger = citizenEntity.getHunger();
        citizenEntity.setHunger(hunger);
        CitizenService.save((ServerLevel) entity.level(), citizen.uuid());
        source.sendSuccess(() -> Component.translatable(
                "message.simukraft.command.npc_hunger.set", citizen.name(), previousHunger, hunger), true);
        return Command.SINGLE_SUCCESS;
    }

    /**
     * startNpcPregnancy：为符合家庭、医疗和床位条件的成年女性 NPC 开始妊娠。
     */
    private static int startNpcPregnancy(CommandSourceStack source, Entity entity) {
        CitizenData citizen = resolveCommandCitizen(source, entity);
        if (citizen == null) {
            return 0;
        }
        ServerLevel level = (ServerLevel) entity.level();
        if (!NpcPregnancyService.forcePregnancy(level, citizen)) {
            source.sendFailure(Component.translatable("message.simukraft.command.npc_pregnancy.start_failed"));
            return 0;
        }
        source.sendSuccess(() -> Component.translatable(
                "message.simukraft.command.npc_pregnancy.started", citizen.name()), true);
        return Command.SINGLE_SUCCESS;
    }

    /**
     * changeNpcPregnancyProgress：按游戏日增减已怀孕 NPC 的进度并同步外观。
     */
    private static int changeNpcPregnancyProgress(CommandSourceStack source, Entity entity, int deltaDays) {
        CitizenData citizen = resolveCommandCitizen(source, entity);
        if (citizen == null) {
            return 0;
        }
        if (!citizen.pregnant()) {
            source.sendFailure(Component.translatable(
                    "message.simukraft.command.npc_pregnancy.progress_unavailable", citizen.name()));
            return 0;
        }

        ServerLevel level = (ServerLevel) entity.level();
        int durationDays = ServerConfig.familyPregnancyDurationDays();
        long currentDay = level.getDayTime() / 24000L;
        int maximumProgressDays = (int) Math.min(
                Math.max(0, durationDays - 1), Math.max(0L, currentDay));
        int beforeDays = (int) Math.min(Math.max(0L, currentDay - citizen.pregnantSince()), maximumProgressDays);
        int afterDays = Math.clamp(beforeDays + deltaDays, 0, maximumProgressDays);
        citizen.setPregnantSince(currentDay - afterDays);
        if (!MedicalService.isAdmitted(citizen)
                && !MedicalService.MEDICAL_CARE_MARKER.equals(citizen.workNeedDetail())) {
            citizen.setStatusLabel(PregnancyStage.resolve(afterDays, durationDays).translationKey());
        }
        CitizenService.save(level, citizen.uuid());
        CitizenService.syncEntity(level, (CitizenEntity) entity);

        String messageKey = deltaDays > 0
                ? "message.simukraft.command.npc_pregnancy.progress_added"
                : "message.simukraft.command.npc_pregnancy.progress_removed";
        int changedDays = Math.abs(afterDays - beforeDays);
        source.sendSuccess(() -> Component.translatable(
                messageKey, citizen.name(), changedDays, beforeDays, afterDays), true);
        return Command.SINGLE_SUCCESS;
    }

    /**
     * setCitizenDisease：给选中的存活 NPC 设置测试疾病并立即持久化。
     */
    private static int setCitizenDisease(CommandSourceStack source, Entity entity, String diseaseName) {
        CitizenData citizen = resolveCommandCitizen(source, entity);
        if (citizen == null) {
            return 0;
        }
        DiseaseType disease = DiseaseType.fromName(diseaseName);
        if (disease == DiseaseType.NONE) {
            source.sendFailure(Component.translatable("message.simukraft.command.npc_disease.invalid", diseaseName));
            return 0;
        }
        ServerLevel level = (ServerLevel) entity.level();
        citizen.setDisease(disease, level.getDayTime() / 24_000L);
        CitizenService.save(level, citizen.uuid());
        source.sendSuccess(() -> Component.translatable(
                "message.simukraft.command.npc_disease.set",
                citizen.name(),
                Component.translatable(disease.translationKey())), true);
        return Command.SINGLE_SUCCESS;
    }

    /**
     * clearCitizenDisease：清除选中 NPC 的测试疾病并立即持久化。
     */
    private static int clearCitizenDisease(CommandSourceStack source, Entity entity) {
        CitizenData citizen = resolveCommandCitizen(source, entity);
        if (citizen == null) {
            return 0;
        }
        ServerLevel level = (ServerLevel) entity.level();
        citizen.clearDisease();
        CitizenService.save(level, citizen.uuid());
        source.sendSuccess(() -> Component.translatable(
                "message.simukraft.command.npc_disease.cleared", citizen.name()), true);
        return Command.SINGLE_SUCCESS;
    }

    /**
     * resolveCommandCitizen：校验命令目标并解析为可修改的存活 NPC 数据。
     */
    private static CitizenData resolveCommandCitizen(CommandSourceStack source, Entity entity) {
        if (!(entity instanceof CitizenEntity citizenEntity) || !(entity.level() instanceof ServerLevel level)) {
            source.sendFailure(Component.translatable("message.simukraft.command.npc_disease.selected_not_citizen"));
            return null;
        }
        CitizenData citizen = CitizenService.ensureCitizen(level, citizenEntity);
        if (citizen == null || citizen.dead()) {
            source.sendFailure(Component.translatable("message.simukraft.command.npc_disease.unavailable"));
            return null;
        }
        return citizen;
    }

    private static int matrixHomeCityPath(CommandSourceStack source, int spacing) {
        ServerPlayer player = source.getPlayer();
        if (player == null) {
            source.sendFailure(Component.translatable("message.simukraft.path_debug.player_required"));
            return 0;
        }
        ServerLevel level = player.serverLevel();
        Optional<CityData> city = CityService.findPlayerCity(level, player.getUUID());
        if (city.isEmpty()) {
            source.sendFailure(Component.translatable("message.simukraft.command.city_required"));
            return 0;
        }
        List<CitizenData> citizens = CitizenService.listCitizensByCity(level, city.get().cityId());
        Vec3 center = player.position();
        int cols = Math.max(1, (int) Math.ceil(Math.sqrt(citizens.size())));
        int assigned = 0;
        for (int i = 0; i < citizens.size(); i++) {
            int row = i / cols;
            int col = i % cols;
            double x = center.x + (col - cols / 2.0D + 0.5D) * spacing;
            double z = center.z + (row - cols / 2.0D + 0.5D) * spacing;
            int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, (int) x, (int) z);
            BlockPos homePos = new BlockPos((int) x, y, (int) z);
            CityPoiData home = CityPoiService.registerPoi(level, city.get().cityId(), homePos, CityPoiType.RESIDENTIAL, 1);
            CitizenService.setHome(level, citizens.get(i).uuid(), home.poiId());
            CitizenNavigationService.requestTestMove(level, citizens.get(i).uuid(), new Vec3(x, y, z), MovementIntent.RETURN_HOME);
            assigned++;
        }
        final int count = assigned;
        final int total = citizens.size();
        source.sendSuccess(() -> Component.literal(String.format(Locale.ROOT, "matrix home: %d/%d NPCs assigned, %dx%d grid spacing=%d", count, total, cols, cols, spacing)), true);
        return assigned > 0 ? Command.SINGLE_SUCCESS : 0;
    }

    // respondPermissionInvite: 处理聊天点击触发的城市权限邀请接受/拒绝命令。
    private static int respondPermissionInvite(CommandSourceStack source, String inviteId, boolean accepted) {
        ServerPlayer player = source.getPlayer();
        if (player == null) {
            source.sendFailure(Component.translatable("message.simukraft.path_debug.player_required"));
            return 0;
        }
        return CityPermissionInviteService.respond(player, inviteId, accepted) ? Command.SINGLE_SUCCESS : 0;
    }

    private static int reload(CommandSourceStack source) {
        BuildingCatalog.reload();
        CommercialDefinitionLoader.clearCache();
        IndustrialDefinitionLoader.clearCache();
        MineralDrillingDefinitionLoader.clearCache();
        MedicalDefinitionLoader.clearCache();
        int count = 0;
        for (ServerPlayer player : source.getServer().getPlayerList().getPlayers()) {
            PacketDistributor.sendToPlayer(player, new BuildingCacheReloadPacket());
            PacketDistributor.sendToPlayer(player, new ReloadGuideBookPacket());
            count++;
        }
        final int reloadedPlayerCount = count;
        source.sendSuccess(() -> Component.translatable("message.simukraft.reload.success", reloadedPlayerCount), true);
        return 1;
    }

    private static int reloadDatabase(CommandSourceStack source) {
        ServerLevel overworld = source.getServer().overworld();
        CitizenManager.get(overworld).saveToSqlite(overworld);
        for (ServerLevel level : source.getServer().getAllLevels()) {
            CityManager.get(level).saveToSqlite(level);
            CityChunkManager.get(level).saveToSqlite(level);
            CityPoiManager.get(level).saveToSqlite(level);
            CommercialBoxManager.get(level).saveToSqlite(level);
            CommercialStockManager.get(level).saveToSqlite(level);
            IndustrialBoxManager.get(level).saveToSqlite(level);
            MineralDrillingBoxManager.get(level).saveToSqlite(level);
            FarmlandBoxManager.get(level).saveToSqlite(level);
            LogisticsManager.get(level).saveToSqlite(level);
        }
        // saveToSqlite 只是把写入排进队列，必须先排空再读回，否则会读到保存前的旧数据。
        common.cn.nsimu.simukraft.storage.SimuSqliteStorage.flush(source.getServer());
        CitizenManager.get(overworld).reloadFromSqlite(overworld);
        for (ServerLevel level : source.getServer().getAllLevels()) {
            CityManager.get(level).reloadFromSqlite(level);
            CityChunkManager.get(level).reloadFromSqlite(level);
            CityPoiManager.get(level).reloadFromSqlite(level);
            CommercialBoxManager.get(level).reloadFromSqlite(level);
            CommercialStockManager.get(level).reloadFromSqlite(level);
            IndustrialBoxManager.get(level).reloadFromSqlite(level);
            MineralDrillingBoxManager.get(level).reloadFromSqlite(level);
            FarmlandBoxManager.get(level).reloadFromSqlite(level);
            LogisticsManager.get(level).reloadFromSqlite(level);
        }
        source.sendSuccess(() -> Component.translatable("message.simukraft.reload.database.success"), true);
        return Command.SINGLE_SUCCESS;
    }

    /**
     * storageStats: 输出主库与建筑结构库的写队列指标快照，用于现场排查存储故障。
     */
    private static int storageStats(CommandSourceStack source) {
        String main = common.cn.nsimu.simukraft.storage.SimuSqliteStorage.summarizeStorage(source.getServer());
        String buildings = common.cn.nsimu.simukraft.storage.BuildingStructureSqliteDatabase.summarizeFor(source.getServer());
        source.sendSuccess(() -> Component.literal("[storage] " + main), false);
        source.sendSuccess(() -> Component.literal("[storage:buildings] " + buildings), false);
        return Command.SINGLE_SUCCESS;
    }

    /**
     * reloadOfficialBuildings：覆写 official_building.zip + 等同于 /simukraft reload 的完整重载。
     * OP（level 2+）：使用 reload.buildings.success 消息（含玩家同步数）。
     * 非 OP：行为与 /simukraft reload 完全一致，使用 reload.success 消息。
     */
    private static int reloadOfficialBuildings(CommandSourceStack source) {
        BuildingBuiltinResourceService.forceOverwrite(BuildingPackageCatalog.rootDirectory());
        BuildingCatalog.reload();
        CommercialDefinitionLoader.clearCache();
        IndustrialDefinitionLoader.clearCache();
        MineralDrillingDefinitionLoader.clearCache();
        MedicalDefinitionLoader.clearCache();
        int count = 0;
        for (ServerPlayer player : source.getServer().getPlayerList().getPlayers()) {
            PacketDistributor.sendToPlayer(player, new BuildingCacheReloadPacket());
            PacketDistributor.sendToPlayer(player, new ReloadGuideBookPacket());
            count++;
        }
        final int syncedCount = count;
        if (source.hasPermission(2)) {
            source.sendSuccess(() -> Component.translatable("message.simukraft.reload.buildings.success", syncedCount), true);
        } else {
            source.sendSuccess(() -> Component.translatable("message.simukraft.reload.success", syncedCount), false);
        }
        return Command.SINGLE_SUCCESS;
    }

    private static int testNearestCitizenPath(CommandSourceStack source, Vec3 target) {
        ServerPlayer player = source.getPlayer();
        if (player == null) {
            source.sendFailure(Component.translatable("message.simukraft.path_debug.player_required"));
            return 0;
        }
        return CitizenNavigationService.debugPathTo(player, target) ? Command.SINGLE_SUCCESS : 0;
    }

    private static int testSelectedCitizenPath(CommandSourceStack source, Entity entity, Vec3 target) {
        ServerPlayer player = source.getPlayer();
        if (player == null) {
            source.sendFailure(Component.translatable("message.simukraft.path_debug.player_required"));
            return 0;
        }
        if (!(entity instanceof CitizenEntity citizen)) {
            source.sendFailure(Component.translatable("message.simukraft.path_debug.selected_not_citizen"));
            return 0;
        }
        return CitizenNavigationService.debugPathTo(player, citizen, target) ? Command.SINGLE_SUCCESS : 0;
    }

    private static int clearPathDebug(CommandSourceStack source) {
        ServerPlayer player = source.getPlayer();
        if (player == null) {
            source.sendFailure(Component.translatable("message.simukraft.path_debug.player_required"));
            return 0;
        }
        CitizenNavigationService.clearDebugPath(player);
        return Command.SINGLE_SUCCESS;
    }

    private static int pathReportStart(CommandSourceStack source) {
        PathReportService.start();
        source.sendSuccess(() -> Component.translatable("message.simukraft.path_report.started"), false);
        return Command.SINGLE_SUCCESS;
    }

    private static int pathReportStop(CommandSourceStack source) {
        try {
            PathReportWriter.Written written = PathReportService.stop(source.getServer());
            if (written == null) {
                source.sendFailure(Component.translatable("message.simukraft.path_report.not_running"));
                return 0;
            }
            source.sendSuccess(() -> Component.translatable(
                    "message.simukraft.path_report.saved", written.csv().toString(), written.html().toString()), false);
            return Command.SINGLE_SUCCESS;
        } catch (RuntimeException | java.io.IOException exception) {
            source.sendFailure(Component.literal(Component.translatable("message.simukraft.path_report.failed").getString()
                    + " " + exception.getClass().getSimpleName()));
            return 0;
        }
    }

    private static int pathStatus(CommandSourceStack source) {
        ServerPlayer player = source.getPlayer();
        if (player == null) {
            source.sendFailure(Component.translatable("message.simukraft.path_debug.player_required"));
            return 0;
        }
        return CitizenNavigationService.sendStatus(player) ? Command.SINGLE_SUCCESS : 0;
    }

    private static int spawnCitizensInSelfCity(CommandSourceStack source, int count) {
        ServerPlayer player = source.getPlayer();
        if (player == null) {
            source.sendFailure(Component.translatable("message.simukraft.path_debug.player_required"));
            return 0;
        }
        ServerLevel level = player.serverLevel();
        Optional<CityData> city = CityService.findPlayerCity(level, player.getUUID());
        if (city.isEmpty()) {
            source.sendFailure(Component.translatable("message.simukraft.command.city_required"));
            return 0;
        }
        int spawned = 0;
        for (int index = 0; index < count; index++) {
            BlockPos spawnGround = CitizenWanderService.randomSpawnGround(level, player.blockPosition().below(), 10);
            if (spawnGround != null && CitizenService.spawnCitizen(level, spawnGround, city.get().cityId(), true).isPresent()) {
                spawned++;
            }
        }
        final int spawnedCount = spawned;
        source.sendSuccess(() -> Component.translatable("message.simukraft.command.city_citizens.spawned", spawnedCount, city.get().cityName()), true);
        return spawned > 0 ? Command.SINGLE_SUCCESS : 0;
    }

    private static int stressCityPath(CommandSourceStack source, Vec3 target, int spreadRadius) {
        ServerPlayer player = source.getPlayer();
        if (player == null) {
            source.sendFailure(Component.translatable("message.simukraft.path_debug.player_required"));
            return 0;
        }
        ServerLevel level = player.serverLevel();
        Optional<CityData> city = CityService.findPlayerCity(level, player.getUUID());
        if (city.isEmpty()) {
            source.sendFailure(Component.translatable("message.simukraft.command.city_required"));
            return 0;
        }
        List<CitizenData> citizens = CitizenService.listCitizensByCity(level, city.get().cityId());
        int resolvedSpreadRadius = resolveStressSpreadRadius(spreadRadius, citizens.size());
        int total = 0;
        int loaded = 0;
        int requested = 0;
        for (CitizenData citizen : citizens) {
            total++;
            if (CitizenTeleportService.findCitizenEntity(level, citizen.uuid()) == null) {
                continue;
            }
            Vec3 assignedTarget = stressTarget(level, target, loaded, citizens.size(), resolvedSpreadRadius);
            loaded++;
            if (CitizenNavigationService.requestTestMove(level, citizen.uuid(), assignedTarget, MovementIntent.RUN)) {
                requested++;
            }
        }
        final int totalCount = total;
        final int loadedCount = loaded;
        final int requestedCount = requested;
        final int spreadCount = resolvedSpreadRadius;
        source.sendSuccess(() -> Component.translatable("message.simukraft.command.path_stress.started", requestedCount, loadedCount, totalCount, spreadCount), true);
        return requested > 0 ? Command.SINGLE_SUCCESS : 0;
    }

    private static int resolveStressSpreadRadius(int configuredRadius, int citizenCount) {
        if (configuredRadius >= 0) {
            return configuredRadius;
        }
        return Math.clamp((int) Math.ceil(Math.sqrt(Math.max(1, citizenCount)) * 0.9D), 8, 64);
    }

    private static Vec3 stressTarget(ServerLevel level, Vec3 center, int index, int total, int spreadRadius) {
        if (spreadRadius <= 0) {
            return center;
        }
        double progress = Math.sqrt((index + 0.5D) / Math.max(1.0D, total));
        double radius = Math.max(1.0D, spreadRadius * progress);
        double angle = index * GOLDEN_ANGLE;
        int baseX = (int) Math.round(center.x + Math.cos(angle) * radius);
        int baseZ = (int) Math.round(center.z + Math.sin(angle) * radius);
        Vec3 openTarget = findOpenGroundTarget(level, baseX, baseZ);
        if (openTarget != null) {
            return openTarget;
        }
        Vec3 fallback = CitizenWanderService.randomTarget(level, center, spreadRadius);
        return fallback != null ? fallback : center;
    }

    private static Vec3 findOpenGroundTarget(ServerLevel level, int baseX, int baseZ) {
        for (int radius = 0; radius <= 4; radius++) {
            for (int dx = -radius; dx <= radius; dx++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    if (radius > 0 && Math.abs(dx) != radius && Math.abs(dz) != radius) {
                        continue;
                    }
                    int x = baseX + dx;
                    int z = baseZ + dz;
                    if (!level.hasChunk(SectionPos.blockToSectionCoord(x), SectionPos.blockToSectionCoord(z))) {
                        continue;
                    }
                    int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
                    BlockPos feet = new BlockPos(x, y, z);
                    if (isOpenForStressTarget(level, feet)) {
                        return new Vec3(x + 0.5D, y, z + 0.5D);
                    }
                }
            }
        }
        return null;
    }

    private static boolean isOpenForStressTarget(ServerLevel level, BlockPos feet) {
        return feet != null
                && level.isEmptyBlock(feet)
                && level.isEmptyBlock(feet.above())
                && !level.getBlockState(feet.below()).getCollisionShape(level, feet.below()).isEmpty();
    }

    private static int wanderCityCitizens(CommandSourceStack source, int radius) {
        ServerPlayer player = source.getPlayer();
        if (player == null) {
            source.sendFailure(Component.translatable("message.simukraft.path_debug.player_required"));
            return 0;
        }
        ServerLevel level = player.serverLevel();
        Optional<CityData> city = CityService.findPlayerCity(level, player.getUUID());
        if (city.isEmpty()) {
            source.sendFailure(Component.translatable("message.simukraft.command.city_required"));
            return 0;
        }
        int requested = CitizenWanderService.requestCityWander(level, city.get().cityId(), radius, 500);
        final int requestedCount = requested;
        source.sendSuccess(() -> Component.translatable("message.simukraft.command.path_wander.started", requestedCount, radius), true);
        return requested > 0 ? Command.SINGLE_SUCCESS : 0;
    }

    // 按目标等级启动命令执行者所属城市的升级流程。
    private static int upgradeSelfCity(CommandSourceStack source, int targetLevel) {
        ServerPlayer player = source.getPlayer();
        if (player == null) {
            source.sendFailure(Component.translatable("message.simukraft.command.city_funds.player_required"));
            return 0;
        }
        ServerLevel level = player.serverLevel();
        Optional<CityData> city = CityService.findPlayerCity(level, player.getUUID());
        if (city.isEmpty()) {
            source.sendFailure(Component.translatable("message.simukraft.command.city_required"));
            return 0;
        }

        CityData cityData = city.get();
        if (!CityUpgradeService.debugSetLevel(level, cityData, targetLevel)) {
            source.sendFailure(Component.translatable("message.simukraft.command.city_upgrade.debug_failed"));
            return 0;
        }
        HudSyncService.syncToCityGroup(level, cityData.cityId(), true);
        source.sendSuccess(() -> Component.translatable(
                "message.simukraft.command.city_upgrade.debug_success", targetLevel), true);
        return Command.SINGLE_SUCCESS;
    }

    // 给命令执行者所属城市加款；控制台必须显式指定玩家。
    private static int addFundsToSelfCity(CommandSourceStack source, double amount) {
        ServerPlayer sourcePlayer = source.getPlayer();
        if (sourcePlayer == null) {
            source.sendFailure(Component.translatable("message.simukraft.command.city_funds.player_required"));
            return 0;
        }
        return addFundsToPlayerCity(source, amount, sourcePlayer);
    }

    // 给指定在线玩家所属城市加款，并记录财政流水。
    private static int addFundsToPlayerCity(CommandSourceStack source, double amount, ServerPlayer targetPlayer) {
        if (targetPlayer == null) {
            source.sendFailure(Component.translatable("message.simukraft.command.city_funds.player_required"));
            return 0;
        }
        double normalizedAmount = EconomyService.normalizeAmount(amount);
        if (normalizedAmount <= 0.0D) {
            source.sendFailure(Component.translatable("message.simukraft.command.city_funds.invalid_amount"));
            return 0;
        }
        ServerLevel level = targetPlayer.serverLevel();
        Optional<CityData> city = CityService.findPlayerCity(level, targetPlayer.getUUID());
        if (city.isEmpty()) {
            source.sendFailure(Component.translatable("message.simukraft.command.city_funds.no_city", targetPlayer.getGameProfile().getName()));
            return 0;
        }
        ServerPlayer actor = source.getPlayer();
        if (!EconomyService.depositCityFunds(level, city.get().cityId(), actor, normalizedAmount, "command_add_funds")) {
            source.sendFailure(Component.translatable("message.simukraft.command.city_funds.failed"));
            return 0;
        }
        syncCityMembersHud(level, city.get());
        double balance = EconomyService.getCityBalance(level, city.get().cityId());
        String amountText = String.format(Locale.ROOT, "%.2f", normalizedAmount);
        String balanceText = String.format(Locale.ROOT, "%.2f", balance);
        source.sendSuccess(() -> Component.translatable(
                "message.simukraft.command.city_funds.added",
                amountText,
                city.get().cityName(),
                targetPlayer.getGameProfile().getName(),
                balanceText
        ), true);
        return Command.SINGLE_SUCCESS;
    }

    private static int removeFundsFromSelfCity(CommandSourceStack source, double amount) {
        ServerPlayer sourcePlayer = source.getPlayer();
        if (sourcePlayer == null) {
            source.sendFailure(Component.translatable("message.simukraft.command.city_funds.player_required"));
            return 0;
        }
        return removeFundsFromPlayerCity(source, amount, sourcePlayer);
    }

    private static int removeFundsFromPlayerCity(CommandSourceStack source, double amount, ServerPlayer targetPlayer) {
        if (targetPlayer == null) {
            source.sendFailure(Component.translatable("message.simukraft.command.city_funds.player_required"));
            return 0;
        }
        double normalizedAmount = EconomyService.normalizeAmount(amount);
        if (normalizedAmount <= 0.0D) {
            source.sendFailure(Component.translatable("message.simukraft.command.city_funds.invalid_amount"));
            return 0;
        }
        ServerLevel level = targetPlayer.serverLevel();
        Optional<CityData> city = CityService.findPlayerCity(level, targetPlayer.getUUID());
        if (city.isEmpty()) {
            source.sendFailure(Component.translatable("message.simukraft.command.city_funds.no_city", targetPlayer.getGameProfile().getName()));
            return 0;
        }
        ServerPlayer actor = source.getPlayer();
        if (!EconomyService.withdrawCityFunds(level, city.get().cityId(), actor, normalizedAmount, "command_remove_funds")) {
            source.sendFailure(Component.translatable("message.simukraft.command.city_funds.failed"));
            return 0;
        }
        syncCityMembersHud(level, city.get());
        double balance = EconomyService.getCityBalance(level, city.get().cityId());
        String amountText = String.format(Locale.ROOT, "%.2f", normalizedAmount);
        String balanceText = String.format(Locale.ROOT, "%.2f", balance);
        source.sendSuccess(() -> Component.translatable(
                "message.simukraft.command.city_funds.removed",
                amountText,
                city.get().cityName(),
                targetPlayer.getGameProfile().getName(),
                balanceText
        ), true);
        return Command.SINGLE_SUCCESS;
    }

    private static int setFundsForSelfCity(CommandSourceStack source, double amount) {
        ServerPlayer sourcePlayer = source.getPlayer();
        if (sourcePlayer == null) {
            source.sendFailure(Component.translatable("message.simukraft.command.city_funds.player_required"));
            return 0;
        }
        return setFundsForPlayerCity(source, amount, sourcePlayer);
    }

    private static int setFundsForPlayerCity(CommandSourceStack source, double amount, ServerPlayer targetPlayer) {
        if (targetPlayer == null) {
            source.sendFailure(Component.translatable("message.simukraft.command.city_funds.player_required"));
            return 0;
        }
        double normalizedAmount = EconomyService.normalizeAmount(amount);
        ServerLevel level = targetPlayer.serverLevel();
        Optional<CityData> city = CityService.findPlayerCity(level, targetPlayer.getUUID());
        if (city.isEmpty()) {
            source.sendFailure(Component.translatable("message.simukraft.command.city_funds.no_city", targetPlayer.getGameProfile().getName()));
            return 0;
        }
        if (!CityService.setFunds(level, city.get().cityId(), normalizedAmount)) {
            source.sendFailure(Component.translatable("message.simukraft.command.city_funds.failed"));
            return 0;
        }
        syncCityMembersHud(level, city.get());
        String balanceText = String.format(Locale.ROOT, "%.2f", normalizedAmount);
        source.sendSuccess(() -> Component.translatable(
                "message.simukraft.command.city_funds.set",
                city.get().cityName(),
                targetPlayer.getGameProfile().getName(),
                balanceText
        ), true);
        return Command.SINGLE_SUCCESS;
    }

    /**
     * transferMayorByName: OP 通过城市名（支持离线市长）强制将市长转让给目标在线玩家。
     */
    private static int transferMayorByName(CommandSourceStack source, String cityName, ServerPlayer toPlayer) {
        ServerLevel level = source.getServer().overworld();
        Optional<CityData> cityOpt = CityService.findCityByName(level, cityName);
        if (cityOpt.isEmpty()) {
            source.sendFailure(Component.translatable("message.simukraft.command.city_mayor.city_not_found", cityName));
            return 0;
        }
        CityData city = cityOpt.get();
        // 找出当前市长成员（支持离线）
        CityMemberData mayorMember = null;
        for (CityMemberData member : city.members()) {
            if (member.permissionLevel() == CityPermissionLevel.MAYOR) {
                mayorMember = member;
                break;
            }
        }
        if (mayorMember == null) {
            source.sendFailure(Component.translatable("message.simukraft.command.city_mayor.failed"));
            return 0;
        }
        UUID mayorId = mayorMember.playerId();
        String mayorName = mayorMember.playerName();
        Optional<CityData> targetCityOpt = CityService.findPlayerCity(level, toPlayer.getUUID());
        if (targetCityOpt.isPresent()) {
            source.sendFailure(Component.translatable("message.simukraft.command.city_mayor.target_has_city",
                    toPlayer.getGameProfile().getName(), targetCityOpt.get().cityName()));
            return 0;
        }
        boolean ok = CityService.transferMayor(level, city.cityId(), mayorId,
                toPlayer.getUUID(), toPlayer.getGameProfile().getName());
        if (!ok) {
            source.sendFailure(Component.translatable("message.simukraft.command.city_mayor.failed"));
            return 0;
        }
        syncCityMembersHud(level, city);
        source.sendSuccess(() -> Component.translatable("message.simukraft.command.city_mayor.success",
                city.cityName(),
                mayorName,
                toPlayer.getGameProfile().getName()), true);
        return Command.SINGLE_SUCCESS;
    }

    /**
     * transferMayor: OP 强制将指定城市市长身份转让给目标玩家（目标不能已有城市）。
     */
    private static int transferMayor(CommandSourceStack source, ServerPlayer fromPlayer, ServerPlayer toPlayer) {
        ServerLevel level = fromPlayer.serverLevel();
        Optional<CityData> cityOpt = CityService.findPlayerCity(level, fromPlayer.getUUID());
        if (cityOpt.isEmpty()) {
            source.sendFailure(Component.translatable("message.simukraft.command.city_mayor.no_city", fromPlayer.getGameProfile().getName()));
            return 0;
        }
        CityData city = cityOpt.get();
        if (!city.hasPermission(fromPlayer.getUUID(), CityPermissionLevel.MAYOR)) {
            source.sendFailure(Component.translatable("message.simukraft.command.city_mayor.not_mayor",
                    fromPlayer.getGameProfile().getName(), city.cityName()));
            return 0;
        }
        Optional<CityData> targetCityOpt = CityService.findPlayerCity(level, toPlayer.getUUID());
        if (targetCityOpt.isPresent()) {
            source.sendFailure(Component.translatable("message.simukraft.command.city_mayor.target_has_city",
                    toPlayer.getGameProfile().getName(), targetCityOpt.get().cityName()));
            return 0;
        }
        boolean ok = CityService.transferMayor(level, city.cityId(), fromPlayer.getUUID(),
                toPlayer.getUUID(), toPlayer.getGameProfile().getName());
        if (!ok) {
            source.sendFailure(Component.translatable("message.simukraft.command.city_mayor.failed"));
            return 0;
        }
        syncCityMembersHud(level, city);
        source.sendSuccess(() -> Component.translatable("message.simukraft.command.city_mayor.success",
                city.cityName(),
                fromPlayer.getGameProfile().getName(),
                toPlayer.getGameProfile().getName()), true);
        return Command.SINGLE_SUCCESS;
    }

    /**
     * relinkBuilding: 把玩家准星指着的控制箱重新登记为所在建筑的主控制箱。
     *
     * <p>老存档没有 {@code control_box_x/y/z}，拆箱时只能按包围盒判定归属；万一登记已经被误删，
     * 这条命令是唯一的补救入口——先 {@code /simukraft reload buildings} 之类的手段让建筑回来是不行的，
     * 所以它只负责"把已有登记和箱子重新对上"，不负责重建登记。
     *
     * <p>重叠建筑取包围盒体积最小的那一栋：体积小意味着更"贴身"，通常是玩家真正站在里面的那栋。
     */
    private static int relinkBuilding(CommandSourceStack source) {
        ServerLevel level = source.getLevel();
        BlockPos boxPos = resolveTargetedControlBox(source);
        if (boxPos == null) {
            source.sendFailure(Component.translatable("message.simukraft.command.building_relink.no_target"));
            return 0;
        }
        List<PlacedBuildingRecord> candidates = PlacedBuildingService.findAllContainedPos(level, boxPos);
        if (candidates.isEmpty()) {
            source.sendFailure(Component.translatable("message.simukraft.command.building_relink.no_building",
                    boxPos.toShortString()));
            return 0;
        }
        PlacedBuildingRecord target = candidates.stream()
                .min(java.util.Comparator.comparingLong(SimuKraftCommand::buildingVolume))
                .orElse(candidates.getFirst());
        if (boxPos.equals(target.controlBoxPos())) {
            source.sendSuccess(() -> Component.translatable("message.simukraft.command.building_relink.already",
                    BuildingCatalog.localizedDisplayName(target)), false);
            return Command.SINGLE_SUCCESS;
        }
        PlacedBuildingService.register(level, target.withControlBox(boxPos));
        source.sendSuccess(() -> Component.translatable("message.simukraft.command.building_relink.success",
                BuildingCatalog.localizedDisplayName(target), boxPos.toShortString()), true);
        return Command.SINGLE_SUCCESS;
    }

    /**
     * resolveTargetedControlBox: 取准星指向的控制箱；没有准星（命令方块）时退回执行位置脚下的方块。
     */
    private static BlockPos resolveTargetedControlBox(CommandSourceStack source) {
        ServerPlayer player = source.getPlayer();
        if (player != null) {
            if (player.pick(6.0D, 0.0F, false) instanceof BlockHitResult hit
                    && hit.getType() == HitResult.Type.BLOCK
                    && ControlBoxRemovalSupport.isControlBoxBlock(player.level().getBlockState(hit.getBlockPos()))) {
                return hit.getBlockPos().immutable();
            }
        }
        BlockPos standing = BlockPos.containing(source.getPosition());
        return ControlBoxRemovalSupport.isControlBoxBlock(source.getLevel().getBlockState(standing))
                ? standing
                : null;
    }

    private static long buildingVolume(PlacedBuildingRecord building) {
        BlockPos min = building.minPos();
        BlockPos max = building.maxPos();
        if (min == null || max == null) {
            return Long.MAX_VALUE;
        }
        long width = Math.abs((long) max.getX() - min.getX()) + 1L;
        long height = Math.abs((long) max.getY() - min.getY()) + 1L;
        long depth = Math.abs((long) max.getZ() - min.getZ()) + 1L;
        return width * height * depth;
    }

    // 同一城市的在线成员都需要马上看到新余额。
    private static void syncCityMembersHud(ServerLevel level, CityData city) {
        if (level == null || city == null) {
            return;
        }
        for (ServerPlayer player : level.players()) {
            if (city.member(player.getUUID()).isPresent()) {
                HudSyncService.syncToPlayer(player, true);
            }
        }
    }
}
