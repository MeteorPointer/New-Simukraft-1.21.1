package client.cn.nsimu.simukraft.client.compat.ime;

import com.lowdragmc.lowdraglib2.gui.ui.elements.TextField;
import common.cn.nsimu.simukraft.SimuKraft;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ScreenEvent;
import org.lwjgl.glfw.GLFW;

import java.lang.ref.WeakReference;

/**
 * ImeInputGuard: 压住输入法组字时泄漏到游戏的回车和 ESC。
 *
 * <p>打拼音选词要按回车，取消组字要按 ESC。这两个键输入法吃掉的同时，GLFW 也会照常把按键
 * 送进游戏：邮件被直接发出去、界面被直接关掉。字符提交排在按键之后，所以这里把按键压到本拍
 * 任务队列末尾，等字符先跑完，再决定这一下算不算游戏操作。
 */
@OnlyIn(Dist.CLIENT)
@EventBusSubscriber(modid = SimuKraft.MOD_ID, value = Dist.CLIENT)
public final class ImeInputGuard {
    /** 中日韩统一表意文字起始码位，用来判断这一拍是不是输入法提交了中文。 */
    private static final int CJK_START = 0x2E80;

    private static WeakReference<TextField> ldlibField = new WeakReference<>(null);
    private static int commitSeq;
    private static boolean replaying;

    private ImeInputGuard() {
    }

    /**
     * onCharTyped: 记录输入法提交，并顺手把候选框挪到当前光标。
     */
    @SubscribeEvent
    public static void onCharTyped(ScreenEvent.CharacterTyped.Pre event) {
        if (!ImeFixSupport.isActive()) {
            return;
        }
        if (event.getCodePoint() >= CJK_START) {
            commitSeq++;
        }
        anchorFocusedInput(event.getScreen());
    }

    /**
     * onKeyPressedPre: 有输入框时压住回车和 ESC，交给下一拍决定是否放行。
     */
    @SubscribeEvent
    public static void onKeyPressedPre(ScreenEvent.KeyPressed.Pre event) {
        if (!ImeFixSupport.isActive() || replaying) {
            return;
        }
        int keyCode = event.getKeyCode();
        if (!isCommitKey(keyCode)) {
            return;
        }
        Screen screen = event.getScreen();
        if (screen == null || !hasTextInput(screen)) {
            return;
        }
        event.setCanceled(true);
        int scanCode = event.getScanCode();
        int modifiers = event.getModifiers();
        int baseline = commitSeq;
        Minecraft minecraft = Minecraft.getInstance();
        // 必须用 tell 而不是 execute：execute 在主线程会判断 scheduleExecutables() 为 false 直接当场执行，
        // 等于没压。tell 无条件入队，任务留到下一拍 runAllTasks 才跑，那时同一批的字符已经处理完了。
        minecraft.tell(() -> {
            if (commitSeq != baseline) {
                return;
            }
            if (minecraft.screen != screen) {
                return;
            }
            replaying = true;
            try {
                screen.keyPressed(keyCode, scanCode, modifiers);
            } finally {
                replaying = false;
            }
        });
    }

    /**
     * onScreenRenderPost: 每帧把候选框贴到当前光标。
     *
     * <p>组字期间不产生字符事件，只在光标移动时设一次锚点的话，第一次组字候选框必然出现在窗口左上角。
     */
    @SubscribeEvent
    public static void onScreenRenderPost(ScreenEvent.Render.Post event) {
        if (!ImeFixSupport.isActive()) {
            return;
        }
        anchorFocusedInput(event.getScreen());
    }

    /**
     * onFieldFocus: LDLib2 文本框拿到焦点时记下它，供按键守卫和候选框定位使用。
     */
    public static void onFieldFocus(TextField field) {
        ldlibField = new WeakReference<>(field);
        ImeCandidateAnchor.followField(field);
    }

    /**
     * hasTextInput: 当前界面是否有正在收文字的输入框。
     */
    public static boolean hasTextInput(Screen screen) {
        if (screen == null) {
            return false;
        }
        if (screen instanceof ImeTextInputHost host && host.hasTextInput()) {
            return true;
        }
        if (screen.getFocused() instanceof EditBox) {
            return true;
        }
        TextField field = ldlibField.get();
        return field != null && field.isFocused();
    }

    /**
     * isCommitKey: 组字时会和输入法抢的按键。
     */
    private static boolean isCommitKey(int keyCode) {
        return keyCode == GLFW.GLFW_KEY_ENTER
                || keyCode == GLFW.GLFW_KEY_KP_ENTER
                || keyCode == GLFW.GLFW_KEY_ESCAPE;
    }

    /**
     * anchorFocusedInput: 把候选框挪到当前输入框的光标处。
     */
    private static void anchorFocusedInput(Screen screen) {
        if (screen == null) {
            return;
        }
        if (screen.getFocused() instanceof EditBox box) {
            ImeCandidateAnchor.followEditBox(box);
            return;
        }
        TextField field = ldlibField.get();
        if (field != null && field.isFocused()) {
            ImeCandidateAnchor.followField(field);
        }
    }
}
