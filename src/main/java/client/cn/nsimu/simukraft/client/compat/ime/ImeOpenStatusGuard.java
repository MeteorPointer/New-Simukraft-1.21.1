package client.cn.nsimu.simukraft.client.compat.ime;

import com.sun.jna.Pointer;
import common.cn.nsimu.simukraft.SimuKraft;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import org.lwjgl.glfw.GLFWNativeWin32;

/**
 * ImeOpenStatusGuard: 有输入框时开输入法，回到游戏时关掉。
 *
 * <p>中文输入法开着的时候，关掉聊天框后按 WASD 会被输入法吃掉，角色走不动。这里按"当前有没有
 * 输入框在收文字"自动开关，作用域是 Minecraft 自己的窗口，不影响其他程序。
 *
 * <p>只在真正发生"进输入框 / 出输入框"时记录玩家偏好，其余情况只往"关"的方向补压，
 * 不覆盖玩家自己按 Shift 切的语言。
 */
@OnlyIn(Dist.CLIENT)
@EventBusSubscriber(modid = SimuKraft.MOD_ID, value = Dist.CLIENT)
public final class ImeOpenStatusGuard {
    /** 不在输入框时多久重压一次。切屏回来系统会把输入法重置成默认（开），靠翻转判断看不出来。 */
    private static final int RECHECK_TICKS = 20;

    private static boolean failed;
    private static boolean lastWantOpen;
    private static boolean lastWindowActive = true;
    private static boolean rememberedOpen;
    private static boolean hasMemory;
    private static int recheckTicks;

    private ImeOpenStatusGuard() {
    }

    /**
     * onClientTickPost: 每拍核对一次状态。翻转时按玩家偏好切换，其余时候只补压"关闭"。
     */
    @SubscribeEvent
    public static void onClientTickPost(ClientTickEvent.Post event) {
        if (failed || !ImeFixSupport.isActive()) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft == null || minecraft.getWindow() == null) {
            return;
        }
        boolean windowActive = minecraft.isWindowActive();
        boolean refocus = windowActive && !lastWindowActive;
        lastWindowActive = windowActive;

        Screen screen = minecraft.screen;
        boolean wantOpen = screen != null && ImeInputGuard.hasTextInput(screen);
        if (wantOpen != lastWantOpen) {
            boolean entering = wantOpen;
            lastWantOpen = wantOpen;
            recheckTicks = 0;
            try {
                apply(entering);
            } catch (Throwable throwable) {
                failed = true;
                SimuKraft.LOGGER.warn("Simukraft: 输入法开关联动已停用。", throwable);
            }
            return;
        }
        if (wantOpen) {
            return;
        }
        // 切屏回来立刻补一次，其余时候每秒兜一次底，防止系统把输入法重置成开。
        if (!refocus && ++recheckTicks < RECHECK_TICKS) {
            return;
        }
        recheckTicks = 0;
        try {
            closeIfOpen();
        } catch (Throwable throwable) {
            failed = true;
            SimuKraft.LOGGER.warn("Simukraft: 输入法开关联动已停用。", throwable);
        }
    }

    /**
     * apply: 进入输入框恢复玩家上次的状态，离开输入框记住当前状态再关掉。
     */
    private static void apply(boolean entering) {
        Pointer handle = windowHandle();
        if (handle == null) {
            return;
        }
        Pointer context = Imm32.INSTANCE.ImmGetContext(handle);
        if (context == null) {
            return;
        }
        try {
            if (entering) {
                if (hasMemory) {
                    Imm32.INSTANCE.ImmSetOpenStatus(context, rememberedOpen);
                }
                return;
            }
            // 只有这一步会写记忆：玩家离开输入框时是什么语言，下次进来就恢复什么语言。
            rememberedOpen = Imm32.INSTANCE.ImmGetOpenStatus(context);
            hasMemory = true;
            Imm32.INSTANCE.ImmSetOpenStatus(context, false);
        } finally {
            Imm32.INSTANCE.ImmReleaseContext(handle, context);
        }
    }

    /**
     * closeIfOpen: 只往关闭方向补压，不动记忆。已经关着就不重复调系统。
     */
    private static void closeIfOpen() {
        Pointer handle = windowHandle();
        if (handle == null) {
            return;
        }
        Pointer context = Imm32.INSTANCE.ImmGetContext(handle);
        if (context == null) {
            return;
        }
        try {
            if (Imm32.INSTANCE.ImmGetOpenStatus(context)) {
                Imm32.INSTANCE.ImmSetOpenStatus(context, false);
            }
        } finally {
            Imm32.INSTANCE.ImmReleaseContext(handle, context);
        }
    }

    /**
     * windowHandle: 取 GLFW 窗口的 Win32 句柄。
     */
    private static Pointer windowHandle() {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft == null || minecraft.getWindow() == null) {
            return null;
        }
        long hwnd = GLFWNativeWin32.glfwGetWin32Window(minecraft.getWindow().getWindow());
        return hwnd == 0L ? null : new Pointer(hwnd);
    }
}
