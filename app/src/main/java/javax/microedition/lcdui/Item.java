// @version 1.0.0
package javax.microedition.lcdui;

import java.util.ArrayList;
import java.util.List;

public abstract class Item {
    public static final int LAYOUT_DEFAULT = 0;
    public static final int LAYOUT_LEFT = 1;
    public static final int LAYOUT_RIGHT = 2;
    public static final int LAYOUT_CENTER = 3;
    public static final int LAYOUT_TOP = 16;
    public static final int LAYOUT_BOTTOM = 32;
    public static final int LAYOUT_VCENTER = 48;
    public static final int LAYOUT_NEWLINE_BEFORE = 256;
    public static final int LAYOUT_NEWLINE_AFTER = 512;
    public static final int LAYOUT_SHRINK = 1024;
    public static final int LAYOUT_EXPAND = 2048;
    public static final int LAYOUT_VSHRINK = 4096;
    public static final int LAYOUT_VEXPAND = 8192;
    public static final int LAYOUT_2 = 16384;
    public static final int PLAIN = 0;
    public static final int HYPERLINK = 1;
    public static final int BUTTON = 2;

    private volatile String label;
    private volatile int layout = LAYOUT_DEFAULT;
    private volatile Form owner;
    private volatile ItemCommandListener itemCommandListener;
    private volatile Command defaultCommand;
    private final List<Command> commands = new ArrayList<>();

    Item() {}

    void hostSetOwner(Form f) { this.owner = f; }
    Form hostGetOwner() { return owner; }

    protected void invalidate() {
        Form f = owner;
        if (f != null && f.hostGetOwnerDisplay() != null && f.hostGetOwnerDisplay().getCurrent() == f) {
            f.hostGetOwnerDisplay().requestRender();
        }
    }

    public void setLabel(String label) {
        this.label = label;
        invalidate();
    }

    public String getLabel() { return label; }
    public int getLayout() { return layout; }
    public void setLayout(int layout) { this.layout = layout; }

    public synchronized void addCommand(Command cmd) {
        if (cmd != null && !commands.contains(cmd)) commands.add(cmd);
    }

    public synchronized void removeCommand(Command cmd) {
        commands.remove(cmd);
    }

    public void setItemCommandListener(ItemCommandListener l) {
        this.itemCommandListener = l;
    }

    public void setDefaultCommand(Command cmd) {
        this.defaultCommand = cmd;
        addCommand(cmd);
    }

    public void notifyStateChanged() {
        Form f = owner;
        if (f != null) f.hostNotifyItemChanged(this);
    }

    public void setPreferredSize(int width, int height) {}
    public int getPreferredWidth() { return 200; }
    public int getPreferredHeight() { return 24; }
    public int getMinimumWidth() { return 40; }
    public int getMinimumHeight() { return 20; }

    int hostPaint(Graphics g, int x, int y, int maxW, boolean focused) {
        return 0;
    }

    void hostActivate() {
        if (itemCommandListener != null) {
            Command cmd = defaultCommand != null ? defaultCommand : (commands.isEmpty() ? null : commands.get(0));
            if (cmd != null) itemCommandListener.commandAction(cmd, this);
        }
    }
}
