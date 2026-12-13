package client.cn.nsimu.simukraft.client.compat.ime;

import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;

/**
 * ImeTextInputHost: 自绘输入框的界面实现它，声明"当前有输入框在收文字"。
 *
 * <p>邮件回复框是自己管字符的，没有原版 EditBox 也没有 LDLib2 TextField，
 * 靠这个接口让输入法守卫知道该不该压住回车和 ESC。
 */
@OnlyIn(Dist.CLIENT)
public interface ImeTextInputHost {
    /**
     * hasTextInput: 当前是否有正在接收文字的输入框。
     */
    boolean hasTextInput();
}
