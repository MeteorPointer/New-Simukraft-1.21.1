package client.cn.nsimu.simukraft.client.compat.ime;

import com.lowdragmc.lowdraglib2.gui.ui.elements.TextField;
import com.sun.jna.Platform;
import com.sun.jna.Pointer;
import common.cn.nsimu.simukraft.SimuKraft;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.components.EditBox;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import org.lwjgl.glfw.GLFWNativeWin32;

/**
 * ImeCandidateAnchor: 把输入法候选框挪到光标下方。
 *
 * <p>GLFW 3.3 会主动隐藏系统的组合窗口，只把提交结果当字符送进来，候选框就停在窗口左上角。
 * 这里拿到 GLFW 的 HWND 后调 imm32 的 ImmSetCompositionWindow，告诉系统光标在哪，
 * 候选框才会贴着输入位置出现。只在 Windows 生效，其他平台直接跳过。
 */
@OnlyIn(Dist.CLIENT)
public final class ImeCandidateAnchor {
    /** 位置没变时多久重设一次组合窗口，够覆盖"输入法每次开始组字重问一次位置"的频率。 */
    private static final long REFRESH_INTERVAL_MILLIS = 150L;

    private static Boolean usable;
    private static boolean failed;
    private static boolean loggedReady;
    private static boolean loggedMissingContext;
    private static boolean loggedSetFailed;
    private static long lastHwnd = -1L;
    private static long lastApplyMillis;
    private static int lastX = Integer.MIN_VALUE;
    private static int lastY = Integer.MIN_VALUE;

    private ImeCandidateAnchor() {
    }

    /**
     * followField: 按 LDLib2 文本框的光标位置更新候选框。
     */
    public static void followField(TextField field) {
        if (field == null || !field.isFocused() || !ready()) {
            return;
        }
        Font font = Minecraft.getInstance().font;
        if (font == null) {
            return;
        }
        String text = field.getRawText();
        int cursor = Math.clamp(field.getCursorPos(), 0, text.length());
        float fontScale = field.getTextFieldStyle().fontSize() / Math.max(1, font.lineHeight);
        int caretX = Math.round(font.width(text.substring(0, cursor)) * fontScale - field.getDisplayOffset());
        caretX = Math.max(0, Math.min(Math.round(field.getContentWidth()), caretX));
        moveTo(Math.round(field.getContentX()) + caretX,
                Math.round(field.getContentY()) + Math.round(field.getContentHeight()));
    }

    /**
     * followEditBox: 按原版输入框的光标位置更新候选框。
     */
    public static void followEditBox(EditBox box) {
        if (box == null || !ready()) {
            return;
        }
        Font font = Minecraft.getInstance().font;
        if (font == null) {
            return;
        }
        String value = box.getValue();
        int cursor = Math.clamp(box.getCursorPosition(), 0, value.length());
        int caretX = Math.min(font.width(value.substring(0, cursor)), Math.max(0, box.getWidth() - 8));
        moveTo(box.getX() + 4 + caretX, box.getY() + box.getHeight());
    }

    /**
     * moveTo: 把 GUI 坐标换算成窗口客户区像素后通知系统。
     *
     * <p>位置变了立刻设；位置没变也定期重设，因为输入法每次开始组字都会重新问一次组合窗口位置，
     * 只在光标移动时设一次的话，第二次组字又会跑回左上角。
     */
    public static void moveTo(int guiX, int guiY) {
        if (!ready()) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft == null || minecraft.getWindow() == null) {
            return;
        }
        double guiScale = minecraft.getWindow().getGuiScale();
        int x = (int) Math.round(guiX * guiScale);
        int y = (int) Math.round(guiY * guiScale);
        long now = System.currentTimeMillis();
        try {
            long hwnd = GLFWNativeWin32.glfwGetWin32Window(minecraft.getWindow().getWindow());
            if (hwnd == 0L) {
                return;
            }
            boolean moved = hwnd != lastHwnd || x != lastX || y != lastY;
            if (!moved && now - lastApplyMillis < REFRESH_INTERVAL_MILLIS) {
                return;
            }
            if (apply(hwnd, x, y)) {
                lastHwnd = hwnd;
                lastX = x;
                lastY = y;
                lastApplyMillis = now;
                if (!loggedReady) {
                    loggedReady = true;
                    SimuKraft.LOGGER.info("Simukraft: 输入法候选框锚点已生效（hwnd={}, 缩放={}）。", hwnd, guiScale);
                }
            }
        } catch (Throwable throwable) {
            failed = true;
            SimuKraft.LOGGER.warn("Simukraft: 输入法候选框跟随已停用。", throwable);
        }
    }

    /**
     * apply: 取窗口的输入法上下文，设置组合窗口位置后立刻释放。
     */
    private static boolean apply(long hwnd, int x, int y) {
        Pointer handle = new Pointer(hwnd);
        Pointer context = Imm32.INSTANCE.ImmGetContext(handle);
        if (context == null) {
            if (!loggedMissingContext) {
                loggedMissingContext = true;
                SimuKraft.LOGGER.warn("Simukraft: ImmGetContext 返回空，当前窗口没有输入法上下文，候选框无法定位。");
            }
            return false;
        }
        try {
            Imm32.COMPOSITIONFORM form = new Imm32.COMPOSITIONFORM();
            form.dwStyle = Imm32.CFS_POINT;
            form.ptCurrentPos.x = x;
            form.ptCurrentPos.y = y;
            form.ptCurrentPos.write();
            form.rcArea.left = x;
            form.rcArea.top = y;
            form.rcArea.right = x;
            form.rcArea.bottom = y;
            form.rcArea.write();
            form.write();
            boolean applied = Imm32.INSTANCE.ImmSetCompositionWindow(context, form);
            if (!applied && !loggedSetFailed) {
                loggedSetFailed = true;
                SimuKraft.LOGGER.warn("Simukraft: ImmSetCompositionWindow 返回 false（坐标 {}, {}）。", x, y);
            }
            return applied;
        } finally {
            Imm32.INSTANCE.ImmReleaseContext(handle, context);
        }
    }

    /**
     * ready: 本模组修复生效、平台是 Windows、且 JNA 原生库加载成功。
     */
    private static boolean ready() {
        if (failed || !ImeFixSupport.isActive()) {
            return false;
        }
        if (usable == null) {
            boolean windows;
            try {
                windows = Platform.isWindows();
            } catch (Throwable throwable) {
                windows = false;
            }
            usable = windows;
        }
        return usable;
    }
}
