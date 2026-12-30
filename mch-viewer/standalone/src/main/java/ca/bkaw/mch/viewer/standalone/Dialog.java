package ca.bkaw.mch.viewer.standalone;

import ca.bkaw.mch.nbt.NbtByte;
import ca.bkaw.mch.nbt.NbtCompound;
import ca.bkaw.mch.nbt.NbtInt;
import ca.bkaw.mch.nbt.NbtList;
import ca.bkaw.mch.nbt.NbtString;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.util.List;

/**
 * A dialog where the player picks one of several buttons. Must have at least one button.
 */
public record Dialog(String title, String message, List<Button> buttons) {
    private static final String BUTTON_ID_PREFIX = "mch:button_";
    private static final int BUTTON_WIDTH = 300;

    public record Button(String label, @Nullable String tooltip, Action action) {}

    @FunctionalInterface
    public interface Action {
        void run() throws IOException;
    }

    /**
     * Get the button that a click action from the client is for, or null if there is none.
     */
    public @Nullable Button getClickedButton(String clickActionId) {
        for (int i = 0; i < this.buttons.size(); i++) {
            if (clickActionId.equals(BUTTON_ID_PREFIX + i)) {
                return this.buttons.get(i);
            }
        }
        return null;
    }

    /**
     * @param canClose Whether the player can close the dialog without clicking a button.
     */
    public NbtCompound toNbt(boolean canClose) {
        NbtCompound body = new NbtCompound();
        body.set("type", new NbtString("minecraft:plain_message"));
        body.set("contents", new NbtString(this.message));

        NbtCompound[] actions = new NbtCompound[this.buttons.size()];
        for (int i = 0; i < actions.length; i++) {
            Button button = this.buttons.get(i);
            NbtCompound action = new NbtCompound();
            action.set("type", new NbtString("custom"));
            action.set("id", new NbtString(BUTTON_ID_PREFIX + i));
            actions[i] = new NbtCompound();
            actions[i].set("label", new NbtString(button.label));
            if (button.tooltip != null) {
                actions[i].set("tooltip", new NbtString(button.tooltip));
            }
            actions[i].set("width", new NbtInt(BUTTON_WIDTH));
            actions[i].set("action", action);
        }

        NbtCompound nbt = new NbtCompound();
        nbt.set("type", new NbtString("minecraft:multi_action"));
        nbt.set("title", new NbtString(this.title));
        nbt.set("body", body);
        nbt.set("can_close_with_escape", new NbtByte((byte) (canClose ? 1 : 0)));
        nbt.set("columns", new NbtInt(1));
        nbt.set("actions", new NbtList(NbtCompound.ID, actions));
        return nbt;
    }
}
