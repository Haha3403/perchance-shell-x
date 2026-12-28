// @version 1.0.0
package javax.microedition.lcdui;

public abstract class Screen extends Displayable {
    Screen() {}

    protected void hostPaint(Graphics g, int w, int h) {
        g.setColor(0x0F172A);
        g.fillRect(0, 0, w, h);
        drawHeader(g, w);
    }

    protected int drawHeader(Graphics g, int w) {
        int y = 0;
        String t = getTitle();
        if (t != null && !t.isEmpty()) {
            g.setColor(0x1E293B);
            g.fillRect(0, 0, w, 26);
            g.setColor(0x5EEAD4);
            g.setFont(Font.getFont(Font.FACE_SYSTEM, Font.STYLE_BOLD, Font.SIZE_MEDIUM));
            g.drawString(t, 8, 5, Graphics.TOP | Graphics.LEFT);
            y = 28;
        }
        Ticker tk = getTicker();
        if (tk != null && !tk.getString().isEmpty()) {
            g.setColor(0x0F766E);
            g.fillRect(0, y, w, 18);
            g.setColor(0xFFFFFF);
            g.setFont(Font.getFont(Font.FACE_SYSTEM, Font.STYLE_PLAIN, Font.SIZE_SMALL));
            g.drawString(tk.getString(), 6, y + 3, Graphics.TOP | Graphics.LEFT);
            y += 20;
        }
        return y;
    }

    public boolean hostKeyPressed(int keyCode) {
        if (keyCode == Canvas.KEY_SOFT_LEFT) return hostTriggerSoftKey(true);
        if (keyCode == Canvas.KEY_SOFT_RIGHT) return hostTriggerSoftKey(false);
        return false;
    }

    public boolean hostPointerPressed(int x, int y) {
        if (!hostGetCommands().isEmpty() && y >= getHeight() - 26) {
            return hostTriggerSoftKey(x < getWidth() / 2);
        }
        return false;
    }
}
