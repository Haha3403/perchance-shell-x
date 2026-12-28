// @version 1.0.0
package javax.microedition.lcdui;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import javax.microedition.shell.J2meRuntimeBridge;

public abstract class Displayable {
    private volatile String title;
    private volatile Ticker ticker;
    private final List<Command> commands = new ArrayList<>();
    private volatile CommandListener commandListener;
    private volatile Display ownerDisplay;

    public synchronized void addCommand(Command cmd) {
        if (cmd == null) throw new NullPointerException();
        if (!commands.contains(cmd)) {
            commands.add(cmd);
            Collections.sort(commands, (a, b) -> Integer.compare(a.getPriority(), b.getPriority()));
            Display d = ownerDisplay;
            if (d != null && d.getCurrent() == this) {
                d.requestRender();
            }
        }
    }

    public synchronized void removeCommand(Command cmd) {
        if (cmd == null) return;
        commands.remove(cmd);
        Display d = ownerDisplay;
        if (d != null && d.getCurrent() == this) {
            d.requestRender();
        }
    }

    public synchronized List<Command> hostGetCommands() {
        return new ArrayList<>(commands);
    }

    public void setCommandListener(CommandListener l) {
        this.commandListener = l;
    }

    public CommandListener hostGetCommandListener() {
        return commandListener;
    }

    public void hostSetOwnerDisplay(Display d) {
        this.ownerDisplay = d;
    }

    public Display hostGetOwnerDisplay() {
        return ownerDisplay;
    }

    public String getTitle() { return title; }

    public void setTitle(String s) {
        this.title = s;
        Display d = ownerDisplay;
        if (d != null && d.getCurrent() == this) {
            d.requestRender();
        }
    }

    public Ticker getTicker() { return ticker; }

    public void setTicker(Ticker ticker) {
        this.ticker = ticker;
        Display d = ownerDisplay;
        if (d != null && d.getCurrent() == this) {
            d.requestRender();
        }
    }

    public int getWidth() {
        return J2meRuntimeBridge.getScreenWidth();
    }

    public int getHeight() {
        return J2meRuntimeBridge.getScreenHeight();
    }

    public boolean isShown() {
        Display d = ownerDisplay;
        return d != null && d.getCurrent() == this;
    }

    protected void sizeChanged(int w, int h) {}

    public void hostSizeChanged(int w, int h) {
        sizeChanged(w, h);
    }

    public boolean hostTriggerSoftKey(boolean left) {
        List<Command> cmds = hostGetCommands();
        CommandListener l = commandListener;
        if (cmds.isEmpty() || l == null) return false;
        Command target = left ? cmds.get(0) : (cmds.size() > 1 ? cmds.get(1) : cmds.get(0));
        l.commandAction(target, this);
        return true;
    }
}
