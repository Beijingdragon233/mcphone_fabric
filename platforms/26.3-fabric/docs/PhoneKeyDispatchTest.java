package com.november.mcphone.test;

import com.november.mcphone.platform.client.EditBoxes;
import com.november.mcphone.platform.client.PhoneScreenBase;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;
import sun.misc.Unsafe;

import java.lang.reflect.Field;

/** 验证 26.3 键盘事件以物理 scancode(key) 在前、逻辑快捷键码(keycode)在后转发。 */
public final class PhoneKeyDispatchTest {
    private static Unsafe unsafe() throws Exception {
        Field f = Unsafe.class.getDeclaredField("theUnsafe");
        f.setAccessible(true);
        return (Unsafe) f.get(null);
    }

    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }

    public static void main(String[] args) throws Exception {
        Unsafe unsafe = unsafe();
        KeyProbe probe = (KeyProbe) unsafe.allocateInstance(KeyProbe.class);
        KeyEvent real = new KeyEvent(40, 13, 0); // Return: physical scancode=40, shortcut keycode=13
        probe.keyPressed(real);
        check(probe.seen != null, "keyPressed reached middle method");
        check(probe.seen[0] == 40 && probe.seen[1] == 13, "keyPressed order: " + probe.seen[0] + "," + probe.seen[1]);

        KeyEvent esc = new KeyEvent(41, 1073742048, 0); // ESC physical=41
        probe.keyReleased(esc);
        check(probe.released[0] == 41, "keyReleased physical first: " + probe.released[0]);

        CapturingBox box = (CapturingBox) unsafe.allocateInstance(CapturingBox.class);
        box.active = true;
        box.setFocused(true);
        EditBoxes.key(box, 40, 13, 0);
        check(box.captured.input() == 40 && box.captured.key() == 40, "EditBoxes key() must be physical key");
        check(box.captured.keycode() == 13 && box.captured.shortcutKey() == 13, "EditBoxes keycode() must be shortcut code");
        check(new KeyEvent(40, 13, 0).isConfirmation(), "isConfirmation matches physical return");
        System.out.println("PhoneKeyDispatchTest OK");
    }

    public static class KeyProbe extends PhoneScreenBase {
        int[] seen;
        int[] released;
        public KeyProbe() { super(Component.literal("probe")); }
        @Override public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
            seen = new int[]{keyCode, scanCode, modifiers};
            return true;
        }
        @Override public boolean keyReleased(int keyCode, int scanCode, int modifiers) {
            released = new int[]{keyCode, scanCode, modifiers};
            return true;
        }
    }

    public static class CapturingBox extends EditBox {
        KeyEvent captured;
        public CapturingBox() { super(null, 0, 0, 100, 20, Component.literal("box")); }
        @Override public boolean keyPressed(KeyEvent event) {
            captured = event;
            return true;
        }
    }
}
