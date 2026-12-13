package client.cn.nsimu.simukraft.client.mail;

import common.cn.nsimu.simukraft.network.mail.MailCategory;
import common.cn.nsimu.simukraft.network.mail.MailContactData;
import common.cn.nsimu.simukraft.network.mail.MailMarkReadPacket;
import common.cn.nsimu.simukraft.network.mail.MailMessageData;
import common.cn.nsimu.simukraft.network.mail.MailStatePacket;
import common.cn.nsimu.simukraft.network.mail.MailTutorialDonePacket;
import common.cn.nsimu.simukraft.registry.ModSoundEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class MailClientState {
    private static volatile int unreadCount;
    private static volatile long shakeStartedAt = -1L;
    private static volatile boolean tutorialPending;
    private static volatile boolean tutorialRequested;
    private static volatile boolean tutorialShownThisSession;
    private static volatile String ownContactKey = "";
    private static volatile List<MailMessageData> messages = List.of();
    private static volatile Map<String, MailContactData> contacts = Map.of();
    private static volatile int version;
    /** 去找本次连接是否已经收到过一份快照，用于区分登录同步和新邮件的 */
    private static volatile boolean hasSnapshot;

    private MailClientState() {
    }
    public static void apply(MailStatePacket packet) {
        int previousUnread = unreadCount;
        boolean firstSnapshot = !hasSnapshot;
        hasSnapshot = true;
        boolean wasPending = tutorialPending;
        unreadCount = packet.unreadCount();
        tutorialPending = packet.tutorialPending();
        if (tutorialPending && !wasPending) tutorialShownThisSession = false;
        ownContactKey = packet.ownContactKey();
        messages = packet.messages();
        Map<String, MailContactData> byKey = new HashMap<>();
        for (MailContactData contact : packet.contacts()) byKey.put(contact.key(), contact);
        contacts = Map.copyOf(byKey);
        version++;
        if (unreadCount > previousUnread) {
            shakeStartedAt = System.currentTimeMillis();
            // 这里别删不然重新进还会把所有未读邮件都当新邮件来播音效，吵死你cnm我差点耳朵让干爆了
            if (!firstSnapshot) playReceiveSound();
        }
        if (unreadCount == 0) shakeStartedAt = -1L;
        if (tutorialPending && !messages.isEmpty() && !tutorialShownThisSession) tutorialRequested = true;
    }
    private static void playReceiveSound() {
        Minecraft.getInstance().getSoundManager().play(
                SimpleSoundInstance.forUI(ModSoundEvents.MAIL_RECEIVE.get(), 1.0F, 0.7F));
    }
    public static void tick() {
        Minecraft minecraft = Minecraft.getInstance();
        if (!tutorialRequested || minecraft.player == null || minecraft.screen != null) return;
        tutorialRequested = false;
        tutorialShownThisSession = true;
        minecraft.setScreen(new MailTutorialScreen());
    }
    public static void finishTutorial() {
        tutorialPending = false;
        tutorialRequested = false;
        tutorialShownThisSession = true;
        PacketDistributor.sendToServer(new MailTutorialDonePacket());
    }

    public static List<MailMessageData> messages() {
        return messages;
    }

    public static MailContactData contact(String key) {
        return key == null ? null : contacts.get(key);
    }

    public static String ownContactKey() {
        return ownContactKey;
    }

    public static int version() {
        return version;
    }

    public static int unreadCount() {
        return unreadCount;
    }

    public static boolean hasUnread() {
        return unreadCount > 0;
    }

    public static float shakeOffset(long now) {
        long started = shakeStartedAt;
        if (unreadCount <= 0 || started < 0L) {
            return 0.0F;
        }
        long elapsed = now - started;
        if (elapsed < 0L || elapsed >= 1000L) {
            return 0.0F;
        }
        double progress = elapsed / 1000.0D;
        double envelope = 1.0D - progress;
        return (float) (Math.sin(elapsed * (Math.PI * 2.0D / 650.0D)) * 2.5D * envelope);
    }

    public static void open() {
        boolean withTutorial = tutorialPending;
        if (withTutorial) {
            tutorialRequested = false;
            tutorialShownThisSession = true;
        }
        open(withTutorial);
    }

    public static boolean tutorialPending() {
        return tutorialPending;
    }

    public static void open(boolean withTutorial) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player == null) {
            return;
        }
        minecraft.setScreen(new MailScreen(withTutorial));
    }

    public static boolean hasUnread(MailCategory category) {
        for (MailMessageData message : messages) {
            if (message.category() == category && message.countsAsUnread()) return true;
        }
        return false;
    }
    static void requestMarkRead(MailCategory category) {
        if (hasUnread(category)) {
            PacketDistributor.sendToServer(new MailMarkReadPacket(category));
        }
    }

    public static void reset() {
        unreadCount = 0;
        shakeStartedAt = -1L;
        hasSnapshot = false;
        tutorialPending = false;
        tutorialRequested = false;
        tutorialShownThisSession = false;
        ownContactKey = "";
        messages = List.of();
        contacts = Map.of();
        version++;
    }
}
