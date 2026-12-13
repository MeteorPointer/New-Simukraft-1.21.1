package client.cn.nsimu.simukraft.client.compat.ime;

import common.cn.nsimu.simukraft.SimuKraft;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.neoforged.fml.ModList;

/**
 * ImeFixSupport: 输入法修复的总开关。
 *
 * <p>只要检测到已经接管输入法的模组，本模组的修复就整体让位。两套实现同时跑会互相抢焦点、
 * 反复改候选框位置，表现比不修还差，所以这里只做"有它就没有我"。
 */
@OnlyIn(Dist.CLIENT)
public final class ImeFixSupport {
    /**
     * 已知会接管输入法焦点的模组 id，装任意一个就让位。
     * 目前只核实过 {@code imblocker}（IMBlocker 的崩溃日志里以 {@code TRANSFORMER/imblocker@...} 出现）；
     * {@code imeconflictfix} 是 ImeConflictFix，按同名推断。新增按实际 modid 追加。
     */
    private static final String[] EXTERNAL_MOD_IDS = {"imblocker", "imeconflictfix"};
    /** IMBlocker 的稳定入口类，modid 对不上时用它兜底。 */
    private static final String IMBLOCKER_ANCHOR_CLASS = "io.github.reserveword.imblocker.common.IMManager";

    private static boolean resolved;
    private static boolean active;
    private static String owner = "";

    private ImeFixSupport() {
    }

    /**
     * isActive: 本模组的输入法修复是否应当生效。
     */
    public static boolean isActive() {
        if (!resolved) {
            resolve();
        }
        return active;
    }

    /**
     * externalOwner: 让位时记录的外部模组，只用于日志和提示。
     */
    public static String externalOwner() {
        if (!resolved) {
            resolve();
        }
        return owner;
    }

    /**
     * resolve: 首次询问时判定一次，结果缓存到关服，避免每帧查模组表。
     */
    private static synchronized void resolve() {
        if (resolved) {
            return;
        }
        resolved = true;
        ModList modList = ModList.get();
        if (modList != null) {
            for (String id : EXTERNAL_MOD_IDS) {
                if (modList.isLoaded(id)) {
                    standDown(id);
                    return;
                }
            }
        }
        if (classPresent(IMBLOCKER_ANCHOR_CLASS)) {
            standDown("imblocker");
            return;
        }
        active = true;
        SimuKraft.LOGGER.info("Simukraft: 未检测到其他输入法修复模组，启用内置输入法修复。");
    }

    /**
     * standDown: 记录让位原因并关闭本模组的修复。
     */
    private static void standDown(String modId) {
        owner = modId;
        active = false;
        SimuKraft.LOGGER.info("Simukraft: {} 已接管输入法，内置输入法修复不再启用。", modId);
    }

    /**
     * classPresent: 按类名探测模组是否存在，不触发类初始化。
     */
    private static boolean classPresent(String name) {
        try {
            Class.forName(name, false, ImeFixSupport.class.getClassLoader());
            return true;
        } catch (ClassNotFoundException | LinkageError ignored) {
            return false;
        }
    }
}
