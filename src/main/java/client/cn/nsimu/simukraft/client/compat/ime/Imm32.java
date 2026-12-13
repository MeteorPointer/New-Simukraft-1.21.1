package client.cn.nsimu.simukraft.client.compat.ime;

import com.sun.jna.Library;
import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.Structure;

import java.util.List;

/**
 * Imm32: 只声明候选框定位用到的那几个 Windows 输入法接口。
 *
 * <p>JNA 的 win32 平台包没带 Imm32 绑定，这里自己声明一份，省掉整个 jna-platform 依赖。
 * 句柄统一用 Pointer 接，不引 WinDef 的包装类型。
 */
interface Imm32 extends Library {
    Imm32 INSTANCE = Native.load("imm32", Imm32.class);

    /** CFS_POINT: 组合窗口左上角落在 ptCurrentPos，候选框跟着它走。 */
    int CFS_POINT = 0x0002;

    Pointer ImmGetContext(Pointer hwnd);

    boolean ImmReleaseContext(Pointer hwnd, Pointer himc);

    boolean ImmSetCompositionWindow(Pointer himc, COMPOSITIONFORM compositionForm);

    /** ImmGetOpenStatus: 查询当前窗口的输入法是开着还是关着。 */
    boolean ImmGetOpenStatus(Pointer himc);

    /** ImmSetOpenStatus: 开或关当前窗口的输入法，作用域是这个窗口，不影响其他程序。 */
    boolean ImmSetOpenStatus(Pointer himc, boolean open);

    /**
     * COMPOSITIONFORM: imm32 里组合窗口的位置结构。
     */
    class COMPOSITIONFORM extends Structure {
        public int dwStyle;
        public POINT ptCurrentPos = new POINT();
        public RECT rcArea = new RECT();

        @Override
        protected List<String> getFieldOrder() {
            return List.of("dwStyle", "ptCurrentPos", "rcArea");
        }
    }

    /**
     * POINT: 客户区像素坐标。
     */
    class POINT extends Structure {
        public int x;
        public int y;

        @Override
        protected List<String> getFieldOrder() {
            return List.of("x", "y");
        }
    }

    /**
     * RECT: 组合区域，用 CFS_POINT 时不参与定位，填零即可。
     */
    class RECT extends Structure {
        public int left;
        public int top;
        public int right;
        public int bottom;

        @Override
        protected List<String> getFieldOrder() {
            return List.of("left", "top", "right", "bottom");
        }
    }
}
