// @version 1.0.0
package javax.microedition.lcdui;

public class Alert extends Screen {
    public static final int FOREVER = -2;
    public static final Command DISMISS_COMMAND = new Command("OK", Command.OK, 0);

    private volatile String alertText = "";
    private volatile Image image;
    private volatile AlertType type;
    private volatile int timeout = 2000;
    private volatile Gauge indicator;
    private volatile Displayable nextDisplayable;

    public Alert(String title) {
        this(title, null, null, AlertType.INFO);
    }

    public Alert(String title, String alertText, Image alertImage, AlertType alertType) {
        setTitle(title);
        this.alertText = alertText != null ? alertText : "";
        this.image = alertImage;
        this.type = alertType;
        addCommand(DISMISS_COMMAND);
        setCommandListener((c, d) -> dismiss());
    }

    public int getDefaultTimeout() { return 2000; }
    public int getTimeout() { return timeout; }
    public void setTimeout(int time) { this.timeout = time; }
    public AlertType getType() { return type; }
    public void setType(AlertType type) { this.type = type; }
    public String getString() { return alertText; }

    public void setString(String str) {
        this.alertText = str != null ? str : "";
        Display d = hostGetOwnerDisplay();
        if (d != null && d.getCurrent() == this) d.requestRender();
    }

    public Image getImage() { return image; }

    public void setImage(Image img) {
        this.image = img;
        Display d = hostGetOwnerDisplay();
        if (d != null && d.getCurrent() == this) d.requestRender();
    }

    public void setIndicator(Gauge indicator) { this.indicator = indicator; }
    public Gauge getIndicator() { return indicator; }

    void hostSetNextDisplayable(Displayable next) {
        this.nextDisplayable = next;
    }

    private void dismiss() {
        Display d = hostGetOwnerDisplay();
        if (d != null && nextDisplayable != null) {
            d.setCurrent(nextDisplayable);
        }
    }

    @Override
    protected void hostPaint(Graphics g, int w, int h) {
        super.hostPaint(g, w, h);
        int curY = drawHeader(g, w) + 8;
        if (image != null) {
            g.drawImage(image, w / 2, curY, Graphics.TOP | Graphics.HCENTER);
            curY += image.getHeight() + 8;
        }
        Font f = Font.getDefaultFont();
        g.setFont(f);
        g.setColor(0xF8FAFC);
        for (String line : StringItem.wrapText(alertText, Math.max(40, w - 20), f)) {
            g.drawString(line, 10, curY, Graphics.TOP | Graphics.LEFT);
            curY += f.getHeight() + 3;
        }
        if (indicator != null) {
            indicator.hostPaint(g, 10, curY + 6, w - 20, true);
        }
    }

    @Override
    public boolean hostKeyPressed(int keyCode) {
        if (keyCode == Canvas.KEY_FIRE || keyCode == Canvas.KEY_NUM5 || keyCode == Canvas.KEY_SOFT_LEFT) {
            dismiss();
            return true;
        }
        return super.hostKeyPressed(keyCode);
    }
}
